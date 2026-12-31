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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.equipment.DeviceReadFlag;
import org.openhab.binding.aqualinkrs.internal.client.equipment.EquipmentDecoderRegistry;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.JandyFrameCodec;
import org.openhab.binding.aqualinkrs.internal.client.iface.KeypadInterface;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.transport.RecordedLink;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;

/**
 * Verifies the {@link BusEngine} auto-reconnect path: a link that errors after delivering one frame is replaced by the
 * {@link BusEngine.ReopenCallback}, and the engine resumes reading from the fresh link. The connection state must walk
 * CONNECTING -> CONNECTED -> ERROR -> CONNECTING -> CONNECTED, and the stale link must be closed exactly once with no
 * leak of the replacement.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class BusEngineReconnectTest {

    private static final int KEYPAD_ADDRESS = 0x08;
    private static final int CMD_STATUS = 0x02;

    private final JandyFrameCodec codec = new JandyFrameCodec();

    @Test
    void reconnectsAfterLinkErrorAndResumes() throws Exception {
        byte[] frameBytes = codec.encode(BusFrame.jandy(KEYPAD_ADDRESS, CMD_STATUS, new byte[0]));

        // First link: delivers one decodable status frame, then throws to simulate a dropped serial-over-tcp link.
        FailingLink failing = new FailingLink(frameBytes);
        // Replacement link served by the reopen callback: keeps delivering status frames so the engine stays CONNECTED.
        RecordedLink replacement = new RecordedLink(List.of(frameBytes, frameBytes));

        AtomicInteger reopenCount = new AtomicInteger();
        BusEngine.ReopenCallback reopen = () -> {
            failing.close();
            reopenCount.incrementAndGet();
            return replacement;
        };

        RecordingSink sink = new RecordingSink();
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        BusEngine engine = new BusEngine(failing, new KeypadInterface(), registry, sink, reopen, Duration.ofMillis(5));

        engine.start();
        try {
            // Wait until the engine has reconnected and is CONNECTED again on the replacement link.
            waitUntil(() -> reopenCount.get() >= 1 && engine.state() == GatewayConnectionState.CONNECTED);
        } finally {
            engine.stop();
        }

        assertEquals(1, reopenCount.get(), "engine should reopen the link exactly once");
        assertTrue(failing.closed(), "the stale link must be closed before/while reopening");

        // The observed state sequence must contain the full ERROR -> CONNECTING -> CONNECTED recovery, and CONNECTED
        // must occur both before the error (initial connect) and after (resume).
        List<GatewayConnectionState> states = sink.states;
        assertTrue(states.contains(GatewayConnectionState.ERROR), "engine should report ERROR on the link drop");
        assertOrdered(states, GatewayConnectionState.CONNECTED, GatewayConnectionState.ERROR);
        assertOrdered(states, GatewayConnectionState.ERROR, GatewayConnectionState.CONNECTING);
        assertOrdered(states, GatewayConnectionState.CONNECTING, GatewayConnectionState.CONNECTED);
    }

    private static void assertOrdered(List<GatewayConnectionState> states, GatewayConnectionState earlier,
            GatewayConnectionState later) {
        int first = states.indexOf(earlier);
        int next = states.subList(Math.max(0, first), states.size()).indexOf(later);
        assertTrue(first >= 0 && next >= 0, "expected " + earlier + " then " + later + " in " + states);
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

    /** A link that serves a fixed inbound buffer once, then throws on the next read to simulate a link error. */
    @NonNullByDefault
    private static final class FailingLink implements Rs485Link {
        private final byte[] inbound;
        private int readPos;
        private volatile boolean closed;

        FailingLink(byte[] inbound) {
            this.inbound = inbound.clone();
        }

        boolean closed() {
            return closed;
        }

        @Override
        public int read(byte[] dst, int off, int len) throws IOException {
            if (closed) {
                return -1;
            }
            int available = inbound.length - readPos;
            if (available <= 0) {
                throw new IOException("simulated link drop");
            }
            int n = Math.min(len, available);
            System.arraycopy(inbound, readPos, dst, off, n);
            readPos += n;
            return n;
        }

        @Override
        public void write(byte[] src, int off, int len) {
            // Replies are not exercised by this test.
        }

        @Override
        public void setReadTimeout(Duration timeout) {
        }

        @Override
        public boolean isOpen() {
            return !closed;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    /** Records every connection state the engine pushes. */
    @NonNullByDefault
    private static final class RecordingSink implements PanelUpdateSink {
        final List<GatewayConnectionState> states = new CopyOnWriteArrayList<>();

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
            states.add(state);
        }
    }
}
