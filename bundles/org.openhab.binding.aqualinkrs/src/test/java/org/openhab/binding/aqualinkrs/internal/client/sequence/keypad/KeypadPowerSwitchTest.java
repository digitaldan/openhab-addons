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

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.iface.KeypadInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.OutboundResponse;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * Tests confirmed keypad switching against a small simulated panel.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@Timeout(20)
public class KeypadPowerSwitchTest {

    private static final int OFF = 0;
    private static final int ON = 1;
    private static final int FLASHING = 2;
    private static final int PUMP_LED = 6;
    private static final int SPA_LED = 5;
    private static final Map<Integer, Integer> LED_BY_KEY = Map.of(KeypadKeys.PUMP, PUMP_LED, KeypadKeys.SPA, SPA_LED,
            KeypadKeys.AUX1, 4, KeypadKeys.AUX2, 3, KeypadKeys.AUX3, 2, KeypadKeys.AUX4, 8);

    private final KeypadInterface keypad = new KeypadInterface();
    private final KeypadPowerSwitch powerSwitch = new KeypadPowerSwitch(keypad, Duration.ofMillis(300),
            Duration.ofMillis(1500), Duration.ofMillis(300));
    private final int[] led = new int[20];
    private final List<Integer> pressed = new CopyOnWriteArrayList<>();
    private volatile IntConsumer onKey = this::toggle;
    private volatile boolean polling = true;
    private volatile boolean idle = true;
    private final Thread panel = new Thread(this::runPanel, "test-panel");

    @AfterEach
    void stop() throws InterruptedException {
        powerSwitch.close();
        panel.interrupt();
        panel.join();
    }

    @Test
    void pressesOnceWhenThePanelResponds() throws Exception {
        led[2] = ON;
        set("Aux3", KeypadKeys.AUX3, false).get(5, TimeUnit.SECONDS);
        assertEquals(List.of(KeypadKeys.AUX3), pressed);
        assertEquals(OFF, led[2]);
    }

    @Test
    void doesNotPressWhenAlreadyInTheRequestedState() throws Exception {
        set("Aux3", KeypadKeys.AUX3, false).get(5, TimeUnit.SECONDS);
        assertEquals(List.of(), pressed);
    }

    @Test
    void pressesAgainWhenAPressIsLost() throws Exception {
        led[2] = ON;
        onKey = key -> {
            if (pressed.size() > 1) {
                toggle(key);
            }
        };
        set("Aux3", KeypadKeys.AUX3, false).get(5, TimeUnit.SECONDS);
        assertEquals(List.of(KeypadKeys.AUX3, KeypadKeys.AUX3), pressed);
        assertEquals(OFF, led[2]);
    }

    @Test
    void waitsForAColorLightWithoutPressingAgain() throws Exception {
        onKey = key -> {
            idle = false;
            CompletableFuture.delayedExecutor(900, TimeUnit.MILLISECONDS).execute(() -> {
                toggle(key);
                idle = true;
            });
        };
        set("Aux3", KeypadKeys.AUX3, true).get(5, TimeUnit.SECONDS);
        assertEquals(List.of(KeypadKeys.AUX3), pressed);
        assertEquals(ON, led[2]);
    }

    @Test
    void doesNotPressAgainWhenTheColorMenuNeverEnds() {
        onKey = key -> idle = false;
        assertFails(set("Aux3", KeypadKeys.AUX3, true), "not safe");
        assertEquals(1, pressed.size());
    }

    @Test
    void givesUpAfterThreePresses() {
        onKey = key -> {
        };
        assertFails(set("Aux3", KeypadKeys.AUX3, true), "no effect");
        assertEquals(3, pressed.size());
    }

    @Test
    void waitsForEachCommandBeforeTheNext() throws Exception {
        led[4] = ON;
        led[3] = ON;
        led[2] = ON;
        CompletableFuture<@Nullable Void> first = set("Aux1", KeypadKeys.AUX1, false);
        powerSwitch.set("Aux2", KeypadKeys.AUX2, false);
        powerSwitch.set("Aux3", KeypadKeys.AUX3, false).get(5, TimeUnit.SECONDS);
        assertTrue(first.isDone());
        assertEquals(List.of(KeypadKeys.AUX1, KeypadKeys.AUX2, KeypadKeys.AUX3), pressed);
    }

    @Test
    void spaCoolDownIsNotPressedTwice() throws Exception {
        led[SPA_LED] = ON;
        led[PUMP_LED] = ON;
        onKey = key -> led[PUMP_LED] = FLASHING;
        set("Spa", KeypadKeys.SPA, false).get(5, TimeUnit.SECONDS);
        assertFails(powerSwitch.set("Spa", KeypadKeys.SPA, false), "cool down");
        assertFails(powerSwitch.set("Spa", KeypadKeys.SPA, true), "cool down");
        assertEquals(List.of(KeypadKeys.SPA), pressed);
    }

    @Test
    void doesNotPressAgainWhenSomethingElseChanged() {
        onKey = key -> toggle(KeypadKeys.AUX4);
        assertFails(set("Aux3", KeypadKeys.AUX3, true), "not safe");
        assertEquals(1, pressed.size());
    }

    @Test
    void doesNotPressAgainWhenThePanelGoesQuiet() {
        onKey = key -> polling = false;
        assertFails(set("Aux3", KeypadKeys.AUX3, true), "stopped sending");
        assertEquals(1, pressed.size());
    }

    @Test
    void doesNotPressWithoutStatus() {
        polling = false;
        assertFails(set("Aux3", KeypadKeys.AUX3, true), "no status");
        polling = true;
        assertEquals(List.of(), pressed);
    }

    private CompletableFuture<@Nullable Void> set(String name, int key, boolean on) {
        panel.start();
        return powerSwitch.set(name, key, on);
    }

    private static void assertFails(CompletableFuture<@Nullable Void> result, String message) {
        ExecutionException e = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
        assertTrue(String.valueOf(e.getMessage()).contains(message), e.getMessage());
    }

    private void toggle(int key) {
        int index = LED_BY_KEY.getOrDefault(key, 0);
        led[index] = led[index] == OFF ? ON : OFF;
    }

    private void runPanel() {
        PanelUpdateSink sink = new NoOpSink();
        try {
            while (true) {
                if (polling) {
                    byte[] payload = new byte[5];
                    for (int i = 0; i < led.length; i++) {
                        payload[i / 4] |= (byte) (led[i] << (i % 4 * 2));
                    }
                    BusFrame status = BusFrame.jandy(0x08, 0x02, payload);
                    keypad.onInboundFrame(status, sink);
                    if (keypad.computeResponse(status) instanceof OutboundResponse.Ack ack && ack.command() != 0) {
                        pressed.add(ack.command());
                        onKey.accept(ack.command());
                    }
                }
                if (polling && idle) {
                    keypad.onInboundFrame(BusFrame.jandy(0x08, 0x03, "\0Air Temp 71`F   ".getBytes(US_ASCII)), sink);
                }
                Thread.sleep(10);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static class NoOpSink implements PanelUpdateSink {
        @Override
        public void onDescriptorDiscovered(PanelDescriptor descriptor) {
        }

        @Override
        public void onDeviceUpdate(DecodedDeviceUpdate update) {
        }

        @Override
        public void onSystemUpdate(DecodedSystemUpdate update) {
        }

        @Override
        public void onConnectionState(GatewayConnectionState state) {
        }
    }
}
