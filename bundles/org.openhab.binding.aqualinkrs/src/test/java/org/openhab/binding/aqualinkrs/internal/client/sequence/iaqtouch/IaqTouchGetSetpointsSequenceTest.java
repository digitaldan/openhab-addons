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
package org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.OutboundResponse;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * Tests {@link IaqTouchGetSetpointsSequence}: it queues {@code KEY_MENU} then {@code KEY_SET_TEMP} (each popped on a
 * touch poll), waits for the Set Temp page - whose buttons the interface decodes into heater setpoints - to load, then
 * navigates {@code MENU -> System Setup -> Freeze Protection}, whose message line 0 the interface decodes into the
 * freeze setpoint.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class IaqTouchGetSetpointsSequenceTest {

    private static final int TOUCH_DEST = 0x33;
    private static final int CMD_PAGE_START = 0x23;
    private static final int CMD_PAGE_BUTTON = 0x24;
    private static final int CMD_PAGE_MSG = 0x25;
    private static final int CMD_PAGE_END = 0x28;
    private static final int CMD_POLL = 0x30;
    private static final int KEY_BUTTON0 = 0x11;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "test-iaqt-nav");
        thread.setDaemon(true);
        return thread;
    });

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
    }

    @Test
    void navigatesMenuThenSetTempAndDecodesSetpoints() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchGetSetpointsSequence(touch, scheduler).run();

        // Step 1: the navigator armed KEY_MENU; the panel poll pops it.
        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        // The Menu page loads; the navigator advances to pressing KEY_SET_TEMP.
        loadPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_TEMP, popKeyOnPoll(touch));

        // Step 2: the Set Temp page loads with the setpoint buttons; the interface decodes the heater setpoints.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_TEMP }), sink);
        touch.onInboundFrame(button(0, "Pool\0Heat\0" + "85"), sink);
        touch.onInboundFrame(button(2, "Spa\0Heat\0" + "104"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Step 3: the freeze leg navigates MENU again, then KEY_SYSTEM_SETUP for the System Setup page.
        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SYSTEM_SETUP, popKeyOnPoll(touch));
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SYSTEM_SETUP }), sink);
        touch.onInboundFrame(button(0, "Freeze\0Protection"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Step 4: pressing the Freeze Protection button loads the Freeze Protection page; line 0 is the setpoint.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_FREEZE_PROTECT }), sink);
        touch.onInboundFrame(messageLine(0, "38 F"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        result.get(5, TimeUnit.SECONDS);

        assertEquals(85.0, setpointById(sink, "pool-heater"));
        assertEquals(104.0, setpointById(sink, "spa-heater"));
        assertEquals(38.0, freezeSetpoint(sink));
    }

    /** Polls the interface until it emits the armed key, draining the empty-ack polls the queue may produce first. */
    private static int popKeyOnPoll(IaqTouchInterface touch) {
        for (int attempt = 0; attempt < 5; attempt++) {
            OutboundResponse response = touch.computeResponse(frame(CMD_POLL, new byte[0]));
            if (response instanceof OutboundResponse.Ack ack && ack.command() != 0x00) {
                return ack.command();
            }
        }
        throw new AssertionError("No key was emitted on the poll");
    }

    private static void loadPage(IaqTouchInterface touch, PanelUpdateSink sink, int pageId) {
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) pageId }), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);
    }

    private static double setpointById(RecordingSink sink, String id) {
        DecodedDeviceUpdate update = sink.deviceUpdates.stream().filter(u -> id.equals(u.deviceId().value()))
                .reduce((first, second) -> second).orElseThrow();
        return update.setpoint().orElseThrow().value();
    }

    private static double freezeSetpoint(RecordingSink sink) {
        DecodedSystemUpdate update = sink.systemUpdates.stream().filter(u -> u.freezeSetpoint().isPresent())
                .reduce((first, second) -> second).orElseThrow();
        return update.freezeSetpoint().orElseThrow().toFahrenheit().value();
    }

    private static BusFrame messageLine(int index, String text) {
        byte[] ascii = text.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[1 + ascii.length];
        payload[0] = (byte) index;
        System.arraycopy(ascii, 0, payload, 1, ascii.length);
        return frame(CMD_PAGE_MSG, payload);
    }

    private static BusFrame frame(int command, byte[] payload) {
        return BusFrame.jandy(TOUCH_DEST, command, payload);
    }

    private static BusFrame button(int index, String name) {
        byte[] ascii = name.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[4 + ascii.length];
        payload[0] = (byte) index;
        payload[1] = 0x00; // state
        payload[2] = 0x00; // unknown
        payload[3] = 0x01; // type
        System.arraycopy(ascii, 0, payload, 4, ascii.length);
        return frame(CMD_PAGE_BUTTON, payload);
    }

    @NonNullByDefault
    private static final class RecordingSink implements PanelUpdateSink {
        final List<DecodedDeviceUpdate> deviceUpdates = new ArrayList<>();
        final List<DecodedSystemUpdate> systemUpdates = new ArrayList<>();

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
}
