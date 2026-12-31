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
package org.openhab.binding.aqualinkrs.internal.client.equipment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpStatus;

/**
 * Tests the {@link EquipmentDecoderRegistry} arm/dispatch sequencing against the AqualinkD {@code processJandyPacket}
 * and {@code processPentairPacket} blueprints.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class EquipmentDecoderRegistryTest {

    @Test
    void pollThenMasterResponseRoutesToDecoder() {
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        CollectingSink sink = new CollectingSink();

        // Poll to SWG (arms), then PPM reply to master (dispatches).
        registry.onFrame(BusFrame.jandy(0x50, 0x11, new byte[] { 50 }), sink);
        assertTrue(sink.deviceUpdates.isEmpty(), "poll alone must not emit");

        registry.onFrame(BusFrame.jandy(0x00, 0x16, new byte[] { 26, 0x00 }), sink);
        assertEquals(1, sink.deviceUpdates.size());
        assertEquals(DeviceKind.CHLORINATOR, sink.last().kind());
        assertEquals(2600, sink.last().salinityPpm().orElseThrow());
    }

    @Test
    void disabledFlagIsIgnored() {
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry
                .withAll(EnumSet.complementOf(EnumSet.of(DeviceReadFlag.CHLORINATOR)));
        CollectingSink sink = new CollectingSink();

        registry.onFrame(BusFrame.jandy(0x50, 0x11, new byte[] { 50 }), sink);
        registry.onFrame(BusFrame.jandy(0x00, 0x16, new byte[] { 26, 0x00 }), sink);
        assertTrue(sink.deviceUpdates.isEmpty(), "disabled SWG flag must produce no updates");
    }

    @Test
    void unexpectedFrameDisarmsAndMarksSwgOffline() {
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        CollectingSink sink = new CollectingSink();

        // Arm on SWG poll, then a non-master frame arrives (device did not answer).
        registry.onFrame(BusFrame.jandy(0x50, 0x11, new byte[] { 50 }), sink);
        registry.onFrame(BusFrame.jandy(0x08, 0x00, new byte[0]), sink); // frame to another device

        assertEquals(1, sink.deviceUpdates.size());
        assertEquals(DeviceKind.CHLORINATOR, sink.last().kind());
        assertEquals(IndicatorState.OFF, sink.last().indicator().orElseThrow());

        // Disarmed: a subsequent master frame must not be mis-routed as the SWG reply.
        sink.deviceUpdates.clear();
        registry.onFrame(BusFrame.jandy(0x00, 0x16, new byte[] { 26, 0x00 }), sink);
        assertTrue(sink.deviceUpdates.isEmpty(), "must be disarmed after unexpected frame");
    }

    @Test
    void pentairFrameDispatchesDirectly() {
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        CollectingSink sink = new CollectingSink();

        byte[] payload = new byte[13];
        payload[5] = 0x0B; // rpm hi
        payload[6] = (byte) 0xB8; // rpm lo -> 3000
        registry.onFrame(BusFrame.pentair(0x00, 0x10, 0x60, 0x07, payload), sink);

        assertEquals(1, sink.deviceUpdates.size());
        assertEquals(DeviceKind.VARIABLE_SPEED_PUMP, sink.last().kind());
        assertEquals(3000, sink.last().rpm().orElseThrow());
        assertEquals(PumpStatus.OK, sink.last().pumpStatus().orElseThrow());
    }

    @Test
    void pentairFlagDisabledIgnored() {
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry
                .withAll(EnumSet.complementOf(EnumSet.of(DeviceReadFlag.PENTAIR_PUMP)));
        CollectingSink sink = new CollectingSink();
        registry.onFrame(BusFrame.pentair(0x00, 0x10, 0x60, 0x07, new byte[13]), sink);
        assertTrue(sink.deviceUpdates.isEmpty());
    }

    @Test
    void backToBackPollsRouteToCorrectDecoders() {
        EquipmentDecoderRegistry registry = EquipmentDecoderRegistry.withAll(EnumSet.allOf(DeviceReadFlag.class));
        CollectingSink sink = new CollectingSink();

        // ePump exchange.
        registry.onFrame(BusFrame.jandy(0x78, 0x44, new byte[0]), sink);
        registry.onFrame(BusFrame.jandy(0x00, 0x1F, new byte[] { 0x44, 0x00, 0x60, 0x27, 0x00 }), sink);
        assertEquals(DeviceKind.VARIABLE_SPEED_PUMP, sink.last().kind());
        assertEquals(2520, sink.last().rpm().orElseThrow());

        // JXi exchange immediately after.
        registry.onFrame(BusFrame.jandy(0x68, 0x0C, new byte[0]), sink);
        registry.onFrame(BusFrame.jandy(0x00, 0x0D, new byte[] { 0x08, 0x00, 0x10 }), sink);
        assertEquals(DeviceKind.HEATER_UNIT, sink.last().kind());
    }
}
