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

/**
 * Base for decoders that handle a contiguous device address range (as defined in AqualinkD's {@code rs_devices.h}). The
 * range bounds also drive the per-device id suffix ({@code address - rangeStart}) so multiple identical devices get
 * stable, distinct ids.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
abstract class AbstractRangeDecoder implements EquipmentDecoder {

    private final int rangeStart;
    private final int rangeEnd;
    private final DeviceReadFlag gate;
    private final DeviceKind kind;

    AbstractRangeDecoder(int rangeStart, int rangeEnd, DeviceReadFlag gate, DeviceKind kind) {
        this.rangeStart = rangeStart;
        this.rangeEnd = rangeEnd;
        this.gate = gate;
        this.kind = kind;
    }

    @Override
    public boolean handles(int address) {
        return address >= rangeStart && address <= rangeEnd;
    }

    @Override
    public DeviceReadFlag gate() {
        return gate;
    }

    @Override
    public DeviceKind kind() {
        return kind;
    }

    /**
     * @param address the device address
     * @return the zero-based device index within this range ({@code 0} for the first address)
     */
    protected int indexOf(int address) {
        return address - rangeStart;
    }
}
