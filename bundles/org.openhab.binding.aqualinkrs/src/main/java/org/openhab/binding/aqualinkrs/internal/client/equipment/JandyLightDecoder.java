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
 * Passively decodes a Jandy infinite (watercolor) RS485 light.
 * <p>
 * Mirrors AqualinkD {@code processPacketToJandyLight} / {@code processPacketFromJandyLight} ({@code devices_jandy.c}
 * ~lines 1229-1258, with the capture analysis comment block below it). The panel polls the light with command
 * {@code 0x32}; the light answers (to master) with command {@code 0x33} whose first payload byte ({@code packet[4]},
 * payload 0) carries the current color mode index (the blueprint capture shows this byte tracking the selected color,
 * e.g. {@code 0x2d}).
 * <p>
 * Address range 0xF0-0xF4 ({@code rs_devices.h} {@code JANDY_DEV_JLIGHT_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class JandyLightDecoder extends AbstractRangeDecoder {

    /** Jandy light status reply command (to master). */
    private static final int CMD_LIGHT_STATUS = 0x33;
    private static final int COLOR_MODE_INDEX = 0;

    public JandyLightDecoder() {
        super(0xF0, 0xF4, DeviceReadFlag.INFINITE_LIGHT, DeviceKind.COLOR_LIGHT);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame response = exchange.response();
        if (response == null || response.command() != CMD_LIGHT_STATUS
                || response.payloadLength() <= COLOR_MODE_INDEX) {
            return;
        }

        int index = indexOf(exchange.poll().destination());
        DeviceId deviceId = new DeviceId("light-infinite-" + (index + 1));
        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(deviceId, DeviceKind.COLOR_LIGHT)
                .colorModeIndex(response.byteAt(COLOR_MODE_INDEX)).build());
    }
}
