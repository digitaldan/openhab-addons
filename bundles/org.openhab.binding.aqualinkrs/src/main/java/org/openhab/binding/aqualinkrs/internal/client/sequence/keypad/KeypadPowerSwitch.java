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
package org.openhab.binding.aqualinkrs.internal.client.sequence.keypad;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.KeypadInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.KeypadInterface.LedSnapshot;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Switches keypad circuits on and off, one at a time, and confirms each change from the panel LEDs.
 * <p>
 * Keypad keys are toggles, so a key is only pressed when the LED differs from the requested state. A press is repeated
 * only when the panel stayed idle and nothing on it changed, because a second press would undo the first.
 * <p>
 * Color lights show a color menu for about 16 seconds before their LED turns on, and another press would change the
 * color. The panel shows no idle messages during that time, which is how a slow light is told from a lost press.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypadPowerSwitch implements AutoCloseable {

    private static final int MAX_PRESSES = 3;
    private static final int MIN_FRESH_FRAMES = 2;
    private static final int MIN_IDLE_MESSAGES = 2;
    private static final long POLL_MILLIS = 25;
    private static final Duration DEFAULT_RETRY_TIME = Duration.ofSeconds(5);
    private static final Duration DEFAULT_CONFIRM_TIME = Duration.ofSeconds(30);
    private static final Duration DEFAULT_SEND_TIME = Duration.ofSeconds(15);

    private final Logger logger = LoggerFactory.getLogger(KeypadPowerSwitch.class);
    private final KeypadInterface keypad;
    private final Duration retryTime;
    private final Duration confirmTime;
    private final Duration sendTime;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "aqualinkrs-keypad-switch");
        thread.setDaemon(true);
        return thread;
    });

    public KeypadPowerSwitch(KeypadInterface keypad) {
        this(keypad, DEFAULT_RETRY_TIME, DEFAULT_CONFIRM_TIME, DEFAULT_SEND_TIME);
    }

    KeypadPowerSwitch(KeypadInterface keypad, Duration retryTime, Duration confirmTime, Duration sendTime) {
        this.keypad = keypad;
        this.retryTime = retryTime;
        this.confirmTime = confirmTime;
        this.sendTime = sendTime;
    }

    /**
     * Switches a circuit or heater.
     *
     * @param name the device name, used in messages
     * @param key the toggle key, see {@link KeypadKeys}
     * @param on the requested state
     * @return completes once the panel confirms, or fails if it does not
     */
    public CompletableFuture<@Nullable Void> set(String name, int key, boolean on) {
        CompletableFuture<@Nullable Void> result = new CompletableFuture<>();
        executor.execute(() -> {
            try {
                run(name, key, on);
                result.complete(null);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                result.completeExceptionally(new IllegalStateException(name + ": connection closed"));
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    private void run(String name, int key, boolean on) throws InterruptedException {
        String request = name + " " + (on ? "ON" : "OFF");
        LedSnapshot start = keypad.leds();
        // Wait for a new status frame so the decision never uses stale LEDs.
        if (!waitFor(() -> keypad.leds().sequence() > start.sequence(), retryTime)) {
            throw new IllegalStateException(request + ": no status from the panel, key not pressed");
        }
        for (int press = 1; press <= MAX_PRESSES; press++) {
            LedSnapshot before = keypad.leds();
            IndicatorState state = KeypadInterface.stateForKey(before, key);
            if (state == IndicatorState.UNKNOWN) {
                throw new IllegalStateException(request + ": current state unknown, key not pressed");
            }
            boolean delayPending = hasDelay(key) && pumpFlashing(before);
            // During a cool down the pump and spa LEDs still show on, but they are about to turn off.
            boolean turningOff = on && delayPending && (key == KeypadKeys.PUMP || key == KeypadKeys.SPA);
            if (matches(state, on) && !turningOff) {
                return;
            }
            if (delayPending) {
                throw new IllegalStateException(request + ": the panel is in a delay or cool down, key not pressed");
            }

            long noticesBefore = keypad.delayNotices();
            keypad.press(key);
            if (!waitFor(() -> keypad.pendingPresses() == 0, sendTime)) {
                keypad.clearPresses();
                throw new IllegalStateException(request + ": the panel did not accept a key");
            }
            long sentAt = keypad.leds().sequence();
            long idleBefore = keypad.idleMessages();
            long retryAt = System.nanoTime() + retryTime.toNanos();
            BooleanSupplier accepted = () -> {
                LedSnapshot now = keypad.leds();
                return now.sequence() > sentAt && (matches(KeypadInterface.stateForKey(now, key), on)
                        || (hasDelay(key) && (pumpFlashing(now) || keypad.delayNotices() > noticesBefore)));
            };
            BooleanSupplier ignored = () -> System.nanoTime() - retryAt >= 0
                    && keypad.idleMessages() - idleBefore >= MIN_IDLE_MESSAGES;

            boolean settled = waitFor(() -> accepted.getAsBoolean() || ignored.getAsBoolean(), confirmTime);
            if (accepted.getAsBoolean()) {
                return;
            }

            LedSnapshot after = keypad.leds();
            if (after.sequence() - sentAt < MIN_FRESH_FRAMES) {
                throw new IllegalStateException(request + ": the panel stopped sending status, result unknown");
            }
            if (!settled || !after.states().equals(before.states()) || after.states().contains(IndicatorState.FLASHING)
                    || keypad.delayNotices() > noticesBefore) {
                throw new IllegalStateException(request + ": not confirmed by the panel, not safe to press again");
            }
            logger.debug("{}: press {} had no effect", request, press);
        }
        throw new IllegalStateException(request + ": no effect after " + MAX_PRESSES + " presses");
    }

    private static boolean matches(IndicatorState state, boolean on) {
        return on ? state != IndicatorState.OFF && state != IndicatorState.UNKNOWN : state == IndicatorState.OFF;
    }

    /** The panel may hold the pump, spa and heaters for a while before they change, with the pump LED flashing. */
    private static boolean hasDelay(int key) {
        return key == KeypadKeys.PUMP || key == KeypadKeys.SPA || key == KeypadKeys.POOL_HEATER
                || key == KeypadKeys.SPA_HEATER;
    }

    private static boolean pumpFlashing(LedSnapshot snapshot) {
        return KeypadInterface.stateForKey(snapshot, KeypadKeys.PUMP) == IndicatorState.FLASHING;
    }

    private static boolean waitFor(BooleanSupplier condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline >= 0) {
                return false;
            }
            Thread.sleep(POLL_MILLIS);
        }
        return true;
    }

    @Override
    public void close() {
        executor.shutdownNow();
        keypad.clearPresses();
    }
}
