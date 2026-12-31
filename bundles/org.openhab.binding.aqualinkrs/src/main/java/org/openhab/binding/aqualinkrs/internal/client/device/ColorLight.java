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

import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.ColorSelectable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Dimmable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.DimmerResolution;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * A color/show light that selects one of a catalog of modes, optionally also supporting brightness dimming. Immutable;
 * evolve state with the {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class ColorLight implements Equipment, Switchable, ColorSelectable {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final IndicatorState indicator;
    private final LightFamily family;
    private final @Nullable LightMode currentMode;
    private final @Nullable Percentage brightness;
    private final DimmerResolution resolution;

    public ColorLight(DeviceId id, String name, String label, IndicatorState indicator, LightFamily family,
            @Nullable LightMode currentMode, @Nullable Percentage brightness, DimmerResolution resolution) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.indicator = indicator;
        this.family = family;
        this.currentMode = currentMode;
        this.brightness = brightness;
        this.resolution = resolution;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @param family the light family defining the available modes
     * @return an initial, off, non-dimming color light with no mode selected.
     */
    public static ColorLight initial(DeviceId id, String name, String label, LightFamily family) {
        return new ColorLight(id, name, label, IndicatorState.OFF, family, null, null, DimmerResolution.CONTINUOUS);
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
        return DeviceKind.COLOR_LIGHT;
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
    public LightFamily family() {
        return family;
    }

    @Override
    public Optional<LightMode> currentMode() {
        return Optional.ofNullable(currentMode);
    }

    @Override
    public List<LightMode> availableModes() {
        return family.modes();
    }

    /**
     * Exposes a {@link Dimmable} view of this light when it carries a brightness level. Color lights that do not report
     * brightness return an empty optional.
     *
     * @return a dimmable view of this light, if it supports brightness.
     */
    public Optional<Dimmable> asDimmer() {
        Percentage current = brightness;
        if (current == null) {
            return Optional.empty();
        }
        return Optional.of(new DimmerView(current, resolution));
    }

    /**
     * @param newIndicator the new indicator state
     * @return a copy with the given indicator state.
     */
    public ColorLight withIndicator(IndicatorState newIndicator) {
        return new ColorLight(id, name, label, newIndicator, family, currentMode, brightness, resolution);
    }

    /**
     * @param newMode the new selected mode, or {@code null} to clear it
     * @return a copy with the given mode.
     */
    public ColorLight withCurrentMode(@Nullable LightMode newMode) {
        return new ColorLight(id, name, label, indicator, family, newMode, brightness, resolution);
    }

    /**
     * @param newBrightness the new brightness, or {@code null} to mark this light as non-dimming
     * @return a copy with the given brightness.
     */
    public ColorLight withBrightness(@Nullable Percentage newBrightness) {
        return new ColorLight(id, name, label, indicator, family, currentMode, newBrightness, resolution);
    }

    /**
     * A lightweight {@link Dimmable} projection of the enclosing color light.
     */
    @NonNullByDefault
    private final class DimmerView implements Dimmable {
        private final Percentage brightness;
        private final DimmerResolution resolution;

        private DimmerView(Percentage brightness, DimmerResolution resolution) {
            this.brightness = brightness;
            this.resolution = resolution;
        }

        @Override
        public DeviceId id() {
            return ColorLight.this.id();
        }

        @Override
        public String name() {
            return ColorLight.this.name();
        }

        @Override
        public String label() {
            return ColorLight.this.label();
        }

        @Override
        public DeviceKind kind() {
            return ColorLight.this.kind();
        }

        @Override
        public Percentage brightness() {
            return brightness;
        }

        @Override
        public DimmerResolution resolution() {
            return resolution;
        }
    }
}
