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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterFault;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpStatus;

/**
 * Tests the per-equipment passive decoders against the AqualinkD byte layouts from {@code devices_jandy.c} /
 * {@code devices_pentair.c}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class EquipmentDecoderTest {

    // ---- Chlorinator (SWG) ----

    @Test
    void chlorinatorDecodesPercentAndPpmAndStatus() {
        // Poll to SWG: CMD_PERCENT (0x11) payload[0]=50% ; reply: CMD_PPM (0x16) payload[0]=ppm/100, payload[1]=status.
        CollectingSink sink = new CollectingSink();
        ChlorinatorDecoder decoder = new ChlorinatorDecoder();

        BusFrame poll = BusFrame.jandy(0x50, 0x11, new byte[] { 50 });
        BusFrame reply = BusFrame.jandy(0x00, 0x16, new byte[] { 26, 0x00 }); // 2600 ppm, GENERATING
        decoder.decode(new EquipmentExchange(poll, reply), sink);

        DecodedDeviceUpdate update = sink.last();
        assertEquals("swg", update.deviceId().value());
        assertEquals(50, update.outputPercent().orElseThrow());
        assertFalse(update.boostActive().orElseThrow());
        assertEquals(2600, update.salinityPpm().orElseThrow());
        assertEquals(IndicatorState.ON, update.indicator().orElseThrow());
    }

    @Test
    void chlorinatorBoostWhenPercentAboveHundred() {
        CollectingSink sink = new CollectingSink();
        ChlorinatorDecoder decoder = new ChlorinatorDecoder();
        BusFrame poll = BusFrame.jandy(0x50, 0x11, new byte[] { 101 });
        decoder.decode(new EquipmentExchange(poll, null), sink);

        DecodedDeviceUpdate update = sink.last();
        assertEquals(100, update.outputPercent().orElseThrow());
        assertTrue(update.boostActive().orElseThrow());
    }

    @Test
    void chlorinatorStatusByteMapsToFaultIndicator() {
        // SWG_STATUS_NO_FLOW = 0x01 -> ChlorinatorStatus.NO_FLOW -> ENABLED indicator (a fault, but generating gate).
        CollectingSink sink = new CollectingSink();
        ChlorinatorDecoder decoder = new ChlorinatorDecoder();
        BusFrame reply = BusFrame.jandy(0x00, 0x16, new byte[] { 30, 0x01 });
        decoder.decode(new EquipmentExchange(BusFrame.jandy(0x50, 0x16, new byte[0]), reply), sink);

        assertEquals(IndicatorState.ENABLED, sink.last().indicator().orElseThrow());
        assertEquals(3000, sink.last().salinityPpm().orElseThrow());
    }

    @Test
    void chlorinatorIgnoresServiceSentinel() {
        // 0xFF in the percent slot is the service/timeout sentinel and must be ignored.
        CollectingSink sink = new CollectingSink();
        ChlorinatorDecoder decoder = new ChlorinatorDecoder();
        decoder.decode(new EquipmentExchange(BusFrame.jandy(0x50, 0x11, new byte[] { (byte) 0xFF }), null), sink);
        assertTrue(sink.deviceUpdates.isEmpty());
    }

    // ---- Jandy ePump ----

    @Test
    void jandyPumpDecodesRpm() {
        // From blueprint: To 0x78 type 0x44 ; From 0x00 type 0x1f payload 0x44 00 60 27 00 -> RPM
        // (0x27*256+0x60)/4=2520.
        CollectingSink sink = new CollectingSink();
        JandyPumpDecoder decoder = new JandyPumpDecoder();
        BusFrame poll = BusFrame.jandy(0x78, 0x44, new byte[] { 0x00, 0x60, 0x27, 0x55 });
        BusFrame reply = BusFrame.jandy(0x00, 0x1F, new byte[] { 0x44, 0x00, 0x60, 0x27, 0x00 });
        decoder.decode(new EquipmentExchange(poll, reply), sink);

        DecodedDeviceUpdate update = sink.last();
        assertEquals("pump1", update.deviceId().value());
        assertEquals(2520, update.rpm().orElseThrow());
        assertEquals(PumpStatus.OK, update.pumpStatus().orElseThrow());
    }

    @Test
    void jandyPumpDecodesWatts() {
        // From blueprint: From 0x00 type 0x1f payload 0x45 00 05 1d 05 -> Watts 0x05*256+0x1d=1309.
        CollectingSink sink = new CollectingSink();
        JandyPumpDecoder decoder = new JandyPumpDecoder();
        BusFrame poll = BusFrame.jandy(0x78, 0x45, new byte[] { 0x00, 0x05, (byte) 0xd4 });
        BusFrame reply = BusFrame.jandy(0x00, 0x1F, new byte[] { 0x45, 0x00, 0x05, 0x1d, 0x05 });
        decoder.decode(new EquipmentExchange(poll, reply), sink);

        assertEquals(1309, sink.last().watts().orElseThrow());
    }

    @Test
    void jandyPumpSecondRangeGetsHigherIndex() {
        JandyPumpDecoder decoder = new JandyPumpDecoder();
        assertTrue(decoder.handles(0xE0));
        CollectingSink sink = new CollectingSink();
        BusFrame poll = BusFrame.jandy(0xE0, 0x44, new byte[0]);
        BusFrame reply = BusFrame.jandy(0x00, 0x1F, new byte[] { 0x44, 0x00, 0x00, 0x00, 0x00 });
        decoder.decode(new EquipmentExchange(poll, reply), sink);
        assertEquals("pump5", sink.last().deviceId().value());
        assertEquals(PumpStatus.OFF, sink.last().pumpStatus().orElseThrow());
    }

    // ---- Pentair pump ----

    @Test
    void pentairPumpDecodesRpmGpmWatts() {
        // Pentair status frame from 0x60. Payload index = wire index - 9.
        // payload: [0]=drive? we set: idx1 mode, idx3/4 watts hi/lo, idx5/6 rpm hi/lo, idx7 gpm, idx11/12 status.
        byte[] payload = new byte[13];
        payload[1] = 0x01; // mode = remote
        payload[3] = 0x02; // watts hi
        payload[4] = 0x00; // watts lo -> 512
        payload[5] = 0x0B; // rpm hi
        payload[6] = (byte) 0xB8; // rpm lo -> 0x0BB8 = 3000
        payload[7] = 60; // gpm
        payload[11] = 0x00;
        payload[12] = 0x00; // status ok
        BusFrame frame = BusFrame.pentair(0x00, 0x10, 0x60, 0x07, payload);

        CollectingSink sink = new CollectingSink();
        new PentairPumpDecoder().decode(new EquipmentExchange(frame, null), sink);

        DecodedDeviceUpdate update = sink.last();
        assertEquals("pump1", update.deviceId().value());
        assertEquals(3000, update.rpm().orElseThrow());
        assertEquals(512, update.watts().orElseThrow());
        assertEquals(60, update.gpm().orElseThrow());
        assertEquals(PumpStatus.OK, update.pumpStatus().orElseThrow());
    }

    @Test
    void pentairPumpReportsOffWhenIdle() {
        byte[] payload = new byte[13];
        BusFrame frame = BusFrame.pentair(0x00, 0x10, 0x61, 0x07, payload);
        CollectingSink sink = new CollectingSink();
        new PentairPumpDecoder().decode(new EquipmentExchange(frame, null), sink);
        assertEquals("pump2", sink.last().deviceId().value());
        assertEquals(PumpStatus.OFF, sink.last().pumpStatus().orElseThrow());
    }

    // ---- JXi heater ----

    @Test
    void jxiHeaterReportsFaultOnHighLimit() {
        // From 0x00 type 0x0d payload 0x08 00 0x10 -> error byte (payload[2]) = 0x10 high limit.
        CollectingSink sink = new CollectingSink();
        BusFrame poll = BusFrame.jandy(0x68, 0x0C, new byte[] { 0x19, 0x5a, 0x66, 0x4f });
        BusFrame reply = BusFrame.jandy(0x00, 0x0D, new byte[] { 0x08, 0x00, 0x10 });
        new JxiHeaterDecoder().decode(new EquipmentExchange(poll, reply), sink);
        assertEquals(HeaterFault.FAULT, sink.last().heaterFault().orElseThrow());
    }

    @Test
    void jxiHeaterReportsNoFault() {
        CollectingSink sink = new CollectingSink();
        BusFrame reply = BusFrame.jandy(0x00, 0x0D, new byte[] { 0x00, 0x00, 0x00 });
        new JxiHeaterDecoder().decode(new EquipmentExchange(BusFrame.jandy(0x68, 0x0C, new byte[0]), reply), sink);
        assertEquals(HeaterFault.NONE, sink.last().heaterFault().orElseThrow());
    }

    @Test
    void jxiPingDecodesSetpointsAndWaterTemp() {
        // Panel -> heater PING (0x0c): mode 0x19 (heat pool, so water temp -> pool), pool SP 0x5a=90, spa SP 0x66=102,
        // water 0x4f=79. AqualinkD's authoritative deterministic source for setpoints + water temp.
        CollectingSink sink = new CollectingSink();
        BusFrame poll = BusFrame.jandy(0x68, 0x0C, new byte[] { 0x19, 0x5a, 0x66, 0x4f });
        BusFrame reply = BusFrame.jandy(0x00, 0x0D, new byte[] { 0x00, 0x00, 0x00 });
        new JxiHeaterDecoder().decode(new EquipmentExchange(poll, reply), sink);

        DecodedDeviceUpdate poolHeater = sink.deviceUpdates.stream()
                .filter(u -> "pool-heater".equals(u.deviceId().value())).findFirst().orElseThrow();
        DecodedDeviceUpdate spaHeater = sink.deviceUpdates.stream()
                .filter(u -> "spa-heater".equals(u.deviceId().value())).findFirst().orElseThrow();
        assertEquals(90.0, poolHeater.setpoint().orElseThrow().value());
        assertEquals(102.0, spaHeater.setpoint().orElseThrow().value());
        assertEquals(79.0, sink.systemUpdates.get(sink.systemUpdates.size() - 1).poolTemp().orElseThrow().value());
    }

    // ---- LX heater ----

    @Test
    void lxHeaterReportsHeatingOn() {
        CollectingSink sink = new CollectingSink();
        BusFrame reply = BusFrame.jandy(0x00, 0x0D, new byte[] { 0x48, 0x00, 0x00 });
        new LxHeaterDecoder().decode(new EquipmentExchange(BusFrame.jandy(0x38, 0x0C, new byte[0]), reply), sink);
        assertEquals(IndicatorState.ON, sink.last().indicator().orElseThrow());
    }

    // ---- Chem feeder ----

    @Test
    void chemFeederDecodesCurrentPhAndOrp() {
        // payload[6]=pH current (/10), payload[7]=ORP current (*10).
        byte[] payload = new byte[8];
        payload[6] = 75; // pH 7.5
        payload[7] = 65; // ORP 650
        CollectingSink sink = new CollectingSink();
        BusFrame reply = BusFrame.jandy(0x00, 0x19, payload);
        new ChemFeederDecoder().decode(new EquipmentExchange(BusFrame.jandy(0x80, 0x19, new byte[0]), reply), sink);
        assertEquals(7.5, sink.last().ph().orElseThrow(), 0.0001);
        assertEquals(650, sink.last().orp().orElseThrow());
    }

    // ---- Chem analyzer (TruSense) ----

    @Test
    void chemAnalyzerDecodesPhCounts() {
        // Reply cmd 0x28 payload 0x20 0x01 HI LO. counts 2341 -> ph_from_counts.
        int counts = 2341;
        byte[] payload = new byte[] { 0x20, 0x01, (byte) (counts >> 8), (byte) (counts & 0xFF) };
        CollectingSink sink = new CollectingSink();
        BusFrame reply = BusFrame.jandy(0x00, 0x28, payload);
        new ChemAnalyzerDecoder().decode(new EquipmentExchange(BusFrame.jandy(0x84, 0x20, new byte[0]), reply), sink);
        assertEquals(ChemAnalyzerDecoder.phFromCounts(counts), sink.last().ph().orElseThrow(), 0.0001);
    }

    @Test
    void chemAnalyzerDecodesOrpCounts() {
        int counts = 2916;
        byte[] payload = new byte[] { 0x20, 0x02, (byte) (counts >> 8), (byte) (counts & 0xFF) };
        CollectingSink sink = new CollectingSink();
        BusFrame reply = BusFrame.jandy(0x00, 0x28, payload);
        new ChemAnalyzerDecoder().decode(new EquipmentExchange(BusFrame.jandy(0x84, 0x20, new byte[0]), reply), sink);
        assertEquals(ChemAnalyzerDecoder.orpFromCounts(counts), sink.last().orp().orElseThrow());
    }

    // ---- Heat pump ----

    @Test
    void heatPumpReportsCoolingOn() {
        CollectingSink sink = new CollectingSink();
        BusFrame reply = BusFrame.jandy(0x00, 0x0D, new byte[] { 0x68, 0x00, 0x00 });
        new HeatPumpDecoder().decode(new EquipmentExchange(BusFrame.jandy(0x70, 0x0C, new byte[0]), reply), sink);
        assertEquals(IndicatorState.ON, sink.last().indicator().orElseThrow());
    }

    // ---- Jandy infinite light ----

    @Test
    void jandyLightDecodesColorModeIndex() {
        // Reply cmd 0x33 payload[0]=0x2d -> color mode index 45.
        CollectingSink sink = new CollectingSink();
        BusFrame poll = BusFrame.jandy(0xF0, 0x32, new byte[0]);
        BusFrame reply = BusFrame.jandy(0x00, 0x33, new byte[] { 0x2d, 0x00 });
        new JandyLightDecoder().decode(new EquipmentExchange(poll, reply), sink);
        assertEquals("light-infinite-1", sink.last().deviceId().value());
        assertEquals(0x2d, sink.last().colorModeIndex().orElseThrow());
    }
}
