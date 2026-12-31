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
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplayListener;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplaySnapshot;

/**
 * Thread-safe registry of outstanding display awaits, fed by the control interface's {@link DisplayListener}.
 * <p>
 * This is the asynchronous re-expression of the AqualinkD {@code waitForMessage} loop. There, the programming pthread
 * blocks on {@code pthread_cond_wait} while the serial reader, after updating {@code last_message}, signals the
 * condition variable; the programming thread wakes, re-tests {@code last_message}, and either matches or waits again
 * until its poll-count budget is exhausted. Here the reader thread delivers snapshots through {@link #onDisplay} and
 * the
 * sequence thread registers awaits through {@link #await}; a matching snapshot completes the await's future, and a
 * scheduled task enforces the timeout (the poll-count budget).
 *
 * <h2>Threading and happens-before</h2>
 * <p>
 * Two threads interact: the <em>reader thread</em> (delivers snapshots via {@link #onDisplay}) and the <em>sequence
 * thread</em> (registers awaits via {@link #await}). The shared {@code waits} collection is a
 * {@link ConcurrentLinkedQueue}, so additions and traversals are safe without external locking, and no application lock
 * is held across a future completion (which could otherwise run a caller's continuation inline while holding the lock
 * and deadlock).
 * <p>
 * <b>No lost snapshot.</b> The ordering hazard is a snapshot that arrives between the moment an await is created and
 * the
 * moment it becomes visible to {@code onDisplay}. We close it by ordering the operations within {@link #await}: the
 * entry is added to the queue <em>before</em> {@code await} returns, and {@code ConcurrentLinkedQueue.add}
 * happens-before
 * a subsequent {@code iterator()} traversal in {@code onDisplay} that observes it. Therefore any snapshot delivered
 * after
 * {@code add} returns is tested against the entry. A snapshot delivered strictly before {@code add} is, by definition,
 * one the await did not intend to observe (the sequence had not yet asked to wait), exactly as in the C code where
 * {@code waitForMessage} only inspects messages received after it begins waiting. Because the sequence thread always
 * presses the key and then registers the await before the panel can poll and reply, the matching snapshot is delivered
 * after registration.
 * <p>
 * <b>Idempotent completion.</b> A snapshot match and a timeout can race. {@link CompletableFuture#complete} /
 * {@code completeExceptionally} are atomic and idempotent, so whichever fires first wins; the loser is a no-op. The
 * entry is removed from the queue by whichever path completes it, and a defensive sweep also drops already-completed
 * entries.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class DisplayWaiter implements DisplayListener {

    /** Sentinel generation for awaits not tied to a specific run (only {@link #failAll} affects them). */
    public static final long NO_GENERATION = -1L;

    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    private final ConcurrentLinkedQueue<Wait> waits = new ConcurrentLinkedQueue<>();
    private volatile @Nullable DisplaySnapshot last;

    public DisplayWaiter(ScheduledExecutorService scheduler, Clock clock) {
        this.scheduler = scheduler;
        this.clock = clock;
    }

    /**
     * Registers a new await. The returned future completes with the first matching snapshot, or exceptionally with a
     * {@link TimeoutException} after {@code timeout}.
     *
     * @param match predicate a snapshot must satisfy
     * @param timeout time budget before failing
     * @return the await future
     */
    public CompletableFuture<DisplaySnapshot> await(Predicate<DisplaySnapshot> match, Duration timeout) {
        return await(match, timeout, NO_GENERATION);
    }

    /**
     * Registers a new await owned by a specific run generation. The generation tags this await so that
     * {@link #failGeneration(long, Throwable)} can fail only the awaits belonging to one run (e.g. the cancelled
     * in-flight sequence) without disturbing awaits a successor sequence may have already registered.
     *
     * @param match predicate a snapshot must satisfy
     * @param timeout time budget before failing
     * @param generation the owning run's generation id
     * @return the await future
     */
    public CompletableFuture<DisplaySnapshot> await(Predicate<DisplaySnapshot> match, Duration timeout,
            long generation) {
        Wait wait = new Wait(match, generation);
        // Add to the registry BEFORE arming the timeout so a snapshot delivered concurrently can always find it.
        waits.add(wait);
        long millis = Math.max(0, timeout.toMillis());
        ScheduledFuture<?> timeoutTask = scheduler.schedule(() -> {
            if (wait.future.completeExceptionally(
                    new TimeoutException("No matching display within " + timeout + " (at " + clock.instant() + ")"))) {
                waits.remove(wait);
            }
        }, millis, TimeUnit.MILLISECONDS);
        wait.timeoutTask = timeoutTask;
        // If the future was already completed by a snapshot that raced in before the timeout was armed, cancel the
        // task.
        if (wait.future.isDone()) {
            timeoutTask.cancel(false);
            waits.remove(wait);
        }
        return wait.future;
    }

    /**
     * Reader-thread entry point. Tests {@code snapshot} against every outstanding await and completes the matching
     * ones. Futures are completed outside any lock; their dependent stages run on the threads/executors the sequence
     * attached, never inline under a registry lock held by this method.
     *
     * @param snapshot the freshly decoded display snapshot
     */
    @Override
    public void onDisplay(DisplaySnapshot snapshot) {
        // Record the most recent message first so lastDisplay() reflects it before any awaited continuation runs.
        last = snapshot;
        for (Iterator<Wait> it = waits.iterator(); it.hasNext();) {
            Wait wait = it.next();
            if (wait.future.isDone()) {
                it.remove();
                continue;
            }
            if (wait.match.test(snapshot)) {
                if (wait.future.complete(snapshot)) {
                    ScheduledFuture<?> task = wait.timeoutTask;
                    if (task != null) {
                        task.cancel(false);
                    }
                }
                it.remove();
            }
        }
    }

    /**
     * Fails and removes all outstanding awaits with {@code cause}, regardless of owning generation. Used by
     * {@link SequenceRunner#close()} where the whole runner is being torn down.
     *
     * @param cause the exception to fail outstanding awaits with
     */
    public void failAll(Throwable cause) {
        failMatching(wait -> true, cause);
    }

    /**
     * @return the most recently delivered display snapshot, or {@code null} if none has arrived yet. Analogue of
     *         reading
     *         {@code aqdata->last_message} before waiting for a new one.
     */
    public @Nullable DisplaySnapshot last() {
        return last;
    }

    /**
     * Fails and removes only the outstanding awaits owned by {@code generation}. Used when a single run is cancelled or
     * fails, so its pending display futures do not linger, while awaits registered by a successor run (a later
     * generation) are left untouched.
     *
     * @param generation the owning run's generation id
     * @param cause the exception to fail the matching awaits with
     */
    public void failGeneration(long generation, Throwable cause) {
        failMatching(wait -> wait.generation == generation, cause);
    }

    private void failMatching(Predicate<Wait> selector, Throwable cause) {
        for (Iterator<Wait> it = waits.iterator(); it.hasNext();) {
            Wait wait = it.next();
            if (!selector.test(wait)) {
                continue;
            }
            it.remove();
            if (wait.future.completeExceptionally(cause)) {
                ScheduledFuture<?> task = wait.timeoutTask;
                if (task != null) {
                    task.cancel(false);
                }
            }
        }
    }

    private static final class Wait {
        private final Predicate<DisplaySnapshot> match;
        private final long generation;
        private final CompletableFuture<DisplaySnapshot> future = new CompletableFuture<>();
        private volatile @Nullable ScheduledFuture<?> timeoutTask;

        private Wait(Predicate<DisplaySnapshot> match, long generation) {
            this.match = match;
            this.generation = generation;
        }
    }
}
