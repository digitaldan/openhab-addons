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
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterFault;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Passively decodes a Jandy JXi heater.
 * <p>
 * Mirrors AqualinkD {@code processPacketToJandyJXiHeater} / {@code processPacketFromJandyJXiHeater}
 * ({@code devices_jandy.c} ~lines 693-868). The panel pings the heater with command {@code CMD_JXI_PING} (0x0c)
 * carrying
 * pool setpoint in {@code packet[5]} (payload 1), spa setpoint in {@code packet[6]} (payload 2) and current water temp
 * in {@code packet[7]} (payload 3, 0xFF = off). The heater replies (to master) with command {@code CMD_JXI_STATUS}
 * (0x0d) whose error byte is {@code packet[6]} (payload 2). Per the blueprint, error byte {@code 0x00} means no fault;
 * any non-zero value (e.g. {@code 0x10} high-limit, {@code 0x02} water sensor, {@code 0x08} aux monitor) is a fault.
 * <p>
 * Address range 0x68-0x6B ({@code rs_devices.h} {@code JANDY_DEV_JXI_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class JxiHeaterDecoder extends AbstractRangeDecoder {

    /** {@code CMD_JXI_PING} from {@code aq_serial.h}: panel -> heater ping carrying setpoints + water temp. */
    private static final int CMD_JXI_PING = 0x0C;
    /** {@code CMD_JXI_STATUS} from {@code aq_serial.h}: JXi reply (to master) carrying the error byte. */
    private static final int CMD_JXI_STATUS = 0x0D;
    /** JXi error byte payload index ({@code packet[6]}). */
    private static final int ERROR_INDEX = 2;
    /** Ping payload indices ({@code packet[4..7]}): mode, pool setpoint, spa setpoint, water temp. */
    private static final int PING_MODE_INDEX = 0;
    private static final int PING_POOL_SP_INDEX = 1;
    private static final int PING_SPA_SP_INDEX = 2;
    private static final int PING_WATER_TEMP_INDEX = 3;
    /** A ping byte of {@code 0xFF} means "not present / heater off". */
    private static final int PING_UNSET = 0xFF;
    /** Ping mode values that mean the SPA is the active (circulating) body; otherwise the pool is. */
    private static final int MODE_SPA = 0x12;
    private static final int MODE_SPA_HEATING = 0x1A;

    // Stable ids shared with the iAqualink/keypad paths so the heater's setpoint merges onto one logical device.
    private static final DeviceId POOL_HEATER_ID = new DeviceId("pool-heater");
    private static final DeviceId SPA_HEATER_ID = new DeviceId("spa-heater");

    private final TemperatureUnit unit;

    public JxiHeaterDecoder() {
        this(TemperatureUnit.FAHRENHEIT);
    }

    /**
     * @param unit the unit the panel reports temperatures in
     */
    public JxiHeaterDecoder(TemperatureUnit unit) {
        super(0x68, 0x6B, DeviceReadFlag.JXI_HEATER, DeviceKind.HEATER_UNIT);
        this.unit = unit;
    }

    private Temperature degrees(int value) {
        return new Temperature(value, unit);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        // The panel -> heater PING (0x0c) is AqualinkD's authoritative, fixed-offset source for the heater setpoints
        // and
        // the current water temperature - independent of the iAqualink 0x70 packet shape. Decode it from the poll
        // frame.
        decodePing(exchange.poll(), sink);

        BusFrame response = exchange.response();
        if (response == null || response.command() != CMD_JXI_STATUS || response.payloadLength() <= ERROR_INDEX) {
            return;
        }

        int errorByte = response.byteAt(ERROR_INDEX);
        HeaterFault fault = errorByte == 0x00 ? HeaterFault.NONE : HeaterFault.FAULT;

        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(new DeviceId("heater-jxi"), DeviceKind.HEATER_UNIT)
                .heaterFault(fault).build());
    }

    private void decodePing(BusFrame ping, PanelUpdateSink sink) {
        if (ping.command() != CMD_JXI_PING || ping.payloadLength() <= PING_WATER_TEMP_INDEX) {
            return;
        }
        int poolSetpoint = ping.byteAt(PING_POOL_SP_INDEX);
        if (poolSetpoint != PING_UNSET) {
            sink.onDeviceUpdate(DecodedDeviceUpdate.builder(POOL_HEATER_ID, DeviceKind.POOL_HEATER)
                    .setpoint(degrees(poolSetpoint)).build());
        }
        int spaSetpoint = ping.byteAt(PING_SPA_SP_INDEX);
        if (spaSetpoint != PING_UNSET) {
            sink.onDeviceUpdate(DecodedDeviceUpdate.builder(SPA_HEATER_ID, DeviceKind.SPA_HEATER)
                    .setpoint(degrees(spaSetpoint)).build());
        }
        int waterTemp = ping.byteAt(PING_WATER_TEMP_INDEX);
        if (waterTemp != PING_UNSET) {
            // The single water sensor reads the circulating body; route by the mode byte (mirrors AqualinkD).
            int mode = ping.byteAt(PING_MODE_INDEX);
            DecodedSystemUpdate.Builder system = DecodedSystemUpdate.builder();
            if (mode == MODE_SPA || mode == MODE_SPA_HEATING) {
                system.spaTemp(degrees(waterTemp));
            } else {
                system.poolTemp(degrees(waterTemp));
            }
            sink.onSystemUpdate(system.build());
        }
    }
}
