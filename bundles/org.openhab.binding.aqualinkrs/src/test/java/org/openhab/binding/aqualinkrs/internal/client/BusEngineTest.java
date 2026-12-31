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
package org.openhab.binding.aqualinkrs.internal.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.equipment.DeviceReadFlag;
import org.openhab.binding.aqualinkrs.internal.client.equipment.EquipmentDecoderRegistry;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.FrameRead;
import org.openhab.binding.aqualinkrs.internal.client.frame.FrameReader;
import org.openhab.binding.aqualinkrs.internal.client.frame.JandyFrameCodec;
import org.openhab.binding.aqualinkrs.internal.client.iface.ControlInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.KeypadInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.OutboundResponse;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.transport.RecordedLink;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Unit tests for {@link BusEngine}: a frame addressed to the emulated keypad must be acked back to the link, and an
 * equipment exchange not addressed to us must be routed to the {@link EquipmentDecoderRegistry}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class BusEngineTest {

    private static final int KEYPAD_ADDRESS = 0x08;
    private static final int CMD_PROBE = 0x00;
    private static final int CMD_STATUS = 0x02;
    private static final int CMD_ACK = 0x01;

    private final JandyFrameCodec codec = new JandyFrameCodec();

    @Test
    void probeAndStatusToOurAddressAreAcked() throws Exception {
        List<byte[]> inbound = List.of(codec.encode(BusFrame.jandy(KEYPAD_ADDRESS, CMD_PROBE, new byte[0])),
                codec.encode(BusFrame.jandy(KEYPAD_ADDRESS, CMD_STATUS, new byte[0])));
        RecordedLink link = new RecordedLink(inbound);
        RecordingSink sink = new RecordingSink();
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        BusEngine engine = new BusEngine(link, new KeypadInterface(), registry, sink);

        engine.start();
        try {
            // The engine should write two acks (one per inbound frame). Wait until both have been written.
            waitUntil(() -> countDecodedAcks(link.written()) >= 2);
        } finally {
            engine.stop();
        }

        List<BusFrame> acks = decodeAll(link.written());
        assertEquals(2, acks.size(), "expected one ack per inbound frame");
        for (BusFrame ack : acks) {
            assertEquals(CMD_ACK, ack.command(), "reply should be a CMD_ACK frame");
            assertEquals(0x00, ack.destination(), "ack is addressed to master 0x00");
        }
        assertTrue(sink.states.contains(GatewayConnectionState.CONNECTED), "engine should report CONNECTED");
    }

    @Test
    void equipmentExchangeNotAddressedToUsIsRoutedToRegistry() throws Exception {
        // Chlorinator two-phase exchange (poll to 0x50, then master response 0x00) as in EquipmentDecoderRegistryTest.
        List<byte[]> inbound = List.of(codec.encode(BusFrame.jandy(0x50, 0x11, new byte[] { 50 })),
                codec.encode(BusFrame.jandy(0x00, 0x16, new byte[] { 26, 0x00 })));
        RecordedLink link = new RecordedLink(inbound);
        RecordingSink sink = new RecordingSink();
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        BusEngine engine = new BusEngine(link, new KeypadInterface(), registry, sink);

        engine.start();
        try {
            waitUntil(() -> !sink.deviceUpdates.isEmpty());
        } finally {
            engine.stop();
        }

        assertFalse(sink.deviceUpdates.isEmpty(), "registry should have produced a device update from the exchange");
        // Equipment frames are not ours, so no ack should be written.
        assertEquals(0, countDecodedAcks(link.written()), "no ack should be written for equipment traffic");
    }

    @Test
    void multipleInterfacesRouteByOwnerWithEavesdropFallback() throws Exception {
        // A primary AllButton keypad (owns 0x08) plus a passive touchscreen eavesdropper (owns nothing). A STATUS frame
        // to our keypad must be acked by the keypad; a 0x70 main-status frame addressed to another device (0x33) is
        // owned by nobody, so the eavesdropper decodes it (into an air-temp system update) and NO ack is written for
        // it.
        // Real RS-combo 0x70 capture: numberBytes=0x0b, air temp (i=9) = 0x62 = 98 F.
        byte[] mainStatus = { 0x0b, 0x00, 0x01, 0x02, 0x03, 0x05, 0x06, 0x07, 0x08, 0x0e, 0x0f, 0x1a, 0x01, 0x00, 0x00,
                0x00, 0x00, 0x57, 0x00, 0x68, 0x00, 0x62, 0x00, 0x53, 0x00, 0x00, 0x00 };
        List<byte[]> inbound = List.of(codec.encode(BusFrame.jandy(KEYPAD_ADDRESS, CMD_STATUS, new byte[0])),
                codec.encode(BusFrame.jandy(0x33, 0x70, mainStatus)));
        RecordedLink link = new RecordedLink(inbound);
        RecordingSink sink = new RecordingSink();
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        List<ControlInterface> interfaces = List.of(new KeypadInterface(KEYPAD_ADDRESS),
                org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface.eavesdropOnly(true,
                        org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit.FAHRENHEIT));
        BusEngine engine = new BusEngine(link, interfaces, registry, sink, null,
                ClientSettings.DEFAULT_RECONNECT_BACKOFF);

        engine.start();
        try {
            waitUntil(() -> sink.lastSystem.get() != null && countDecodedAcks(link.written()) >= 1);
        } finally {
            engine.stop();
        }

        DecodedSystemUpdate system = sink.lastSystem.get();
        assertTrue(system != null && system.airTemp().isPresent(), "eavesdropper should decode 0x70 air temp");
        assertEquals(98.0, system.airTemp().orElseThrow().value(), "air temp from the eavesdropped 0x70");
        assertEquals(1, countDecodedAcks(link.written()),
                "only the keypad's owned STATUS is acked; the eavesdropped 0x70 is not");
    }

    @Test
    void rateLimitsFrameHandlingErrorLogging() throws Exception {
        // A decoder that throws on every owned frame would otherwise log a full stack trace per frame, forever. The
        // engine must log the stack once and then suppress the rest (until a successful dispatch).
        int frameCount = 200;
        List<byte[]> inbound = Collections.nCopies(frameCount,
                codec.encode(BusFrame.jandy(KEYPAD_ADDRESS, CMD_STATUS, new byte[0])));
        RecordedLink link = new RecordedLink(inbound);
        RecordingSink sink = new RecordingSink();
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        ThrowingInterface active = new ThrowingInterface(KEYPAD_ADDRESS);
        BusEngine engine = new BusEngine(link, active, registry, sink);

        Logger engineLogger = (Logger) LoggerFactory.getLogger(BusEngine.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        engineLogger.addAppender(appender);
        try {
            engine.start();
            // Wait until the engine has attempted to handle most frames.
            waitUntil(() -> active.attempts.get() >= frameCount - 5);
        } finally {
            engine.stop();
            engineLogger.detachAppender(appender);
        }

        long withStack = appender.list.stream().filter(e -> e.getLevel() == Level.WARN && e.getThrowableProxy() != null)
                .count();
        long warnEvents = appender.list.stream().filter(e -> e.getLevel() == Level.WARN).count();
        assertTrue(active.attempts.get() >= frameCount - 5, "engine should have attempted many frames");
        assertEquals(1, withStack, "exactly one WARN with a stack trace should be logged for a run of errors");
        // Far fewer log lines than frames handled (the summary interval is 1000, so only the single stack here).
        assertTrue(warnEvents < active.attempts.get(),
                "rate-limited logging should emit far fewer warnings than frames handled");
    }

    /** A control interface that owns a given address and throws on every {@code computeResponse}. */
    @NonNullByDefault
    private static final class ThrowingInterface implements ControlInterface {
        private final int address;
        final AtomicInteger attempts = new AtomicInteger();

        private ThrowingInterface(int address) {
            this.address = address;
        }

        @Override
        public org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind kind() {
            return org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind.KEYPAD;
        }

        @Override
        public boolean ownsAddress(int destination) {
            return destination == address;
        }

        @Override
        public void onInboundFrame(BusFrame frame, PanelUpdateSink sink) {
        }

        @Override
        public OutboundResponse computeResponse(BusFrame frame) {
            attempts.incrementAndGet();
            throw new IllegalStateException("boom");
        }

        @Override
        public void press(int keyCode) {
        }

        @Override
        public void beginProgramming() {
        }

        @Override
        public void endProgramming() {
        }

        @Override
        public boolean inProgramming() {
            return false;
        }

        @Override
        public void armNavigation(int keyCode) {
        }

        @Override
        public void addDisplayListener(org.openhab.binding.aqualinkrs.internal.client.iface.DisplayListener listener) {
        }

        @Override
        public long programmingKeysSent() {
            return 0;
        }

        @Override
        public java.util.concurrent.CompletableFuture<@Nullable Void> awaitKeySent(long previousCount) {
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
    }

    private int countDecodedAcks(byte[] written) {
        return (int) decodeAll(written).stream().filter(f -> f.command() == CMD_ACK).count();
    }

    private List<BusFrame> decodeAll(byte[] written) {
        List<BusFrame> frames = new ArrayList<>();
        RecordedLink replay = new RecordedLink(written);
        FrameReader reader = new FrameReader(replay);
        try {
            while (true) {
                FrameRead read = reader.next();
                if (read instanceof FrameRead.Decoded decoded) {
                    frames.add(decoded.frame());
                } else if (read instanceof FrameRead.Idle) {
                    return frames;
                }
                // Malformed: skip and continue until idle.
            }
        } catch (Exception e) {
            return frames;
        }
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not met within timeout");
            }
            Thread.sleep(2);
        }
    }

    /** Records connection states and device updates the engine pushes. */
    @NonNullByDefault
    private static final class RecordingSink implements PanelUpdateSink {
        final List<GatewayConnectionState> states = new CopyOnWriteArrayList<>();
        final List<DecodedDeviceUpdate> deviceUpdates = new CopyOnWriteArrayList<>();
        final AtomicReference<DecodedSystemUpdate> lastSystem = new AtomicReference<>();

        @Override
        public void onDescriptorDiscovered(PanelDescriptor descriptor) {
        }

        @Override
        public void onDeviceUpdate(DecodedDeviceUpdate update) {
            deviceUpdates.add(update);
        }

        @Override
        public void onSystemUpdate(DecodedSystemUpdate update) {
            lastSystem.set(update);
        }

        @Override
        public void onConnectionState(GatewayConnectionState state) {
            states.add(state);
        }
    }
}
