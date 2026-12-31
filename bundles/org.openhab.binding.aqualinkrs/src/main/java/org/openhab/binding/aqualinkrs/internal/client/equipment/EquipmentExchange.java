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
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;

/**
 * A two-phase RS485 equipment exchange: a {@code poll} frame addressed <em>to</em> a device, followed by the device's
 * {@code response}, which appears on the bus as a frame addressed back to the master (destination {@code 0x00}).
 * <p>
 * This mirrors the arm-on-poll / respond-on-master-frame pairing in AqualinkD's {@code processJandyPacket}
 * ({@code devices_jandy.c} ~lines 82-213): the dispatcher remembers the frame sent to a device and then matches it with
 * the very next frame returning to the master.
 * <p>
 * Some devices are self-describing and need only a single frame. Pentair pumps broadcast a full status frame
 * ({@code processPentairPacket}, {@code devices_pentair.c}); for those the {@code poll} carries everything and
 * {@code response} is {@code null}.
 *
 * @param poll the frame addressed to the device (or, for self-describing devices, the single status frame)
 * @param response the device's reply addressed to master, or {@code null} when none applies
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record EquipmentExchange(BusFrame poll, @Nullable BusFrame response) {

    /**
     * @return {@code true} when a device response frame is present.
     */
    public boolean hasResponse() {
        return response != null;
    }
}
