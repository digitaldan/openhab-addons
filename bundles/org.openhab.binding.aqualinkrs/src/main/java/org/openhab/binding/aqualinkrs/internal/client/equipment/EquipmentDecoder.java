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
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * A passive decoder for a single class of RS485 equipment. Decoders observe traffic to and from equipment regardless of
 * which control interface is active and emit domain updates.
 * <p>
 * Each decoder corresponds to one of the {@code processPacketFrom*} / {@code processPacketTo*} pairs in
 * AqualinkD's {@code devices_jandy.c} / {@code devices_pentair.c}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface EquipmentDecoder {

    /**
     * @param address a device ("to") address from the bus
     * @return {@code true} if this decoder handles the device at {@code address}
     */
    boolean handles(int address);

    /**
     * @return the read flag that gates this decoder
     */
    DeviceReadFlag gate();

    /**
     * Decodes an equipment exchange and emits zero or more device updates via the sink.
     *
     * @param exchange the poll/response pair (or self-describing single frame)
     * @param sink the sink to push decoded updates into
     */
    void decode(EquipmentExchange exchange, PanelUpdateSink sink);

    /**
     * @return the device kind this decoder emits updates for
     */
    DeviceKind kind();
}
