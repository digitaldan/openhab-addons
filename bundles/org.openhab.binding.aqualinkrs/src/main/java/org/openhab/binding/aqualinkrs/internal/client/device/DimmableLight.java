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
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Dimmable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.DimmerResolution;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;

/**
 * A plain dimmable (single-channel brightness) light. Immutable; evolve state with the {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class DimmableLight implements Equipment, Switchable, Dimmable {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final IndicatorState indicator;
    private final Percentage brightness;
    private final DimmerResolution resolution;

    public DimmableLight(DeviceId id, String name, String label, IndicatorState indicator, Percentage brightness,
            DimmerResolution resolution) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.indicator = indicator;
        this.brightness = brightness;
        this.resolution = resolution;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @param resolution the dimmer resolution
     * @return an initial, off dimmable light at 0% brightness.
     */
    public static DimmableLight initial(DeviceId id, String name, String label, DimmerResolution resolution) {
        return new DimmableLight(id, name, label, IndicatorState.OFF, Percentage.of(0), resolution);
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
        return DeviceKind.DIMMABLE_LIGHT;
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
    public Percentage brightness() {
        return brightness;
    }

    @Override
    public DimmerResolution resolution() {
        return resolution;
    }

    /**
     * @param newIndicator the new indicator state
     * @return a copy with the given indicator state.
     */
    public DimmableLight withIndicator(IndicatorState newIndicator) {
        return new DimmableLight(id, name, label, newIndicator, brightness, resolution);
    }

    /**
     * @param newBrightness the new brightness
     * @return a copy with the given brightness.
     */
    public DimmableLight withBrightness(Percentage newBrightness) {
        return new DimmableLight(id, name, label, indicator, newBrightness, resolution);
    }
}
