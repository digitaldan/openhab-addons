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
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplaySnapshot;

/**
 * The capabilities handed to a running {@link MenuSequence}: navigate the panel menus by sending keys, and await the
 * panel's display responses. A fresh {@code MenuContext} is created per submitted sequence and is only valid for the
 * duration of that sequence's {@link MenuSequence#run(MenuContext)} call.
 * <p>
 * This is the asynchronous analogue of the AqualinkD per-operation programming thread: where the C code blocks the
 * programming pthread inside {@code waitForMessage} on a condition variable until {@code last_message} matches, here a
 * sequence composes {@link CompletableFuture}s that complete when a matching {@link DisplaySnapshot} is published by
 * the
 * reader thread (or when a deadline, measured against the injected {@link #clock()}, elapses).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface MenuContext {

    /**
     * Sends a navigation key. In programming mode this arms the single pending navigation key on the active control
     * interface (via {@code ControlInterface.armNavigation}); the reader thread emits it on the next STATUS poll. This
     * mirrors the AqualinkD {@code send_cmd} which parks a single command for the next poll rather than queueing.
     *
     * @param keyCode the key code to arm
     */
    void press(int keyCode);

    /**
     * Returns a future that completes with the first published {@link DisplaySnapshot} that satisfies {@code match}, or
     * completes exceptionally with a {@link java.util.concurrent.TimeoutException} once {@code timeout} elapses
     * (measured against {@link #clock()} via the runner's scheduler).
     * <p>
     * Behavioural analogue of {@code waitForMessage}: block until the panel's display carries the expected text, with a
     * bounded poll-count timeout.
     *
     * @param match the predicate a snapshot must satisfy
     * @param timeout how long to wait before failing
     * @return a future completing with the matching snapshot, or exceptionally on timeout
     */
    CompletableFuture<DisplaySnapshot> awaitDisplay(Predicate<DisplaySnapshot> match, Duration timeout);

    /**
     * @return the most recently published display snapshot, or empty if none has arrived yet. Analogue of reading
     *         {@code aqdata->last_message} in the C navigation loops, which check the current message before waiting
     *         for
     *         a new one.
     */
    java.util.Optional<DisplaySnapshot> lastDisplay();

    /**
     * @return the number of programming keys transmitted so far on the active interface (a snapshot of
     *         {@code ControlInterface.programmingKeysSent()}). Capture this before {@link #press(int)}, then
     *         {@link #awaitKeySent(long, Duration)} on it to wait until the key is actually on the wire.
     */
    long keysSent();

    /**
     * Returns a future that completes once {@link #keysSent()} has advanced beyond {@code previousCount}, i.e. the key
     * armed after sampling {@code previousCount} has actually been transmitted to the panel. This is the analogue of
     * {@code waitfor_queue2empty()}: it ensures a press is on the wire before the sequence inspects the panel's next
     * message, so a message that arrived before the key was sent is never mistaken for the key's response.
     *
     * @param previousCount the {@link #keysSent()} value sampled before the press
     * @param timeout how long to wait for the key to be sent
     * @return a future completing when the key has been sent, or exceptionally with a
     *         {@link java.util.concurrent.TimeoutException}
     */
    CompletableFuture<@Nullable Void> awaitKeySent(long previousCount, Duration timeout);

    /**
     * @return the clock used for all deadline arithmetic; injectable so tests are deterministic.
     */
    Clock clock();
}
