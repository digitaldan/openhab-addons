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
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterFault;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;

/**
 * Passively decodes a Jandy LX/LRZ heater.
 * <p>
 * Mirrors AqualinkD {@code processPacketToJandyLXHeater} / {@code processPacketFromJandyLXHeater}
 * ({@code devices_jandy.c} ~lines 870-920). Those functions are largely stubs in the blueprint (they only log the
 * panel-side state). The LX/LXi shares the heat-pump style framing documented in the blueprint comment block: the panel
 * pings with command {@code 0x0c} and the heater replies (to master) with command {@code 0x0d} whose state byte
 * ({@code packet[4]}, payload 0) is {@code 0x40} (off/enabled), {@code 0x48} (heating) or {@code 0x68} (cooling).
 * <p>
 * This decoder surfaces the on/off indicator from that state byte and reports {@link HeaterFault#NONE}; the blueprint
 * does not decode an LX error byte.
 * <p>
 * Address range 0x38-0x3B ({@code rs_devices.h} {@code JANDY_DEV_LX_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class LxHeaterDecoder extends AbstractRangeDecoder {

    /** LX/LXi status reply command (to master). */
    private static final int CMD_LX_STATUS = 0x0D;
    private static final int STATE_INDEX = 0;

    private static final int STATE_OFF = 0x40;
    private static final int STATE_HEATING = 0x48;
    private static final int STATE_COOLING = 0x68;

    public LxHeaterDecoder() {
        super(0x38, 0x3B, DeviceReadFlag.LX_HEATER, DeviceKind.HEATER_UNIT);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame response = exchange.response();
        if (response == null || response.command() != CMD_LX_STATUS || response.payloadLength() <= STATE_INDEX) {
            return;
        }

        IndicatorState indicator = switch (response.byteAt(STATE_INDEX)) {
            case STATE_HEATING, STATE_COOLING -> IndicatorState.ON;
            case STATE_OFF -> IndicatorState.ENABLED;
            default -> IndicatorState.UNKNOWN;
        };

        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(new DeviceId("heater-lx"), DeviceKind.HEATER_UNIT)
                .indicator(indicator).heaterFault(HeaterFault.NONE).build());
    }
}
