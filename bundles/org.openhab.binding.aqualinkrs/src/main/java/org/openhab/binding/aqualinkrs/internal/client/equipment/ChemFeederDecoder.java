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
 * Passively decodes a Jandy chemical feeder (ChemLink-style).
 * <p>
 * Mirrors AqualinkD {@code processPacketFromJandyChemFeeder} ({@code devices_jandy.c} ~lines 943-991). The blueprint
 * documents the current readings in the feeder reply (to master) as:
 * <ul>
 * <li>pH setpoint = {@code raw_data[8] / 10} ({@code packet[8]}, payload 4)</li>
 * <li>chlorine (ORP) setpoint = {@code raw_data[9] * 10} ({@code packet[9]}, payload 5)</li>
 * <li>pH current = {@code raw_data[10] / 10} ({@code packet[10]}, payload 6)</li>
 * <li>chlorine (ORP) current = {@code raw_data[11] * 10} ({@code packet[11]}, payload 7)</li>
 * </ul>
 * This decoder emits the current pH and ORP readings.
 * <p>
 * Address range 0x80-0x83 ({@code rs_devices.h} {@code JANDY_DEV_CHEM_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ChemFeederDecoder extends AbstractRangeDecoder {

    private static final int PH_CURRENT_INDEX = 6;
    private static final int ORP_CURRENT_INDEX = 7;

    public ChemFeederDecoder() {
        super(0x80, 0x83, DeviceReadFlag.CHEM_FEEDER, DeviceKind.CHEMISTRY_MONITOR);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame response = exchange.response();
        if (response == null || response.payloadLength() <= ORP_CURRENT_INDEX) {
            return;
        }

        double ph = response.byteAt(PH_CURRENT_INDEX) / 10.0;
        int orp = response.byteAt(ORP_CURRENT_INDEX) * 10;

        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(new DeviceId("chem"), DeviceKind.CHEMISTRY_MONITOR).ph(ph)
                .orp(orp).build());
    }
}
