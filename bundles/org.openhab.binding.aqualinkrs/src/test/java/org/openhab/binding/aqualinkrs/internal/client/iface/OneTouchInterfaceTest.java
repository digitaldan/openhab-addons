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
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Tests {@link OneTouchInterface} decode and response against the OneTouch blueprint in {@code onetouch.c} /
 * {@code caculate_ack_packet} (the {@code ONETOUCH} branch).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class OneTouchInterfaceTest {

    private static final int ONE_TOUCH_DEST = 0x40;
    private static final int CMD_STATUS = 0x02;
    private static final int CMD_MSG_LONG = 0x04;
    private static final int CMD_PDA_HIGHLIGHT = 0x08;
    private static final int CMD_PDA_CLEAR = 0x09;
    private static final int CMD_PDA_SHIFTLINES = 0x0F;

    /** The degree glyph the panel paints as a sub-0x20 control char before the unit. */
    private static final char DEGREE = '`'; // back-tick, as shown in the onetouch.c samples ("90`F")

    private final OneTouchInterface oneTouch = new OneTouchInterface();

    @Test
    void ownsOneTouchRange() {
        assertTrue(oneTouch.ownsAddress(0x40));
        assertTrue(oneTouch.ownsAddress(0x43));
        assertFalse(oneTouch.ownsAddress(0x3F));
        assertFalse(oneTouch.ownsAddress(0x08));
    }

    @Test
    void decodesSetTempPageToDisplayAndSetpoints() {
        RecordingSink sink = new RecordingSink();
        RecordingDisplay display = new RecordingDisplay();
        oneTouch.addDisplayListener(display);

        // onetouch.c "Set Temp" sample page.
        paintPage(sink, "    Set Temp    ", "", "Pool Heat   90" + DEGREE + "F", "Spa Heat   102" + DEGREE + "F", "",
                "Maintain     OFF", "Hours  12AM-12AM", "", "Highlight an", "item and press", "Select", "");

        assertEquals(1, display.snapshots.size());
        DisplaySnapshot snapshot = display.snapshots.get(0);
        assertEquals(12, snapshot.lines().size());
        assertTrue(snapshot.contains("Set Temp"));
        assertEquals("Pool Heat   90" + DEGREE + "F", snapshot.line(2).orElseThrow());

        assertEquals(1, sink.systemUpdates.size());
        DecodedSystemUpdate update = sink.systemUpdates.get(0);
        assertTrue(update.lastMessage().orElseThrow().contains("Set Temp"));

        assertTrue(update.poolTemp().isEmpty(), "a setpoint is not a water temperature");
        assertEquals(List.of(Temperature.fahrenheit(90), Temperature.fahrenheit(102)),
                sink.deviceUpdates.stream().map(u -> u.setpoint().orElseThrow()).toList());

        assertEquals(TemperatureUnit.FAHRENHEIT, update.unit().orElseThrow());
    }

    @Test
    void decodesFreezeProtectSetpoint() {
        RecordingSink sink = new RecordingSink();

        // onetouch.c "Freeze Protect" sample page; setpoint on line 3.
        paintPage(sink, " Freeze Protect", "", "", "Temp        38" + DEGREE + "F", "", "", "Use Arrow Keys",
                "to set value.", "Press SELECT", "to continue.", "", "");

        DecodedSystemUpdate update = sink.systemUpdates.get(0);
        Temperature freeze = update.freezeSetpoint().orElseThrow();
        assertEquals(38.0, freeze.value());
        assertEquals(TemperatureUnit.FAHRENHEIT, freeze.unit());
    }

    @Test
    void decodesVersionPanelModel() {
        RecordingSink sink = new RecordingSink();

        // onetouch.c version sample page: model/string on line 5, REV on line 7, no title.
        paintPage(sink, "", "", "", "", " MODEL E0260801 ", "   RS-8 Combo   ", "", "     REV. O.2   ", "", "", "", "");

        DecodedSystemUpdate update = sink.systemUpdates.get(0);
        assertEquals("RS-8 Combo", update.panelModel().orElseThrow());
    }

    @Test
    void shiftLinesScrollsRetainedPage() {
        RecordingSink sink = new RecordingSink();

        // Build a page, then page-down: shift lines up by 1 (last byte 0xff = -1) over lines [1..8], per onetouch.c.
        oneTouch.onInboundFrame(clear(), sink);
        oneTouch.onInboundFrame(line(1, "AAAA"), sink);
        oneTouch.onInboundFrame(line(2, "BBBB"), sink);
        oneTouch.onInboundFrame(shiftLines(1, 8, 0xff), sink);
        oneTouch.onInboundFrame(line(8, "CCCC"), sink);
        oneTouch.onInboundFrame(highlight(2), sink);

        DecodedSystemUpdate update = sink.systemUpdates.get(0);
        // "BBBB" originally on line 2 moved up to line 1; "AAAA" off the top.
        assertTrue(update.lastMessage().orElseThrow().contains("BBBB"));
        assertTrue(update.lastMessage().orElseThrow().contains("CCCC"));
    }

    @Test
    void statusFrameAfterPressEchoesKeyInAck() {
        oneTouch.press(0x04); // KEY_ONET_SELECT

        OutboundResponse response = oneTouch.computeResponse(BusFrame.jandy(ONE_TOUCH_DEST, CMD_STATUS, new byte[0]));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, response);
        assertEquals(0x80, ack.ackTypeByte()); // ACK_ONETOUCH
        assertEquals(AckMode.NORMAL.typeByte(), ack.ackTypeByte());
        assertEquals(0x04, ack.command());
    }

    @Test
    void ackTypeIsAlwaysNormalEvenForMsgLong() {
        // Unlike ALLBUTTON, the ONETOUCH branch never replies with a screen-busy ack type.
        OutboundResponse response = oneTouch.computeResponse(line(0, "anything"));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, response);
        assertEquals(0x80, ack.ackTypeByte());
    }

    @Test
    void nonStatusFrameDoesNotConsumeKey() {
        oneTouch.press(0x04);

        OutboundResponse msg = oneTouch.computeResponse(line(0, "HELLO"));
        assertEquals(0x00, assertInstanceOf(OutboundResponse.Ack.class, msg).command());

        OutboundResponse status = oneTouch.computeResponse(BusFrame.jandy(ONE_TOUCH_DEST, CMD_STATUS, new byte[0]));
        assertEquals(0x04, assertInstanceOf(OutboundResponse.Ack.class, status).command());
    }

    /** Paints all 12 lines as a fresh page (CLEAR, 12x MSG_LONG, HIGHLIGHT completes it). */
    private void paintPage(PanelUpdateSink sink, String... lines12) {
        oneTouch.onInboundFrame(clear(), sink);
        for (int i = 0; i < lines12.length; i++) {
            oneTouch.onInboundFrame(line(i, lines12[i]), sink);
        }
        oneTouch.onInboundFrame(highlight(0), sink);
    }

    private static BusFrame clear() {
        return BusFrame.jandy(ONE_TOUCH_DEST, CMD_PDA_CLEAR, new byte[0]);
    }

    /** CMD_MSG_LONG: payload[0] = line index, payload[1..] = ASCII text. */
    private static BusFrame line(int index, String text) {
        byte[] ascii = text.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[1 + ascii.length];
        payload[0] = (byte) index;
        System.arraycopy(ascii, 0, payload, 1, ascii.length);
        return BusFrame.jandy(ONE_TOUCH_DEST, CMD_MSG_LONG, payload);
    }

    /** CMD_PDA_HIGHLIGHT: payload[0] = highlighted line index. */
    private static BusFrame highlight(int lineIndex) {
        return BusFrame.jandy(ONE_TOUCH_DEST, CMD_PDA_HIGHLIGHT, new byte[] { (byte) lineIndex });
    }

    /** CMD_PDA_SHIFTLINES: payload[0] = first, payload[1] = last, payload[2] = signed shift. */
    private static BusFrame shiftLines(int first, int last, int shift) {
        return BusFrame.jandy(ONE_TOUCH_DEST, CMD_PDA_SHIFTLINES,
                new byte[] { (byte) first, (byte) last, (byte) shift });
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
