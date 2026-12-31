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
package org.openhab.binding.aqualinkrs.internal.client.device;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;

/**
 * The solar heating circuit (no setpoint; gated by the controlling pool/spa heater). Immutable; evolve state with the
 * {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class SolarHeater implements Circuit {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final IndicatorState indicator;

    public SolarHeater(DeviceId id, String name, String label, IndicatorState indicator) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.indicator = indicator;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @return an initial, off solar heater.
     */
    public static SolarHeater initial(DeviceId id, String name, String label) {
        return new SolarHeater(id, name, label, IndicatorState.OFF);
    }

    @Override
    public DeviceId id() {
        return id;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public DeviceKind kind() {
        return DeviceKind.SOLAR_HEATER;
    }

    @Override
    public PowerState power() {
        return indicator.toPowerState();
    }

    @Override
    public IndicatorState indicator() {
        return indicator;
    }

    /**
     * @param newIndicator the new indicator state
     * @return a copy of this heater with the given indicator state.
     */
    public SolarHeater withIndicator(IndicatorState newIndicator) {
        return new SolarHeater(id, name, label, newIndicator);
    }
}
