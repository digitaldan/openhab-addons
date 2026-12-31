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
import org.openhab.binding.aqualinkrs.internal.client.value.ChlorinatorStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;

/**
 * Passively decodes a salt-water (chlorine) generator (SWG / AquaPure).
 * <p>
 * Mirrors AqualinkD {@code processPacketToSWG} and {@code processPacketFromSWG} ({@code devices_jandy.c} ~lines
 * 230-295). Two pieces of information arrive:
 * <ul>
 * <li>The poll to the SWG with command {@code CMD_PERCENT} (0x11) carries the set output percent in {@code packet[4]}
 * (payload index 0). Values are 0..100, with {@code >100} meaning boost (super-chlorinate) is active, exactly as
 * {@code processPacketToSWG} sets {@code aqdata->boost}.</li>
 * <li>The SWG reply (addressed to master) with command {@code CMD_PPM} (0x16) carries salinity in {@code packet[4]}
 * (payload 0, multiplied by 100) and the device status byte in {@code packet[5]} (payload 1), mapped via
 * {@link ChlorinatorStatus#fromStatusByte(int)}.</li>
 * </ul>
 * Address range 0x50-0x53 ({@code rs_devices.h} {@code JANDY_DEV_SWG_*}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ChlorinatorDecoder extends AbstractRangeDecoder {

    /** {@code CMD_PERCENT} from {@code aq_serial.h}: control panel sets SWG output percent. */
    private static final int CMD_PERCENT = 0x11;
    /** {@code CMD_PPM} from {@code aq_serial.h}: SWG reports salinity ppm and status. */
    private static final int CMD_PPM = 0x16;

    public ChlorinatorDecoder() {
        super(0x50, 0x53, DeviceReadFlag.CHLORINATOR, DeviceKind.CHLORINATOR);
    }

    @Override
    public void decode(EquipmentExchange exchange, PanelUpdateSink sink) {
        BusFrame poll = exchange.poll();
        DeviceId deviceId = new DeviceId("swg");
        DecodedDeviceUpdate.Builder builder = DecodedDeviceUpdate.builder(deviceId, DeviceKind.CHLORINATOR);
        boolean any = false;

        // Set-percent message to the SWG (panel -> SWG). 0xFF is the service/timeout sentinel; ignore it.
        if (poll.command() == CMD_PERCENT && poll.payloadLength() >= 1 && poll.byteAt(0) != 0xFF) {
            int percent = poll.byteAt(0);
            if (percent > 100) {
                builder.outputPercent(100).boostActive(true);
            } else {
                builder.outputPercent(percent).boostActive(false);
            }
            any = true;
        }

        // PPM + status reply from the SWG (SWG -> master).
        BusFrame response = exchange.response();
        if (response != null && response.command() == CMD_PPM && response.payloadLength() >= 2) {
            builder.salinityPpm(response.byteAt(0) * 100);
            ChlorinatorStatus status = ChlorinatorStatus.fromStatusByte(response.byteAt(1));
            builder.indicator(indicatorFor(status)).chlorinatorStatus(status);
            any = true;
        }

        if (any) {
            sink.onDeviceUpdate(builder.build());
        }
    }

    private static IndicatorState indicatorFor(ChlorinatorStatus status) {
        return switch (status) {
            case OFF, SHUTTING_DOWN -> IndicatorState.OFF;
            case GENERATING -> IndicatorState.ON;
            case UNKNOWN -> IndicatorState.UNKNOWN;
            default -> IndicatorState.ENABLED;
        };
    }

    /**
     * Builds the offline update emitted when the SWG fails to answer a poll, mirroring
     * {@code processMissingAckPacketFromSWG} which drives the device to {@code SWG_STATUS_OFF}.
     *
     * @return an OFF indicator update for the SWG
     */
    DecodedDeviceUpdate offlineUpdate() {
        return DecodedDeviceUpdate.builder(new DeviceId("swg"), DeviceKind.CHLORINATOR).indicator(IndicatorState.OFF)
                .chlorinatorStatus(ChlorinatorStatus.OFF).build();
    }
}
