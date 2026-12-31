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
import org.openhab.binding.aqualinkrs.internal.client.value.PumpStatus;

/**
 * Passively decodes a Jandy ePump.
 * <p>
 * Mirrors AqualinkD {@code processPacketToJandyPump} / {@code processPacketFromJandyPump} ({@code devices_jandy.c}
 * ~lines 587-665). The pump answers a poll with a status frame addressed to master with command
 * {@code CMD_EPUMP_STATUS} (0x1F). The first payload byte ({@code packet[4]}) is the sub-command echo:
 * <ul>
 * <li>{@code CMD_EPUMP_RPM} (0x44): RPM = {@code (packet[7]*256 + packet[6]) / 4} (payload indices 3 and 2; AqualinkD
 * {@code EP_HI_B_RPM}=7, {@code EP_LO_B_RPM}=6).</li>
 * <li>{@code CMD_EPUMP_WATTS} (0x45): watts = {@code packet[8]*256 + packet[7]} (payload indices 4 and 3; AqualinkD
 * {@code EP_HI_B_WAT}=8, {@code EP_LO_B_WAT}=7).</li>
 * </ul>
 * The ePump status frame does not carry pump type or protocol, and AqualinkD only ever derives those from configuration
 * (it sets {@code prclType == JANDY} elsewhere). Here we report a {@link PumpStatus} of {@link PumpStatus#OK} whenever
 * a
 * non-zero RPM or watts reading arrives, and leave pump type/protocol (EPUMP / JANDY) to the domain layer, which knows
 * the pump's configured identity.
 * <p>
 * Address ranges 0x78-0x7B and 0xE0-0xE3 ({@code rs_devices.h} {@code JANDY_DEV_PUMP_*} / {@code JANDY_DEV_PUMP2_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class JandyPumpDecoder extends AbstractRangeDecoder {

    private static final int PUMP2_MIN = 0xE0;
    private static final int PUMP2_MAX = 0xE3;

    /** {@code CMD_EPUMP_STATUS} from {@code aq_serial.h}: ePump status reply frame. */
    private static final int CMD_EPUMP_STATUS = 0x1F;
    /** {@code CMD_EPUMP_RPM} from {@code aq_serial.h}: RPM sub-command echo. */
    private static final int CMD_EPUMP_RPM = 0x44;
    /** {@code CMD_EPUMP_WATTS} from {@code aq_serial.h}: watts sub-command echo. */
    private static final int CMD_EPUMP_WATTS = 0x45;

    public JandyPumpDecoder() {
        super(0x78, 0x7B, DeviceReadFlag.JANDY_PUMP, DeviceKind.VARIABLE_SPEED_PUMP);
    }

    @Override
    public boolean handles(int address) {
        return super.handles(address) || (address >= PUMP2_MIN && address <= PUMP2_MAX);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame response = exchange.response();
        if (response == null || response.command() != CMD_EPUMP_STATUS || response.payloadLength() < 1) {
            return;
        }

        int subCommand = response.byteAt(0);
        DeviceId deviceId = deviceIdFor(exchange.poll().destination());
        DecodedDeviceUpdate.Builder builder = DecodedDeviceUpdate.builder(deviceId, DeviceKind.VARIABLE_SPEED_PUMP);

        if (subCommand == CMD_EPUMP_RPM && response.payloadLength() >= 4) {
            int rpm = ((response.byteAt(3) * 256) + response.byteAt(2)) / 4;
            builder.rpm(rpm).pumpStatus(rpm > 0 ? PumpStatus.OK : PumpStatus.OFF);
        } else if (subCommand == CMD_EPUMP_WATTS && response.payloadLength() >= 5) {
            int watts = (response.byteAt(4) * 256) + response.byteAt(3);
            builder.watts(watts).pumpStatus(watts > 0 ? PumpStatus.OK : PumpStatus.OFF);
        } else {
            return;
        }

        sink.onDeviceUpdate(builder.build());
    }

    private DeviceId deviceIdFor(int address) {
        int index;
        if (address >= PUMP2_MIN) {
            index = (address - PUMP2_MIN) + 4;
        } else {
            index = indexOf(address);
        }
        return new DeviceId("pump" + (index + 1));
    }
}
