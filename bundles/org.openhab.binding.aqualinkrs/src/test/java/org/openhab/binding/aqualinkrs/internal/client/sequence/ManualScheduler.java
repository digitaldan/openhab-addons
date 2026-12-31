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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A deterministic, manually advanced scheduler for timeout tests. Tasks scheduled via
 * {@code schedule(Runnable, long, TimeUnit)} are captured rather than dispatched to a thread; the test advances virtual
 * time with {@link #advance(long)}, which runs every due task in order on the calling thread.
 * <p>
 * It extends {@link ScheduledThreadPoolExecutor} (with zero core threads, so nothing runs on its own) purely to inherit
 * the correctly annotated {@link java.util.concurrent.ScheduledExecutorService} method signatures; only the single
 * {@code schedule(Runnable, ...)} overload that production code uses is overridden.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
final class ManualScheduler extends ScheduledThreadPoolExecutor {

    private long nowMillis = 0;
    private final AtomicLong seq = new AtomicLong();
    private final List<Task> tasks = new ArrayList<>();

    ManualScheduler() {
        super(0);
    }

    /** @return the number of scheduled-but-not-yet-run tasks (used by tests to await registration). */
    int pendingTaskCount() {
        synchronized (this) {
            return tasks.size();
        }
    }

    /** Advances virtual time by {@code deltaMillis}, running every due task in submission order. */
    void advance(long deltaMillis) {
        long target = nowMillis + deltaMillis;
        while (true) {
            Task next;
            synchronized (this) {
                next = tasks.stream().filter(t -> !t.cancelled && t.dueMillis <= target)
                        .min(Comparator.<Task> comparingLong(t -> t.dueMillis).thenComparingLong(t -> t.order))
                        .orElse(null);
                if (next == null) {
                    nowMillis = target;
                    return;
                }
                tasks.remove(next);
                nowMillis = next.dueMillis;
            }
            next.run();
        }
    }

    @Override
    public ScheduledFuture<?> schedule(@Nullable Runnable command, long delay, @Nullable TimeUnit unit) {
        Runnable r = java.util.Objects.requireNonNull(command, "command must not be null");
        TimeUnit u = java.util.Objects.requireNonNull(unit, "unit must not be null");
        Task task = new Task(r, nowMillis + u.toMillis(delay), seq.getAndIncrement());
        synchronized (this) {
            tasks.add(task);
        }
        return task;
    }

    @Override
    public void execute(@Nullable Runnable command) {
        if (command != null) {
            command.run();
        }
    }

    private static final class Task implements ScheduledFuture<@Nullable Object>, Runnable {
        private final Runnable runnable;
        private final long dueMillis;
        private final long order;
        private volatile boolean cancelled;
        private volatile boolean done;

        private Task(Runnable runnable, long dueMillis, long order) {
            this.runnable = runnable;
            this.dueMillis = dueMillis;
            this.order = order;
        }

        @Override
        public void run() {
            if (!cancelled) {
                runnable.run();
                done = true;
            }
        }

        @Override
        public long getDelay(@Nullable TimeUnit unit) {
            return 0;
        }

        @Override
        public int compareTo(@Nullable Delayed o) {
            return 0;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            cancelled = true;
            return true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public boolean isDone() {
            return done || cancelled;
        }

        @Override
        public @Nullable Object get() {
            return null;
        }

        @Override
        public @Nullable Object get(long timeout, @Nullable TimeUnit unit) {
            return null;
        }
    }
}
