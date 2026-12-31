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
import org.openhab.binding.aqualinkrs.internal.client.value.Setpoint;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;

/**
 * The chiller (cooling) circuit with an adjustable setpoint. Immutable; evolve state with the {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class ChillerHeater implements Heater {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final IndicatorState indicator;
    private final Setpoint setpoint;

    public ChillerHeater(DeviceId id, String name, String label, IndicatorState indicator, Setpoint setpoint) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.indicator = indicator;
        this.setpoint = setpoint;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @param setpoint the initial setpoint and range
     * @return an initial, off chiller.
     */
    public static ChillerHeater initial(DeviceId id, String name, String label, Setpoint setpoint) {
        return new ChillerHeater(id, name, label, IndicatorState.OFF, setpoint);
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
        return DeviceKind.CHILLER;
    }

    @Override
    public PowerState power() {
        return indicator.toPowerState();
    }

    @Override
    public IndicatorState indicator() {
        return indicator;
    }

    @Override
    public Setpoint setpoint() {
        return setpoint;
    }

    @Override
    public Temperature minSetpoint() {
        return setpoint.min();
    }

    @Override
    public Temperature maxSetpoint() {
        return setpoint.max();
    }

    /**
     * @param newIndicator the new indicator state
     * @return a copy with the given indicator state.
     */
    public ChillerHeater withIndicator(IndicatorState newIndicator) {
        return new ChillerHeater(id, name, label, newIndicator, setpoint);
    }

    /**
     * @param newSetpoint the new setpoint
     * @return a copy with the given setpoint.
     */
    public ChillerHeater withSetpoint(Setpoint newSetpoint) {
        return new ChillerHeater(id, name, label, indicator, newSetpoint);
    }
}
