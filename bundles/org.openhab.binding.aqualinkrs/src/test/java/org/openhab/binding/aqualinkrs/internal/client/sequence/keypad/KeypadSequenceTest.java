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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.iface.ControlInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplayListener;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplaySnapshot;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.iface.OutboundResponse;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuContext;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.SequenceRunner;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * Behavioural tests for the concrete AllButton keypad sequences.
 * <p>
 * A {@link DriverPanel} stands in for the keypad interface and the panel together. Like a real RS panel it continuously
 * re-publishes its "current screen" on a background thread (so a sequence's {@code awaitDisplay} always sees the screen
 * even though it registers its await just after arming a key). A control thread plays the panel's menu logic: it waits
 * for the next armed key, asserts it matches the expected navigation key, and changes the current screen accordingly.
 * This drives the ported menu navigation deterministically and verifies the right keys are pressed in the right order.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class KeypadSequenceTest {

    private final DriverPanel panel = new DriverPanel();
    private final SequenceRunner runner = new SequenceRunner(panel);

    @AfterEach
    void tearDown() {
        runner.close();
        panel.shutdown();
    }

    @Test
    @Timeout(15)
    void setpointStepsUpToTargetAndConfirms() throws Exception {
        CompletableFuture<@Nullable Void> result = runner
                .submit(new KeypadSetSetpointSequence(KeypadSetSetpointSequence.Target.POOL, 80));

        // SET TEMP -> SET POOL TEMP -> field "POOL 78", step up to 80, confirm.
        panel.expect(KeypadKeys.MENU, "PRESS ENTER* TO SELECT");
        panel.expect(KeypadKeys.RIGHT, "SET TEMP");
        panel.expect(KeypadKeys.ENTER, "SET TEMP"); // entered the SET TEMP sub-menu
        panel.expect(KeypadKeys.RIGHT, "SET POOL TEMP");
        panel.expect(KeypadKeys.ENTER, "POOL 78`F"); // field shows current value
        panel.expect(KeypadKeys.RIGHT, "POOL 79`F");
        panel.expect(KeypadKeys.RIGHT, "POOL 80`F");
        panel.expect(KeypadKeys.ENTER, "POOL TEMP IS SET TO 80");

        result.get(10, TimeUnit.SECONDS);

        // Exact key order: MENU, RIGHT(SET TEMP), ENTER, RIGHT(SET POOL TEMP), ENTER, RIGHT, RIGHT (78->80), ENTER.
        assertEquals(List.of(KeypadKeys.MENU, KeypadKeys.RIGHT, KeypadKeys.ENTER, KeypadKeys.RIGHT, KeypadKeys.ENTER,
                KeypadKeys.RIGHT, KeypadKeys.RIGHT, KeypadKeys.ENTER), panel.armedKeys());
    }

    @Test
    @Timeout(15)
    void swgStepsDownByFiveUsingLeft() throws Exception {
        CompletableFuture<@Nullable Void> result = runner.submit(new KeypadSetChlorinatorSequence(50, false));

        panel.expect(KeypadKeys.MENU, "PRESS ENTER* TO SELECT");
        panel.expect(KeypadKeys.RIGHT, "SET AQUAPURE");
        panel.expect(KeypadKeys.ENTER, "SET AQUAPURE");
        panel.expect(KeypadKeys.RIGHT, "SET POOL SP");
        panel.expect(KeypadKeys.ENTER, "POOL SP 60%"); // field shows current value
        panel.expect(KeypadKeys.LEFT, "POOL SP 55%");
        panel.expect(KeypadKeys.LEFT, "POOL SP 50%");
        panel.expect(KeypadKeys.ENTER, "POOL SP IS SET TO 50%");

        result.get(10, TimeUnit.SECONDS);

        assertTrue(panel.armedKeys().contains(KeypadKeys.LEFT), "decreasing percent should use LEFT");
        assertEquals(KeypadKeys.ENTER, panel.armedKeys().get(panel.armedKeys().size() - 1));
    }

    @Test
    @Timeout(15)
    void swgPercentIsRoundedToTheNearestFive() throws Exception {
        CompletableFuture<@Nullable Void> result = runner.submit(new KeypadSetChlorinatorSequence(52, false));

        panel.expect(KeypadKeys.MENU, "SET AQUAPURE");
        panel.expect(KeypadKeys.ENTER, "SET POOL SP");
        panel.expect(KeypadKeys.ENTER, "POOL SP 45%");
        panel.expect(KeypadKeys.RIGHT, "POOL SP 50%");
        panel.expect(KeypadKeys.ENTER, "POOL SP IS SET TO 50%");

        result.get(10, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(15)
    void unreachableValueCancelsInsteadOfSaving() throws Exception {
        CompletableFuture<@Nullable Void> result = runner.submit(new MenuSequence<@Nullable Void>() {
            @Override
            public String name() {
                return "unreachable";
            }

            @Override
            public CompletableFuture<@Nullable Void> run(MenuContext ctx) {
                return KeypadMenu.setNumericField(ctx, "POOL SP", 52, 5);
            }
        });
        panel.currentScreen = "POOL SP 50%";

        assertThrows(ExecutionException.class, () -> result.get(10, TimeUnit.SECONDS));
        assertEquals(List.of(KeypadKeys.CANCEL), panel.armedKeys());
    }

    @Test
    void hourLabelFormatsTwelveHourClock() {
        assertEquals("HOUR 12 AM", KeypadSetClockSequence.hourLabel(0));
        assertEquals("HOUR 7 AM", KeypadSetClockSequence.hourLabel(7));
        assertEquals("HOUR 12 PM", KeypadSetClockSequence.hourLabel(12));
        assertEquals("HOUR 5 PM", KeypadSetClockSequence.hourLabel(17));
    }

    /**
     * A panel stand-in that continuously re-publishes its current screen (mimicking the real panel's display loop) and
     * lets the control thread step the menu by waiting for the next armed key.
     */
    @NonNullByDefault
    private static final class DriverPanel implements ControlInterface {

        private final List<Integer> armed = new CopyOnWriteArrayList<>();
        private final List<DisplayListener> listeners = new CopyOnWriteArrayList<>();
        private volatile String currentScreen = "";
        private volatile boolean programming;
        private volatile boolean active = true;
        private final Thread republisher;

        DriverPanel() {
            republisher = new Thread(() -> {
                while (active) {
                    String screen = currentScreen;
                    if (!screen.isEmpty()) {
                        publish(screen);
                    }
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }, "driver-panel-republisher");
            republisher.setDaemon(true);
            republisher.start();
        }

        void shutdown() {
            active = false;
            republisher.interrupt();
        }

        /**
         * Waits until the sequence arms the next key, asserts it equals {@code expectedKey}, then sets the screen the
         * panel shows next (which the background republisher keeps delivering until the next press).
         */
        void expect(int expectedKey, String nextScreen) throws InterruptedException {
            int target = armed.size() + 1;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (armed.size() < target) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("timed out waiting for key #" + target + " (expected 0x"
                            + Integer.toHexString(expectedKey) + "); armed so far: " + armed);
                }
                Thread.sleep(2);
            }
            int actual = armed.get(target - 1);
            if (actual != expectedKey) {
                throw new AssertionError("expected key #" + target + " to be 0x" + Integer.toHexString(expectedKey)
                        + " but was 0x" + Integer.toHexString(actual));
            }
            currentScreen = nextScreen;
        }

        private void publish(String line) {
            DisplaySnapshot snapshot = DisplaySnapshot.ofLine(line);
            for (DisplayListener listener : listeners) {
                listener.onDisplay(snapshot);
            }
        }

        List<Integer> armedKeys() {
            return List.copyOf(armed);
        }

        @Override
        public void armNavigation(int keyCode) {
            armed.add(keyCode);
        }

        @Override
        public InterfaceKind kind() {
            return InterfaceKind.KEYPAD;
        }

        @Override
        public boolean ownsAddress(int destination) {
            return false;
        }

        @Override
        public void onInboundFrame(BusFrame frame, PanelUpdateSink sink) {
        }

        @Override
        public OutboundResponse computeResponse(BusFrame frame) {
            return new OutboundResponse.Silent();
        }

        @Override
        public void press(int keyCode) {
            armed.add(keyCode);
        }

        @Override
        public void beginProgramming() {
            programming = true;
        }

        @Override
        public void endProgramming() {
            programming = false;
        }

        @Override
        public boolean inProgramming() {
            return programming;
        }

        @Override
        public void addDisplayListener(DisplayListener listener) {
            listeners.add(listener);
        }

        @Override
        public long programmingKeysSent() {
            // The driver consumes each armed key immediately, so the armed count is the transmitted count.
            return armed.size();
        }

        @Override
        public CompletableFuture<@Nullable Void> awaitKeySent(long previousCount) {
            // Arming happens synchronously on the sequence thread before this is called, so the key is already "sent".
            return CompletableFuture.completedFuture(null);
        }
    }
}
