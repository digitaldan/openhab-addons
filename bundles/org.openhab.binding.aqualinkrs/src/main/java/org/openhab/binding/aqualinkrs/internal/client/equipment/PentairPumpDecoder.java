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
import org.openhab.binding.aqualinkrs.internal.client.frame.BusProtocol;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpStatus;

/**
 * Passively decodes a Pentair IntelliFlo variable-speed pump.
 * <p>
 * Mirrors AqualinkD {@code processPentairPacket} ({@code devices_pentair.c} ~lines 30-125). The Pentair status frame is
 * self-describing: a single broadcast with command {@code PEN_CMD_STATUS} (0x07) from a pump address (0x60-0x6F)
 * contains everything, so no poll/response pairing is needed.
 * <p>
 * The AqualinkD {@code PEN_*} byte indices are absolute into the raw wire buffer
 * ({@code FF 00 FF A5 subType to from cmd
 * LEN data...}), where data byte 0 lives at wire index 9. Translated to {@link BusFrame} payload indices (payload 0 ==
 * wire index 9):
 * <ul>
 * <li>{@code PEN_MODE}=10 &rarr; payload 1</li>
 * <li>{@code PEN_HI_B_WAT}=12 / {@code PEN_LO_B_WAT}=13 &rarr; payload 3 / 4 (watts = hi*256 + lo)</li>
 * <li>{@code PEN_HI_B_RPM}=14 / {@code PEN_LO_B_RPM}=15 &rarr; payload 5 / 6 (rpm = hi*256 + lo)</li>
 * <li>{@code PEN_FLOW}=16 &rarr; payload 7 (gpm)</li>
 * <li>{@code PEN_HI_B_STATUS}=20 / {@code PEN_LO_B_STATUS}=21 &rarr; payload 11 / 12 (status = hi*256 + lo)</li>
 * </ul>
 * Pump status follows the AqualinkD RS485 rule: OK when any of rpm/gpm/watts is non-zero, otherwise OFF.
 * <p>
 * Address range 0x60-0x6F ({@code rs_devices.h} {@code PENTAIR_DEV_PUMP_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class PentairPumpDecoder extends AbstractRangeDecoder {

    /** {@code PEN_CMD_STATUS} from {@code aq_serial.h}: pump status broadcast. */
    private static final int PEN_CMD_STATUS = 0x07;

    // Payload indices (wire index minus 9).
    private static final int P_HI_WAT = 3;
    private static final int P_LO_WAT = 4;
    private static final int P_HI_RPM = 5;
    private static final int P_LO_RPM = 6;
    private static final int P_FLOW = 7;
    private static final int P_HI_STATUS = 11;
    private static final int P_LO_STATUS = 12;

    public PentairPumpDecoder() {
        super(0x60, 0x6F, DeviceReadFlag.PENTAIR_PUMP, DeviceKind.VARIABLE_SPEED_PUMP);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame frame = exchange.poll();
        if (frame.protocol() != BusProtocol.PENTAIR || frame.command() != PEN_CMD_STATUS
                || frame.payloadLength() <= P_LO_STATUS) {
            return;
        }

        int rpm = (frame.byteAt(P_HI_RPM) * 256) + frame.byteAt(P_LO_RPM);
        int watts = (frame.byteAt(P_HI_WAT) * 256) + frame.byteAt(P_LO_WAT);
        int gpm = frame.byteAt(P_FLOW);
        int alarmStatus = (frame.byteAt(P_HI_STATUS) * 256) + frame.byteAt(P_LO_STATUS);

        DeviceId deviceId = new DeviceId("pump" + (indexOf(frame.source()) + 1));
        DecodedDeviceUpdate.Builder builder = DecodedDeviceUpdate.builder(deviceId, DeviceKind.VARIABLE_SPEED_PUMP)
                .rpm(rpm).watts(watts).gpm(gpm).pumpStatus(statusFor(rpm, gpm, watts, alarmStatus));

        sink.onDeviceUpdate(builder.build());
    }

    private static PumpStatus statusFor(int rpm, int gpm, int watts, int alarmStatus) {
        // AqualinkD maps a positive alarm-status word (2..) to faults; the priming code (8) is its own state.
        if (alarmStatus == 8) {
            return PumpStatus.PRIMING;
        }
        if (alarmStatus >= 2) {
            return PumpStatus.ERROR;
        }
        return (rpm > 0 || gpm > 0 || watts > 0) ? PumpStatus.OK : PumpStatus.OFF;
    }
}
