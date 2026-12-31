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
package org.openhab.binding.aqualinkrs.internal.client.iface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.ack.AckMode;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Tests {@link KeypadInterface} decode and response against the AllButton blueprint in {@code allbutton.c} /
 * {@code caculate_ack_packet}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class KeypadInterfaceTest {

    private static final int ALL_BUTTON_DEST = 0x08;
    private static final int CMD_STATUS = 0x02;
    private static final int CMD_MSG = 0x03;
    private static final int CMD_MSG_LONG = 0x04;

    private final KeypadInterface keypad = new KeypadInterface();

    @Test
    void ownsAllButtonRange() {
        assertTrue(keypad.ownsAddress(0x08));
        assertTrue(keypad.ownsAddress(0x0B));
        assertFalse(keypad.ownsAddress(0x07));
        assertFalse(keypad.ownsAddress(0x30));
    }

    @Test
    void decodesMessageToDisplayAndLastMessage() {
        RecordingSink sink = new RecordingSink();
        RecordingDisplay display = new RecordingDisplay();
        keypad.addDisplayListener(display);

        keypad.onInboundFrame(message("MODEL RS-8 ONLY  "), sink);

        assertEquals(1, display.snapshots.size());
        assertEquals("MODEL RS-8 ONLY", display.snapshots.get(0).text());

        assertEquals(1, sink.systemUpdates.size());
        assertEquals("MODEL RS-8 ONLY", sink.systemUpdates.get(0).lastMessage().orElseThrow());
    }

    @Test
    void decodesAirTemperature() {
        RecordingSink sink = new RecordingSink();
        keypad.onInboundFrame(message("AIR TEMP 75`F   "), sink);

        DecodedSystemUpdate update = sink.systemUpdates.get(0);
        Temperature air = update.airTemp().orElseThrow();
        assertEquals(75.0, air.value());
        assertEquals(TemperatureUnit.FAHRENHEIT, air.unit());
    }

    @Test
    void decodesPoolTemperatureCelsius() {
        RecordingSink sink = new RecordingSink();
        keypad.onInboundFrame(message("POOL TEMP 24`C  "), sink);

        Temperature pool = sink.systemUpdates.get(0).poolTemp().orElseThrow();
        assertEquals(24.0, pool.value());
        assertEquals(TemperatureUnit.CELSIUS, pool.unit());
    }

    @Test
    void statusFrameAfterPressEchoesKeyInAck() {
        keypad.press(0x09); // KEY_MENU

        OutboundResponse response = keypad.computeResponse(BusFrame.jandy(ALL_BUTTON_DEST, CMD_STATUS, new byte[0]));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, response);
        assertEquals(AckMode.NORMAL.typeByte(), ack.ackTypeByte());
        assertEquals(0x09, ack.command());
    }

    @Test
    void nonStatusFrameDoesNotConsumeKey() {
        keypad.press(0x09);

        // A MSG frame must not pop the queued key; ack type for a non-long MSG is NORMAL and command is empty.
        OutboundResponse response = keypad.computeResponse(message("HELLO"));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, response);
        assertEquals(0x00, ack.command());

        // Subsequent STATUS still gets the key.
        OutboundResponse status = keypad.computeResponse(BusFrame.jandy(ALL_BUTTON_DEST, CMD_STATUS, new byte[0]));
        assertEquals(0x09, assertInstanceOf(OutboundResponse.Ack.class, status).command());
    }

    @Test
    void awaitKeySentResolvesWhenProgrammingKeyTransmitted() throws Exception {
        keypad.beginProgramming();
        long before = keypad.programmingKeysSent();

        java.util.concurrent.CompletableFuture<@Nullable Void> signal = keypad.awaitKeySent(before);
        // The key has not been transmitted yet, so the signal must still be pending.
        assertFalse(signal.isDone());

        keypad.armNavigation(0x09);
        // A non-STATUS frame in programming mode does not transmit the armed key (only STATUS does).
        keypad.computeResponse(message("HELLO"));
        assertFalse(signal.isDone());

        // The STATUS poll transmits the armed key, bumping the counter and completing the signal inline.
        keypad.computeResponse(BusFrame.jandy(ALL_BUTTON_DEST, CMD_STATUS, new byte[0]));
        assertTrue(keypad.programmingKeysSent() > before);
        signal.get(1, java.util.concurrent.TimeUnit.SECONDS); // already completed; does not block
        assertTrue(signal.isDone());
    }

    @Test
    void unsentKeyIsDroppedWhenProgrammingStartsAgain() {
        keypad.beginProgramming();
        keypad.armNavigation(0x1D);
        keypad.endProgramming();

        keypad.beginProgramming();
        long before = keypad.programmingKeysSent();
        keypad.computeResponse(BusFrame.jandy(ALL_BUTTON_DEST, CMD_STATUS, new byte[0]));
        assertEquals(before, keypad.programmingKeysSent());
    }

    @Test
    void awaitKeySentAlreadyAboveCompletesImmediately() {
        keypad.beginProgramming();
        keypad.armNavigation(0x09);
        keypad.computeResponse(BusFrame.jandy(ALL_BUTTON_DEST, CMD_STATUS, new byte[0]));
        long after = keypad.programmingKeysSent();

        // Waiting on a threshold already crossed returns an already-completed future.
        assertTrue(keypad.awaitKeySent(after - 1).isDone());
    }

    @Test
    void longMessageUsesScrollAckType() {
        OutboundResponse response = keypad
                .computeResponse(BusFrame.jandy(ALL_BUTTON_DEST, CMD_MSG_LONG, new byte[] { 0x01 }));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, response);
        assertEquals(AckMode.SCREEN_BUSY_SCROLL.typeByte(), ack.ackTypeByte());
    }

    @Test
    void decodesLedStatusIntoCircuitOnOff() {
        RecordingSink sink = new RecordingSink();
        // Real capture from the RS-combo panel: Filter Pump (LED6) + Vanishing Edge = Aux4 (LED8) on.
        keypad.onInboundFrame(ledStatus(0x00, 0x10, 0x01, 0x00, 0x00), sink);
        assertEquals(IndicatorState.ON, latest(sink, "Filter Pump").indicator().orElseThrow());
        assertEquals(IndicatorState.ON, latest(sink, "Aux4").indicator().orElseThrow());
        // Circuits that are off are still surfaced, so they can be switched on.
        assertEquals(IndicatorState.OFF, latest(sink, "Aux3").indicator().orElseThrow());
        assertEquals(IndicatorState.OFF, latest(sink, "Spa").indicator().orElseThrow());
        // Heaters are not, until they have been seen active.
        assertTrue(sink.deviceUpdates.stream().noneMatch(u -> "pool-heater".equals(u.deviceId().value())),
                "unseen heaters are not emitted");

        // Second capture: Pool Light = Aux3 (LED2) turned on (byte0 00 -> 10).
        keypad.onInboundFrame(ledStatus(0x10, 0x10, 0x01, 0x00, 0x00), sink);
        assertEquals(IndicatorState.ON, latest(sink, "Aux3").indicator().orElseThrow());
        assertEquals(IndicatorState.ON, latest(sink, "Filter Pump").indicator().orElseThrow());
    }

    private static DecodedDeviceUpdate latest(RecordingSink sink, String deviceId) {
        return sink.deviceUpdates.stream().filter(u -> deviceId.equals(u.deviceId().value()))
                .reduce((first, second) -> second).orElseThrow();
    }

    /** Builds an AllButton CMD_STATUS frame from raw LED bytes. */
    private static BusFrame ledStatus(int... ledBytes) {
        byte[] payload = new byte[ledBytes.length];
        for (int i = 0; i < ledBytes.length; i++) {
            payload[i] = (byte) ledBytes[i];
        }
        return BusFrame.jandy(ALL_BUTTON_DEST, CMD_STATUS, payload);
    }

    /** Builds an AllButton CMD_MSG frame: payload = index(0) + 16 ASCII chars. */
    private static BusFrame message(String text) {
        byte[] ascii = text.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[1 + ascii.length];
        payload[0] = 0x00; // segment index 0 == complete short message
        System.arraycopy(ascii, 0, payload, 1, ascii.length);
        return BusFrame.jandy(ALL_BUTTON_DEST, CMD_MSG, payload);
    }

    @NonNullByDefault
    private static final class RecordingSink implements PanelUpdateSink {
        final List<DecodedSystemUpdate> systemUpdates = new ArrayList<>();
        final List<DecodedDeviceUpdate> deviceUpdates = new ArrayList<>();

        @Override
        public void onDescriptorDiscovered(PanelDescriptor descriptor) {
        }

        @Override
        public void onDeviceUpdate(DecodedDeviceUpdate update) {
            deviceUpdates.add(update);
        }

        @Override
        public void onSystemUpdate(DecodedSystemUpdate update) {
            systemUpdates.add(update);
        }

        @Override
        public void onConnectionState(GatewayConnectionState state) {
        }
    }

    @NonNullByDefault
    private static final class RecordingDisplay implements DisplayListener {
        final List<DisplaySnapshot> snapshots = new ArrayList<>();

        @Override
        public void onDisplay(@Nullable DisplaySnapshot snapshot) {
            if (snapshot != null) {
                snapshots.add(snapshot);
            }
        }
    }
}
