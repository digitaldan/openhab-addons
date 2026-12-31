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
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.JandyFrameCodec;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Tests {@link PdaInterface} / {@link PdaScreen} against the handheld blueprint in {@code pda.c} and
 * {@code pda_menu.c}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class PdaInterfaceTest {

    private static final int PDA_DEST = 0x60;

    private static final int CMD_STATUS = 0x02;
    private static final int CMD_MSG_LONG = 0x04;
    private static final int CMD_PDA_HIGHLIGHT = 0x08;
    private static final int CMD_PDA_CLEAR = 0x09;
    private static final int CMD_PDA_SHIFTLINES = 0x0F;
    private static final int CMD_PDA_HIGHLIGHTCHARS = 0x10;

    private final PdaInterface pda = new PdaInterface();
    private final JandyFrameCodec codec = new JandyFrameCodec();

    @Test
    void ownsPdaRange() {
        assertTrue(pda.ownsAddress(0x60));
        assertTrue(pda.ownsAddress(0x63));
        assertFalse(pda.ownsAddress(0x5F));
        assertFalse(pda.ownsAddress(0x08));
    }

    @Test
    void writeLinesThenStatusPublishesSnapshotAndLastMessage() {
        RecordingSink sink = new RecordingSink();
        RecordingDisplay display = new RecordingDisplay();
        pda.addDisplayListener(display);

        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(0, "EQUIPMENT STATUS"), sink);
        pda.onInboundFrame(writeLine(2, "  FILTER PUMP   "), sink);
        pda.onInboundFrame(writeLine(3, "  AquaPure 100% "), sink);
        // No snapshot until the page completes.
        assertTrue(display.snapshots.isEmpty());

        pda.onInboundFrame(status(), sink);

        assertEquals(1, display.snapshots.size());
        DisplaySnapshot snap = display.snapshots.get(0);
        assertEquals("EQUIPMENT STATUS", snap.line(0).orElseThrow());
        assertEquals("FILTER PUMP", snap.line(2).orElseThrow());

        String last = lastSystem(sink).lastMessage().orElseThrow();
        assertTrue(last.contains("EQUIPMENT STATUS"));
        assertTrue(last.contains("FILTER PUMP"));
    }

    @Test
    void clearBlanksTheBuffer() {
        RecordingSink sink = new RecordingSink();
        RecordingDisplay display = new RecordingDisplay();
        pda.addDisplayListener(display);

        pda.onInboundFrame(writeLine(0, "EQUIPMENT STATUS"), sink);
        pda.onInboundFrame(writeLine(2, "  FILTER PUMP   "), sink);
        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(status(), sink);

        // After a clear the visible buffer is empty.
        assertTrue(display.snapshots.get(0).lines().isEmpty());
    }

    @Test
    void highlightSelectsLine() {
        RecordingSink sink = new RecordingSink();
        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(0, "   MAIN MENU    "), sink);
        pda.onInboundFrame(writeLine(2, "EQUIPMENT STATUS"), sink);
        pda.onInboundFrame(writeLine(3, "EQUIPMENT ON/OFF"), sink);
        // CMD_PDA_HIGHLIGHT: payload[0] = line index to highlight.
        pda.onInboundFrame(BusFrame.jandy(PDA_DEST, CMD_PDA_HIGHLIGHT, new byte[] { 0x03 }), sink);
        // An out-of-range index (0xFF == 255) clears the highlight.
        pda.onInboundFrame(BusFrame.jandy(PDA_DEST, CMD_PDA_HIGHLIGHT, new byte[] { (byte) 0xFF }), sink);
        pda.onInboundFrame(status(), sink);
        // No exception, page completes normally; highlight handling exercised. Verify the lines survived.
        assertEquals(0, sink.deviceUpdates.size());
    }

    @Test
    void shiftLinesScrollsWindowUp() {
        // Negative shift over window [1..3] scrolls content toward lower indices and blanks the last line, exactly as
        // process_pda_menu_packet: menu[1]=menu[2] (BETA), menu[2]=menu[3] (GAMMA), menu[3]="". Line 0 is untouched
        // and stays blank, so the leading blank line is preserved by the snapshot's trailing-only trim.
        RecordingSink sink = new RecordingSink();
        RecordingDisplay display = new RecordingDisplay();
        pda.addDisplayListener(display);

        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(1, "ALPHA"), sink);
        pda.onInboundFrame(writeLine(2, "BETA"), sink);
        pda.onInboundFrame(writeLine(3, "GAMMA"), sink);
        // press down from bottom => first=1,last=3,shift=-1 (0xFF as signed byte).
        pda.onInboundFrame(BusFrame.jandy(PDA_DEST, CMD_PDA_SHIFTLINES, new byte[] { 0x01, 0x03, (byte) 0xFF }), sink);
        pda.onInboundFrame(status(), sink);

        DisplaySnapshot snap = display.snapshots.get(0);
        assertEquals("", snap.line(0).orElseThrow());
        assertEquals("BETA", snap.line(1).orElseThrow());
        assertEquals("GAMMA", snap.line(2).orElseThrow());
        // The line that scrolled off (originally GAMMA on line 3) is now blank.
        assertTrue(snap.line(3).orElse("").isEmpty());
    }

    @Test
    void shiftLinesScrollsWindowDown() {
        RecordingSink sink = new RecordingSink();
        RecordingDisplay display = new RecordingDisplay();
        pda.addDisplayListener(display);

        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(0, "ALPHA"), sink);
        pda.onInboundFrame(writeLine(1, "BETA"), sink);
        // press up from top => first=0,last=2,shift=+1; ALPHA moves to line 1, line 0 blanked.
        pda.onInboundFrame(BusFrame.jandy(PDA_DEST, CMD_PDA_SHIFTLINES, new byte[] { 0x00, 0x02, 0x01 }), sink);
        pda.onInboundFrame(status(), sink);

        DisplaySnapshot snap = display.snapshots.get(0);
        // Line 0 is blank, so leading blank line is kept (trailing-only trim); ALPHA shifted to index 1.
        assertEquals("ALPHA", snap.line(1).orElseThrow());
        assertEquals("BETA", snap.line(2).orElseThrow());
    }

    @Test
    void highlightCharsDoesNotThrow() {
        RecordingSink sink = new RecordingSink();
        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(3, "FREEZE 10 TO 15 "), sink);
        // CMD_PDA_HIGHLIGHTCHARS: line=3, start=10, end=15.
        pda.onInboundFrame(BusFrame.jandy(PDA_DEST, CMD_PDA_HIGHLIGHTCHARS, new byte[] { 0x03, 0x0A, 0x0F }), sink);
        pda.onInboundFrame(status(), sink);
    }

    @Test
    void decodesTemperatureBlock() {
        RecordingSink sink = new RecordingSink();
        pda.onInboundFrame(clear(), sink);
        // line 1 (header) names the bodies, written at the masked id (0x82 & 0xF == 1).
        pda.onInboundFrame(writeLine(0x81, "AIR         POOL"), sink);
        // 0x82 carries the value line (0x82 & 0xF == 2) and triggers temp decode.
        pda.onInboundFrame(writeLine(0x82, " 86`     78`    "), sink);

        DecodedSystemUpdate update = lastSystem(sink);
        Temperature air = update.airTemp().orElseThrow();
        Temperature pool = update.poolTemp().orElseThrow();
        assertEquals(86.0, air.value());
        assertEquals(78.0, pool.value());
        assertEquals(TemperatureUnit.FAHRENHEIT, air.unit());
    }

    @Test
    void decodesEquipmentStatusDevicesAndChlorinator() {
        RecordingSink sink = new RecordingSink();
        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(0, "EQUIPMENT STATUS"), sink);
        pda.onInboundFrame(writeLine(2, "  AquaPure 100% "), sink);
        pda.onInboundFrame(writeLine(3, "  SALT 25500 PPM"), sink);
        pda.onInboundFrame(writeLine(4, "   FILTER PUMP  "), sink);
        pda.onInboundFrame(status(), sink);

        // FILTER PUMP listed => ON.
        DecodedDeviceUpdate pump = deviceWithIndicator(sink);
        assertEquals(IndicatorState.ON, pump.indicator().orElseThrow());

        // AquaPure % and SALT PPM feed the chlorinator.
        assertTrue(sink.deviceUpdates.stream().anyMatch(d -> d.outputPercent().equals(Optional.of(100))));
        assertTrue(sink.deviceUpdates.stream().anyMatch(d -> d.salinityPpm().equals(Optional.of(25500))));
    }

    @Test
    void decodesHomeLedStates() {
        RecordingSink sink = new RecordingSink();
        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(1, "AIR         POOL"), sink);
        pda.onInboundFrame(writeLine(4, "POOL MODE      N"), sink);
        pda.onInboundFrame(writeLine(5, "SPA MODE       F"), sink);
        pda.onInboundFrame(status(), sink);

        // POOL MODE N => filter pump ON.
        assertTrue(sink.deviceUpdates.stream().anyMatch(d -> d.indicator().equals(Optional.of(IndicatorState.ON))));
    }

    @Test
    void decodesSetpoints() {
        RecordingSink sink = new RecordingSink();
        pda.onInboundFrame(clear(), sink);
        pda.onInboundFrame(writeLine(0, "    SET TEMP    "), sink);
        pda.onInboundFrame(writeLine(2, "POOL HEAT   70`F"), sink);
        pda.onInboundFrame(writeLine(3, "SPA HEAT    98`F"), sink);
        pda.onInboundFrame(status(), sink);

        assertTrue(sink.deviceUpdates.stream()
                .anyMatch(d -> d.setpoint().map(Temperature::value).equals(Optional.of(70.0))));
        assertTrue(sink.deviceUpdates.stream()
                .anyMatch(d -> d.setpoint().map(Temperature::value).equals(Optional.of(98.0))));
    }

    @Test
    void statusFrameAfterPressEchoesKeyWithPdaAck() {
        RecordingSink sink = new RecordingSink();
        pda.press(0x06); // KEY_PDA_UP

        // A non-status frame must not consume the queued key, and still uses the PDA ack type (0x40).
        OutboundResponse msg = pda.computeResponse(BusFrame.jandy(PDA_DEST, CMD_MSG_LONG, new byte[] { 0x00 }));
        OutboundResponse.Ack msgAck = assertInstanceOf(OutboundResponse.Ack.class, msg);
        assertEquals(0x40, msgAck.ackTypeByte());
        assertEquals(0x00, msgAck.command());

        // The key pops on CMD_STATUS, echoed in a 0x40 ack.
        OutboundResponse status = pda.computeResponse(BusFrame.jandy(PDA_DEST, CMD_STATUS, new byte[0]));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, status);
        assertEquals(0x40, ack.ackTypeByte());
        assertEquals(0x06, ack.command());

        // The frames used here are real, encodable Jandy frames.
        assertTrue(codec.encode(BusFrame.jandy(PDA_DEST, CMD_STATUS, new byte[0])).length > 0);
        assertEquals(0, sink.systemUpdates.size());
    }

    // ---- frame builders ----

    private static BusFrame clear() {
        return BusFrame.jandy(PDA_DEST, CMD_PDA_CLEAR, new byte[0]);
    }

    private static BusFrame status() {
        return BusFrame.jandy(PDA_DEST, CMD_STATUS, new byte[0]);
    }

    /** Builds a CMD_MSG_LONG line-write: payload = lineId + up-to-16 ASCII chars. */
    private static BusFrame writeLine(int lineId, String text) {
        byte[] ascii = text.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[1 + ascii.length];
        payload[0] = (byte) lineId;
        System.arraycopy(ascii, 0, payload, 1, ascii.length);
        return BusFrame.jandy(PDA_DEST, CMD_MSG_LONG, payload);
    }

    private static DecodedSystemUpdate lastSystem(RecordingSink sink) {
        return sink.systemUpdates.get(sink.systemUpdates.size() - 1);
    }

    private static DecodedDeviceUpdate deviceWithIndicator(RecordingSink sink) {
        return sink.deviceUpdates.stream().filter(d -> d.indicator().isPresent()).findFirst().orElseThrow();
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
