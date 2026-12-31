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

import java.time.Duration;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.TemperatureSettable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Timed;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;
import org.openhab.binding.aqualinkrs.internal.client.value.Setpoint;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;

/**
 * The freeze-protection circuit: a temperature-triggered, optionally timed protective output. Immutable; evolve state
 * with the {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class FreezeProtection implements Circuit, TemperatureSettable, Timed {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final IndicatorState indicator;
    private final Setpoint setpoint;
    private final @Nullable Duration remaining;

    public FreezeProtection(DeviceId id, String name, String label, IndicatorState indicator, Setpoint setpoint,
            @Nullable Duration remaining) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.indicator = indicator;
        this.setpoint = setpoint;
        this.remaining = remaining;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @param setpoint the initial freeze-protection setpoint and range
     * @return an initial, off freeze-protection circuit with no active timer.
     */
    public static FreezeProtection initial(DeviceId id, String name, String label, Setpoint setpoint) {
        return new FreezeProtection(id, name, label, IndicatorState.OFF, setpoint, null);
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
        return DeviceKind.FREEZE_PROTECTION;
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

    @Override
    public Optional<Duration> remaining() {
        return Optional.ofNullable(remaining);
    }

    @Override
    public boolean timerActive() {
        return remaining != null;
    }

    /**
     * @param newIndicator the new indicator state
     * @return a copy with the given indicator state.
     */
    public FreezeProtection withIndicator(IndicatorState newIndicator) {
        return new FreezeProtection(id, name, label, newIndicator, setpoint, remaining);
    }

    /**
     * @param newSetpoint the new setpoint
     * @return a copy with the given setpoint.
     */
    public FreezeProtection withSetpoint(Setpoint newSetpoint) {
        return new FreezeProtection(id, name, label, indicator, newSetpoint, remaining);
    }

    /**
     * @param newRemaining the new timer remaining, or {@code null} to clear it
     * @return a copy with the given timer state.
     */
    public FreezeProtection withRemaining(@Nullable Duration newRemaining) {
        return new FreezeProtection(id, name, label, indicator, setpoint, newRemaining);
    }
}
