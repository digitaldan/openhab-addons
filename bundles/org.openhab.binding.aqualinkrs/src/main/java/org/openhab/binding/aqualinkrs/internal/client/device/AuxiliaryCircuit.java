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
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Timed;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;

/**
 * A generic auxiliary circuit (e.g. landscape lighting, water feature). Immutable; evolve state with the
 * {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class AuxiliaryCircuit implements Circuit, Timed {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final IndicatorState indicator;
    private final @Nullable Duration remaining;

    public AuxiliaryCircuit(DeviceId id, String name, String label, IndicatorState indicator,
            @Nullable Duration remaining) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.indicator = indicator;
        this.remaining = remaining;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @return an initial, off auxiliary circuit with no active timer.
     */
    public static AuxiliaryCircuit initial(DeviceId id, String name, String label) {
        return new AuxiliaryCircuit(id, name, label, IndicatorState.OFF, null);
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
        return DeviceKind.AUXILIARY;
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
    public Optional<Duration> remaining() {
        return Optional.ofNullable(remaining);
    }

    @Override
    public boolean timerActive() {
        return remaining != null;
    }

    /**
     * @param newIndicator the new indicator state
     * @return a copy of this circuit with the given indicator state.
     */
    public AuxiliaryCircuit withIndicator(IndicatorState newIndicator) {
        return new AuxiliaryCircuit(id, name, label, newIndicator, remaining);
    }

    /**
     * @param newRemaining the new timer remaining, or {@code null} to clear it
     * @return a copy of this circuit with the given timer state.
     */
    public AuxiliaryCircuit withRemaining(@Nullable Duration newRemaining) {
        return new AuxiliaryCircuit(id, name, label, indicator, newRemaining);
    }
}
