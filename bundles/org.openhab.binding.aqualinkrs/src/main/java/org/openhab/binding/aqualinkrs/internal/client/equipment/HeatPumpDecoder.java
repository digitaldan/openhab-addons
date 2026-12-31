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
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;

/**
 * Passively decodes a Jandy heat pump / chiller.
 * <p>
 * Mirrors AqualinkD {@code processPacketToHeatPump} / {@code processPacketFromHeatPump} ({@code devices_jandy.c} ~lines
 * 1093-1177). The panel pings with command {@code 0x0c} (byte {@code packet[4]} requesting off/enable/heat/cool) and
 * the
 * heat pump replies (to master) with command {@code 0x0d} whose state byte ({@code packet[4]}, payload 0) is:
 * <ul>
 * <li>{@code 0x40} = enabled but not running ({@link IndicatorState#ENABLED})</li>
 * <li>{@code 0x48} = heating ({@link IndicatorState#ON})</li>
 * <li>{@code 0x68} = cooling/chiller on ({@link IndicatorState#ON})</li>
 * </ul>
 * Address range 0x70-0x73 ({@code rs_devices.h} {@code JANDY_DEV_HPUMP_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class HeatPumpDecoder extends AbstractRangeDecoder {

    /** Heat pump status reply command (to master). */
    private static final int CMD_HP_STATUS = 0x0D;
    private static final int STATE_INDEX = 0;

    private static final int STATE_ENABLED = 0x40;
    private static final int STATE_HEATING = 0x48;
    private static final int STATE_COOLING = 0x68;

    public HeatPumpDecoder() {
        super(0x70, 0x73, DeviceReadFlag.HEAT_PUMP, DeviceKind.CHILLER);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame response = exchange.response();
        if (response == null || response.command() != CMD_HP_STATUS || response.payloadLength() <= STATE_INDEX) {
            return;
        }

        IndicatorState indicator = switch (response.byteAt(STATE_INDEX)) {
            case STATE_HEATING, STATE_COOLING -> IndicatorState.ON;
            case STATE_ENABLED -> IndicatorState.ENABLED;
            default -> IndicatorState.UNKNOWN;
        };

        sink.onDeviceUpdate(
                DecodedDeviceUpdate.builder(new DeviceId("heatpump"), DeviceKind.CHILLER).indicator(indicator).build());
    }
}
