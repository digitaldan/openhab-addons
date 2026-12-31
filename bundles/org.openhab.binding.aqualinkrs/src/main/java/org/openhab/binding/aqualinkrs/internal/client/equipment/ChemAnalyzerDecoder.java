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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * Passively decodes a Jandy chemistry analyzer (TruSense pH + ORP sensor).
 * <p>
 * Mirrors AqualinkD {@code processPacketFromJandyChemAnalyzer} and the {@code ph_from_counts} / {@code orp_from_counts}
 * helpers ({@code devices_jandy.c} ~lines 996-1089, plus the TruSense capture notes at the foot of the file). The
 * analyzer answers a poll (command {@code 0x20}) with a reply addressed to master using command {@code 0x28}. The reply
 * payload is {@code 0x20 SUBADDR HI LO}:
 * <ul>
 * <li>payload 0 = {@code 0x20} marker</li>
 * <li>payload 1 = sub-address: {@code 0x01} = pH ADC counts, {@code 0x02} = ORP ADC counts</li>
 * <li>payload 2 / 3 = big-endian 16-bit ADC counts ({@code hi*256 + lo})</li>
 * </ul>
 * Counts are converted using the blueprint formulas: pH via {@code ph_from_counts} (the passive layer has no water
 * temperature, so the standard 25 &deg;C reference is used) and ORP via {@code orp_from_counts}.
 * <p>
 * Address range 0x84-0x87 ({@code rs_devices.h} {@code JANDY_DEV_CHEM_ANLZ_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ChemAnalyzerDecoder extends AbstractRangeDecoder {

    /** TruSense data reply command (to master), AqualinkD {@code packet[3] == 0x28}. */
    private static final int CMD_TRUSENSE_DATA = 0x28;
    private static final int MARKER = 0x20;
    private static final int SUBADDR_PH = 0x01;
    private static final int SUBADDR_ORP = 0x02;

    private static final int MARKER_INDEX = 0;
    private static final int SUBADDR_INDEX = 1;
    private static final int HI_INDEX = 2;
    private static final int LO_INDEX = 3;

    /** Default water temperature (&deg;C) used for the Nernst slope when none is known passively. */
    private static final double DEFAULT_TEMP_C = 25.0;

    public ChemAnalyzerDecoder() {
        super(0x84, 0x87, DeviceReadFlag.CHEM_ANALYZER, DeviceKind.CHEMISTRY_MONITOR);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame response = exchange.response();
        if (response == null || response.command() != CMD_TRUSENSE_DATA || response.payloadLength() <= LO_INDEX) {
            return;
        }
        if (response.byteAt(MARKER_INDEX) != MARKER) {
            return;
        }

        int counts = (response.byteAt(HI_INDEX) * 256) + response.byteAt(LO_INDEX);
        DeviceId deviceId = new DeviceId("chem-analyzer");

        switch (response.byteAt(SUBADDR_INDEX)) {
            case SUBADDR_PH -> sink.onDeviceUpdate(DecodedDeviceUpdate.builder(deviceId, DeviceKind.CHEMISTRY_MONITOR)
                    .ph(phFromCounts(counts)).build());
            case SUBADDR_ORP -> sink.onDeviceUpdate(DecodedDeviceUpdate.builder(deviceId, DeviceKind.CHEMISTRY_MONITOR)
                    .orp(orpFromCounts(counts)).build());
            default -> {
            }
        }
    }

    /**
     * pH from 12-bit ADC counts, per the blueprint {@code ph_from_counts}.
     *
     * @param counts the ADC counts (0..4095)
     * @return the computed pH value
     */
    static double phFromCounts(int counts) {
        final int nBits = 12;
        final double vRef = 3.3;
        final double vMid = 1.650;
        final double gainPh = 12.745;

        double v = ((double) counts / ((1 << nBits) - 1)) * vRef;
        double vElecMv = (v - vMid) * 1000.0 / gainPh;
        double slope = 59.16 * (DEFAULT_TEMP_C + 273.15) / 298.15;
        return 7.0 + (vElecMv / slope);
    }

    /**
     * ORP (mV) from ADC counts, per the blueprint {@code orp_from_counts}.
     *
     * @param counts the ADC counts (0..4095)
     * @return the computed ORP in millivolts
     */
    static int orpFromCounts(int counts) {
        return (int) Math.round(-1909.25 + 0.93294 * counts);
    }
}
