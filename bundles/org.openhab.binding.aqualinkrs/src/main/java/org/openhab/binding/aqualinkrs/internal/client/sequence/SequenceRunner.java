/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.aqualinkrs.internal.client.sequence;

import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.ControlInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplaySnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs {@link MenuSequence}s against a {@link ControlInterface} one at a time, asynchronously.
 * <p>
 * This is the clean re-expression of the AqualinkD per-operation programming pthread model
 * ({@code aq_programmer.c}). The mapping:
 * <ul>
 * <li><b>Single active operation.</b> AqualinkD allows exactly one programming thread at a time:
 * {@code waitForSingleThreadOrTerminate} parks a newly spawned thread until {@code active_thread.thread_id == 0}, then
 * claims the slot. Here a single-threaded {@link ExecutorService} is the serialization point: submitted sequences queue
 * and run strictly one after another, so only one is ever in flight. (Queue-serialized, not reject-if-busy.)</li>
 * <li><b>Programming bracket.</b> Each sequence is wrapped with {@link ControlInterface#beginProgramming()} before and
 * {@link ControlInterface#endProgramming()} in a {@code finally}, mirroring the C code claiming and releasing the
 * active
 * thread slot ({@code waitForSingleThreadOrTerminate} / {@code cleanAndTerminateThread}).</li>
 * <li><b>Send-key-then-wait.</b> A sequence presses a key ({@code MenuContext.press} ->
 * {@code ControlInterface.armNavigation}) and awaits a matching display, just as the C functions call {@code send_cmd}
 * then {@code waitForMessage}.</li>
 * <li><b>Poll-count timeout.</b> The C {@code waitForMessage} gives up after a bounded number of polls
 * ({@code PROGRAMMING_POLL_COUNTER}). Here {@link MenuContext#awaitDisplay} fails with a {@link TimeoutException} after
 * a caller-supplied {@link Duration}, scheduled on the injected {@link ScheduledExecutorService} against the injected
 * {@link Clock} so timeouts are deterministic in tests.</li>
 * </ul>
 *
 * <h2>Threading</h2>
 * <p>
 * The reader thread delivers {@link DisplaySnapshot}s into a {@link DisplayWaiter} registered as a
 * {@code DisplayListener} on the interface. The sequence executor thread runs {@link MenuSequence#run} and registers
 * awaits on the same {@code DisplayWaiter}. See {@link DisplayWaiter} for the happens-before argument that no snapshot
 * is lost between registering an await and the first delivery, and that no lock is held across a future completion.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class SequenceRunner implements AutoCloseable {

    private final Logger logger = LoggerFactory.getLogger(SequenceRunner.class);

    private final ControlInterface iface;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    private final ExecutorService sequenceExecutor;
    private final DisplayWaiter waiter;
    private final boolean ownsScheduler;

    /**
     * The currently running sequence (result future + owning generation), used by {@link #cancel()}; {@code null} when
     * idle.
     */
    private final AtomicReference<@Nullable InFlightRun> inFlight = new AtomicReference<>();

    /** Monotonic source of per-run generation ids, used to scope display awaits to the run that created them. */
    private final AtomicLong generationCounter = new AtomicLong();

    /**
     * All caller result futures that have been submitted but not yet settled: in-flight plus queued-but-not-started.
     * {@link #close()} completes every remaining entry exceptionally so no caller's {@code get()} hangs forever when
     * the
     * executor's queued tasks are discarded by {@code shutdownNow()}.
     */
    private final Set<CompletableFuture<?>> outstanding = ConcurrentHashMap.newKeySet();

    /** Identifies the executor thread so re-entrant {@link #submit} can be detected rather than deadlocking. */
    private final AtomicReference<@Nullable Thread> executorThread = new AtomicReference<>();

    /**
     * Full-control constructor.
     *
     * @param iface the control interface to drive (also the source of display snapshots)
     * @param scheduler the scheduler used for await timeouts; not owned, not shut down by {@link #close()}
     * @param clock the clock used for deadline arithmetic
     */
    public SequenceRunner(ControlInterface iface, ScheduledExecutorService scheduler, Clock clock) {
        this(iface, scheduler, clock, false);
    }

    private SequenceRunner(ControlInterface iface, ScheduledExecutorService scheduler, Clock clock,
            boolean ownsScheduler) {
        this.iface = iface;
        this.scheduler = scheduler;
        this.clock = clock;
        this.ownsScheduler = ownsScheduler;
        this.sequenceExecutor = Executors.newSingleThreadExecutor(named("aqualinkrs-sequence"));
        this.waiter = new DisplayWaiter(scheduler, clock);
        iface.addDisplayListener(waiter);
    }

    /**
     * Convenience constructor with sensible defaults: a single-thread daemon scheduler and the system UTC clock. The
     * created scheduler is owned and shut down by {@link #close()}.
     *
     * @param iface the control interface to drive
     */
    public SequenceRunner(ControlInterface iface) {
        this(iface, Executors.newSingleThreadScheduledExecutor(named("aqualinkrs-sequence-timeout")), Clock.systemUTC(),
                true);
    }

    /**
     * Submits a sequence to run. If the runner is busy the sequence is queued and runs after the current one finishes
     * (queue-serialized). The returned future completes with the sequence's result, or exceptionally if the sequence
     * fails, an await times out, or the runner is cancelled/closed.
     * <p>
     * <b>Re-entrancy is forbidden.</b> A {@link MenuSequence} must never block on (e.g. {@code join()} or
     * {@code get()})
     * another sequence submitted to the same runner. Sequences execute on a single thread held for the lifetime of the
     * running sequence; a nested submit would queue behind the caller and the caller would wait forever for a slot that
     * cannot free up. This method detects a submit made from the executor thread and fails it fast with an
     * {@link IllegalStateException} rather than deadlocking. (A sequence body may freely compose futures that complete
     * on other threads; it just must not depend on a <em>second submitted sequence</em>.)
     *
     * @param <T> the sequence result type
     * @param sequence the sequence to run
     * @return a future completing with the sequence result
     */
    public <T> CompletableFuture<T> submit(MenuSequence<T> sequence) {
        CompletableFuture<T> result = new CompletableFuture<>();
        if (Thread.currentThread().equals(executorThread.get())) {
            // Re-entrant submit from within a running sequence would deadlock the single executor thread.
            result.completeExceptionally(new IllegalStateException(
                    "Re-entrant submit() from within a running sequence is not allowed; a sequence must never block on "
                            + "another submitted sequence"));
            return result;
        }
        outstanding.add(result);
        try {
            // Wrap the task so a queued-but-never-run task (discarded by shutdownNow on close) still settles its
            // result.
            sequenceExecutor.execute(new SubmittedTask<>(sequence, result));
        } catch (RuntimeException e) {
            // Executor rejected (e.g. already closed).
            outstanding.remove(result);
            result.completeExceptionally(e);
        }
        return result;
    }

    /**
     * A runnable wrapper that guarantees the caller's {@code result} is settled even if the task is never executed (for
     * example when {@code shutdownNow()} discards it from the executor queue): {@link #abandon()} completes it
     * exceptionally. Whichever of {@code run()} / {@code abandon()} happens first wins; the other is a no-op because
     * the
     * result future's completion is idempotent.
     */
    private final class SubmittedTask<T> implements Runnable {
        private final MenuSequence<T> sequence;
        private final CompletableFuture<T> result;

        private SubmittedTask(MenuSequence<T> sequence, CompletableFuture<T> result) {
            this.sequence = sequence;
            this.result = result;
        }

        @Override
        public void run() {
            runOne(sequence, result);
        }

        private void abandon() {
            if (result.completeExceptionally(new CancellationException("SequenceRunner closed"))) {
                outstanding.remove(result);
            }
        }
    }

    private <T> void runOne(MenuSequence<T> sequence, CompletableFuture<T> result) {
        if (result.isDone()) {
            // Cancelled or abandoned while still queued.
            outstanding.remove(result);
            return;
        }
        long generation = generationCounter.incrementAndGet();
        inFlight.set(new InFlightRun(result, generation));
        executorThread.set(Thread.currentThread());
        logger.debug("Starting menu sequence '{}'", sequence.name());
        // beginProgramming / endProgramming are owned SOLELY by this method: begin here, end in the finally below. No
        // other code path (notably cancel()) touches the programming bracket, so brackets can never overlap or double.
        iface.beginProgramming();
        try {
            RunContext ctx = new RunContext(generation);
            CompletableFuture<T> sequenceFuture = sequence.run(ctx);
            // Block the single sequence thread until this sequence completes, so the next queued sequence does not
            // start early. This mirrors the C model where one programming thread holds the active slot to completion.
            // On cancel(), the in-flight result and this run's awaits are completed exceptionally elsewhere, which
            // unblocks this join and lets this thread close its own bracket in the finally below.
            T value;
            try {
                value = sequenceFuture.join();
            } catch (CancellationException e) {
                result.completeExceptionally(e);
                return;
            } catch (CompletionException e) {
                Throwable cause = e.getCause();
                result.completeExceptionally(cause != null ? cause : e);
                return;
            }
            result.complete(value);
        } catch (RuntimeException e) {
            result.completeExceptionally(e);
        } finally {
            iface.endProgramming();
            inFlight.updateAndGet(run -> run != null && java.util.Objects.equals(run.result, result) ? null : run);
            outstanding.remove(result);
            // Fail any awaits this run left dangling (e.g. on its own failure) so they do not linger into the next run.
            waiter.failGeneration(generation,
                    new CancellationException("Menu sequence '" + sequence.name() + "' ended with outstanding awaits"));
            logger.debug("Finished menu sequence '{}'", sequence.name());
        }
    }

    /** The currently executing run: its caller-facing result future and the generation tagging its display awaits. */
    private static final class InFlightRun {
        private final CompletableFuture<?> result;
        private final long generation;

        private InFlightRun(CompletableFuture<?> result, long generation) {
            this.result = result;
            this.generation = generation;
        }
    }

    /**
     * @return {@code true} if a sequence is currently executing on the sequence thread.
     */
    public boolean isBusy() {
        return inFlight.get() != null;
    }

    /**
     * Cancels the in-flight sequence on a best-effort basis: completes its result future exceptionally with a
     * {@link CancellationException} and fails only the display awaits owned by that run (its generation). It does
     * <em>not</em> touch the programming bracket: completing the result/awaits unblocks the executor thread, which then
     * closes its own {@code begin}/{@code end} bracket in {@link #runOne}'s {@code finally}. This keeps
     * {@code beginProgramming}/{@code endProgramming} strictly paired and prevents a cancelled run's bracket from
     * overlapping the next run's. Queued sequences that have not yet started are not affected (they run normally once
     * the executor reaches them), and a successor run's already-registered awaits are never failed by this call.
     */
    public void cancel() {
        InFlightRun current = inFlight.getAndSet(null);
        if (current == null) {
            // Nothing running (idle, or the run already completed): no-op, do not disturb a later run.
            return;
        }
        CancellationException cause = new CancellationException("Menu sequence cancelled");
        // Fail only this run's awaits, never a successor's.
        waiter.failGeneration(current.generation, cause);
        current.result.completeExceptionally(cause);
    }

    /**
     * Shuts down the sequence executor (and the scheduler if this runner created it). Every outstanding caller result
     * future (in-flight and queued-but-not-started) is completed exceptionally so no caller's {@code get()} hangs after
     * the executor discards queued tasks. Outstanding display awaits are failed too.
     */
    @Override
    public void close() {
        CancellationException cause = new CancellationException("SequenceRunner closed");
        waiter.failAll(cause);
        // shutdownNow returns the queued tasks it discarded; settle each so its caller does not hang.
        for (Runnable discarded : sequenceExecutor.shutdownNow()) {
            if (discarded instanceof SubmittedTask<?> task) {
                task.abandon();
            }
        }
        // Also settle the in-flight run (and any other stragglers, e.g. a task interrupted mid-flight).
        for (CompletableFuture<?> result : outstanding) {
            result.completeExceptionally(cause);
        }
        outstanding.clear();
        if (ownsScheduler) {
            scheduler.shutdownNow();
        }
    }

    private static ThreadFactory named(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * Per-run {@link MenuContext}. Created fresh for each sequence; shares the runner's {@link DisplayWaiter},
     * scheduler
     * and clock.
     */
    private final class RunContext implements MenuContext {

        private final long generation;

        private RunContext(long generation) {
            this.generation = generation;
        }

        @Override
        public void press(int keyCode) {
            iface.armNavigation(keyCode);
        }

        @Override
        public CompletableFuture<DisplaySnapshot> awaitDisplay(Predicate<DisplaySnapshot> match, Duration timeout) {
            return waiter.await(match, timeout, generation);
        }

        @Override
        public java.util.Optional<DisplaySnapshot> lastDisplay() {
            return java.util.Optional.ofNullable(waiter.last());
        }

        @Override
        public long keysSent() {
            return iface.programmingKeysSent();
        }

        @Override
        public CompletableFuture<@Nullable Void> awaitKeySent(long previousCount, Duration timeout) {
            // Event-driven: the interface completes this future inline the moment it transmits the armed key (it bumps
            // programmingKeysSent in computeResponse on the reader thread). A single scheduled task enforces the
            // timeout
            // instead of re-polling every few ms; whichever fires first wins (completion is idempotent) and the loser
            // is
            // cancelled.
            CompletableFuture<@Nullable Void> signal = iface.awaitKeySent(previousCount);
            if (signal.isDone()) {
                return signal;
            }
            CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
            ScheduledFuture<?> timeoutTask = scheduler.schedule(
                    () -> done.completeExceptionally(new TimeoutException("Key not transmitted within budget")),
                    Math.max(0, timeout.toMillis()), TimeUnit.MILLISECONDS);
            signal.whenComplete((ignored, error) -> {
                timeoutTask.cancel(false);
                if (error != null) {
                    done.completeExceptionally(error);
                } else {
                    done.complete(null);
                }
            });
            // If the timeout already fired, stop the signal from holding the waiter forever (best-effort cleanup).
            done.whenComplete((ignored, error) -> signal.cancel(false));
            return done;
        }

        @Override
        public Clock clock() {
            return clock;
        }
    }
}
