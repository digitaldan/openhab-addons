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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplaySnapshot;

/**
 * Concurrency-correctness tests for {@link SequenceRunner} / {@link DisplayWaiter} using a {@link FakeControlInterface}
 * (records presses/arms and pushes display snapshots) and a {@link ManualScheduler} (deterministic timeouts).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class SequenceRunnerTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private FakeControlInterface iface = new FakeControlInterface();
    private ManualScheduler scheduler = new ManualScheduler();
    private SequenceRunner runner = new SequenceRunner(iface, scheduler,
            Clock.fixed(java.time.Instant.EPOCH, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        iface = new FakeControlInterface();
        scheduler = new ManualScheduler();
        runner = new SequenceRunner(iface, scheduler, Clock.fixed(java.time.Instant.EPOCH, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        runner.close();
    }

    @Test
    void pressThenAwaitDisplayResolvesAndBracketsProgramming() throws Exception {
        int key = 0x09;
        MenuSequence<String> sequence = new MenuSequence<>() {
            @Override
            public String name() {
                return "press-and-await";
            }

            @Override
            public CompletableFuture<String> run(MenuContext ctx) {
                ctx.press(key);
                return ctx.awaitDisplay(s -> s.contains("POOL TEMP IS SET TO"), TIMEOUT)
                        .thenApply(DisplaySnapshot::text);
            }
        };

        CompletableFuture<String> result = runner.submit(sequence);

        // Wait until the sequence thread has both armed the key AND registered the await (the await schedules a timeout
        // task, so a pending scheduler task is the registration signal). Waiting only on the arm would race the
        // registration: a snapshot pushed before the await is registered would be missed, exactly the lost-snapshot
        // hazard DisplayWaiter is designed against (the real reader cannot reply before the await is registered).
        waitUntil(() -> iface.armed.contains(key) && scheduler.pendingTaskCount() > 0);
        iface.pushDisplay("POOL TEMP IS SET TO 80");

        assertEquals("POOL TEMP IS SET TO 80", result.get(2, TimeUnit.SECONDS));
        assertEquals(List.of(key), iface.armed);
        assertEquals(1, iface.beginCount.get());
        assertEquals(1, iface.endCount.get());
    }

    @Test
    void awaitDisplayTimesOutWhenNoMatchingSnapshot() throws Exception {
        MenuSequence<DisplaySnapshot> sequence = new MenuSequence<>() {
            @Override
            public String name() {
                return "never-matches";
            }

            @Override
            public CompletableFuture<DisplaySnapshot> run(MenuContext ctx) {
                return ctx.awaitDisplay(s -> s.contains("NEVER"), TIMEOUT);
            }
        };

        CompletableFuture<DisplaySnapshot> result = runner.submit(sequence);

        // Wait until the sequence thread has registered the await (its timeout task is scheduled), then drive the
        // deterministic scheduler past the timeout.
        waitUntil(() -> scheduler.pendingTaskCount() > 0);
        scheduler.advance(TIMEOUT.toMillis());

        ExecutionException ex = assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
        assertInstanceOf(TimeoutException.class, ex.getCause());
        // Programming bracket still closed on failure.
        assertEquals(1, iface.beginCount.get());
        assertEquals(1, iface.endCount.get());
    }

    @Test
    void snapshotAfterRegistrationCompletesAndNonMatchingDoesNot() throws Exception {
        CountDownLatch registered = new CountDownLatch(1);
        MenuSequence<DisplaySnapshot> sequence = new MenuSequence<>() {
            @Override
            public String name() {
                return "after-registration";
            }

            @Override
            public CompletableFuture<DisplaySnapshot> run(MenuContext ctx) {
                CompletableFuture<DisplaySnapshot> f = ctx.awaitDisplay(s -> s.contains("MATCH"), TIMEOUT);
                registered.countDown();
                return f;
            }
        };

        CompletableFuture<DisplaySnapshot> result = runner.submit(sequence);
        assertTrue(registered.await(2, TimeUnit.SECONDS));

        // A non-matching snapshot must NOT complete the await.
        iface.pushDisplay("SOMETHING ELSE");
        assertFalse(result.isDone());

        // A matching snapshot arriving after registration completes it.
        iface.pushDisplay("MATCH HERE");
        assertEquals("MATCH HERE", result.get(2, TimeUnit.SECONDS).text());
    }

    @Test
    void twoSequencesRunStrictlyOneAtATime() throws Exception {
        ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<>();

        MenuSequence<String> first = waitingSequence("A", events);
        MenuSequence<String> second = waitingSequence("B", events);

        CompletableFuture<String> firstResult = runner.submit(first);
        CompletableFuture<String> secondResult = runner.submit(second);

        // First started and is waiting; second must not have started yet.
        waitUntil(() -> events.contains("A-start"));
        Thread.sleep(50);
        assertFalse(events.contains("B-start"), "second sequence started before first finished");

        // Release the first; only now may the second start.
        iface.pushDisplay("GO-A");
        assertEquals("A-done", firstResult.get(2, TimeUnit.SECONDS));

        waitUntil(() -> events.contains("B-start"));
        iface.pushDisplay("GO-B");
        assertEquals("B-done", secondResult.get(2, TimeUnit.SECONDS));

        assertEquals(List.of("A-start", "A-done", "B-start", "B-done"), List.copyOf(events));
        assertEquals(2, iface.beginCount.get());
        assertEquals(2, iface.endCount.get());
    }

    @Test
    void cancelThenNextSequenceKeepsBracketsPairedAndNonOverlapping() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        MenuSequence<DisplaySnapshot> cancellable = new MenuSequence<>() {
            @Override
            public String name() {
                return "cancellable";
            }

            @Override
            public CompletableFuture<DisplaySnapshot> run(MenuContext ctx) {
                CompletableFuture<DisplaySnapshot> f = ctx.awaitDisplay(s -> s.contains("NEVER"), TIMEOUT);
                started.countDown();
                return f;
            }
        };

        CompletableFuture<DisplaySnapshot> result = runner.submit(cancellable);
        // Queue a second sequence behind the one we will cancel.
        ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<>();
        CompletableFuture<String> nextResult = runner.submit(waitingSequence("B", events));

        assertTrue(started.await(2, TimeUnit.SECONDS));
        waitUntil(runner::isBusy);

        runner.cancel();

        // CompletableFuture rethrows a CancellationException cause directly from get() rather than wrapping it.
        assertThrows(CancellationException.class, () -> result.get(2, TimeUnit.SECONDS));

        // The next queued sequence now runs; release it and assert it completes normally.
        waitUntil(() -> events.contains("B-start"));
        iface.pushDisplay("GO-B");
        assertEquals("B-done", nextResult.get(2, TimeUnit.SECONDS));

        assertFalse(iface.inProgramming());
        // Exactly two brackets, perfectly paired and strictly non-overlapping: begin,end,begin,end. A double-end from
        // the cancelled run (or an overlap with the next run's begin) would break this exact ordering.
        assertEquals(List.of("begin", "end", "begin", "end"), List.copyOf(iface.bracketEvents));
        assertEquals(2, iface.beginCount.get());
        assertEquals(2, iface.endCount.get());
    }

    @Test
    void cancelAfterNormalCompletionIsNoOp() throws Exception {
        int key = 0x09;
        MenuSequence<String> sequence = new MenuSequence<>() {
            @Override
            public String name() {
                return "completes-normally";
            }

            @Override
            public CompletableFuture<String> run(MenuContext ctx) {
                ctx.press(key);
                return ctx.awaitDisplay(s -> s.contains("DONE"), TIMEOUT).thenApply(DisplaySnapshot::text);
            }
        };

        CompletableFuture<String> result = runner.submit(sequence);
        waitUntil(() -> iface.armed.contains(key) && scheduler.pendingTaskCount() > 0);
        iface.pushDisplay("DONE 1");
        assertEquals("DONE 1", result.get(2, TimeUnit.SECONDS));
        waitUntil(() -> !runner.isBusy());

        // Cancelling after the run already completed must not change anything (no extra end, result unchanged).
        runner.cancel();

        assertEquals("DONE 1", result.get(2, TimeUnit.SECONDS));
        assertEquals(1, iface.beginCount.get());
        assertEquals(1, iface.endCount.get());
        assertEquals(List.of("begin", "end"), List.copyOf(iface.bracketEvents));
        assertFalse(iface.inProgramming());
    }

    @Test
    void failingOneRunsAwaitsDoesNotFailAnotherRunsAwaits() {
        // HIGH-2: awaits are scoped to the run (generation) that created them. failGeneration must fail only its own
        // run's awaits, never a successor's, while onDisplay still matches across all current awaits. This exercises
        // the DisplayWaiter generation model directly so both generations' awaits are simultaneously outstanding (which
        // a single-threaded runner cannot stage, since only one run is ever in flight).
        DisplayWaiter waiter = new DisplayWaiter(scheduler, Clock.fixed(java.time.Instant.EPOCH, ZoneOffset.UTC));
        long genA = 1L;
        long genB = 2L;
        CompletableFuture<DisplaySnapshot> awaitA = waiter.await(s -> s.contains("A-MATCH"), TIMEOUT, genA);
        CompletableFuture<DisplaySnapshot> awaitB = waiter.await(s -> s.contains("B-MATCH"), TIMEOUT, genB);

        // Fail run A's generation (as cancel()/runOne would). B's await must survive.
        waiter.failGeneration(genA, new CancellationException("A cancelled"));
        assertTrue(awaitA.isCompletedExceptionally());
        assertFalse(awaitB.isDone(), "run B's await was wrongly failed by failing run A's generation");

        // onDisplay still matches across all current awaits normally.
        waiter.onDisplay(DisplaySnapshot.ofLine("B-MATCH HERE"));
        assertTrue(awaitB.isDone());
        assertEquals("B-MATCH HERE", awaitB.join().text());
    }

    @Test
    void closeCompletesInFlightAndQueuedResultsExceptionallyWithoutHanging() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        MenuSequence<DisplaySnapshot> inFlight = new MenuSequence<>() {
            @Override
            public String name() {
                return "in-flight";
            }

            @Override
            public CompletableFuture<DisplaySnapshot> run(MenuContext ctx) {
                CompletableFuture<DisplaySnapshot> f = ctx.awaitDisplay(s -> s.contains("NEVER"), TIMEOUT);
                started.countDown();
                return f;
            }
        };
        MenuSequence<DisplaySnapshot> queued = new MenuSequence<>() {
            @Override
            public String name() {
                return "queued";
            }

            @Override
            public CompletableFuture<DisplaySnapshot> run(MenuContext ctx) {
                return ctx.awaitDisplay(s -> s.contains("NEVER"), TIMEOUT);
            }
        };

        CompletableFuture<DisplaySnapshot> inFlightResult = runner.submit(inFlight);
        CompletableFuture<DisplaySnapshot> queuedResult = runner.submit(queued);
        assertTrue(started.await(2, TimeUnit.SECONDS));
        waitUntil(runner::isBusy);

        runner.close();

        // Both must settle (not hang) within a small timeout so a regression cannot hang the suite. A
        // CompletableFuture completed with a CancellationException rethrows it directly from get() (unwrapped).
        assertThrows(CancellationException.class, () -> inFlightResult.get(2, TimeUnit.SECONDS));
        assertThrows(CancellationException.class, () -> queuedResult.get(2, TimeUnit.SECONDS));
    }

    @Test
    void reentrantSubmitFromWithinSequenceFailsFastInsteadOfDeadlocking() throws Exception {
        AtomicReference<Throwable> nestedFailure = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        MenuSequence<String> outer = new MenuSequence<>() {
            @Override
            public String name() {
                return "outer";
            }

            @Override
            public CompletableFuture<String> run(MenuContext ctx) {
                MenuSequence<String> inner = new MenuSequence<>() {
                    @Override
                    public String name() {
                        return "inner";
                    }

                    @Override
                    public CompletableFuture<String> run(MenuContext c) {
                        return CompletableFuture.completedFuture("inner-done");
                    }
                };
                // Re-entrant submit on the executor thread: must fail fast, not deadlock.
                CompletableFuture<String> nested = runner.submit(inner);
                return nested.handle((v, t) -> {
                    nestedFailure.set(t);
                    done.countDown();
                    return v == null ? "outer-done" : v;
                });
            }
        };

        CompletableFuture<String> result = runner.submit(outer);
        assertEquals("outer-done", result.get(2, TimeUnit.SECONDS));
        assertTrue(done.await(2, TimeUnit.SECONDS));
        Throwable cause = nestedFailure.get();
        if (cause instanceof java.util.concurrent.CompletionException) {
            cause = cause.getCause();
        }
        assertInstanceOf(IllegalStateException.class, cause);
    }

    private MenuSequence<String> waitingSequence(String id, ConcurrentLinkedQueue<String> events) {
        return new MenuSequence<>() {
            @Override
            public String name() {
                return id;
            }

            @Override
            public CompletableFuture<String> run(MenuContext ctx) {
                events.add(id + "-start");
                return ctx.awaitDisplay(s -> s.contains("GO-" + id), TIMEOUT).thenApply(s -> {
                    events.add(id + "-done");
                    return id + "-done";
                });
            }
        };
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not met within timeout");
            }
            Thread.sleep(2);
        }
    }
}
