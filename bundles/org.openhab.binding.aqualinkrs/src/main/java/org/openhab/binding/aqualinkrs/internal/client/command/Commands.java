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
package org.openhab.binding.aqualinkrs.internal.client.command;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.device.ColorLight;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.device.VariableSpeedPump;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Boostable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.TemperatureSettable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Timed;
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;
import org.openhab.binding.aqualinkrs.internal.client.value.SpeedMode;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * Ergonomic, type-safe factory for {@link PanelCommand}s. Each method takes the concrete device (or capability view) it
 * acts on, so the returned command is guaranteed to carry that device's id and a value that is well-formed for it.
 * Capability/feature/range validation against the live panel still happens at submission time in the controller; these
 * factories only fail fast for the few invariants they can check locally (e.g. an unknown color-mode name).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class Commands {

    private Commands() {
    }

    /**
     * @param device the switchable device to turn on
     * @return a {@link PanelCommand.SetPower} switching the device on.
     */
    public static PanelCommand.SetPower turnOn(Switchable device) {
        return new PanelCommand.SetPower(device.id(), true);
    }

    /**
     * @param device the switchable device to turn off
     * @return a {@link PanelCommand.SetPower} switching the device off.
     */
    public static PanelCommand.SetPower turnOff(Switchable device) {
        return new PanelCommand.SetPower(device.id(), false);
    }

    /**
     * @param device the temperature-settable device
     * @param target the requested setpoint
     * @return a {@link PanelCommand.SetSetpoint} for the given device.
     */
    public static PanelCommand.SetSetpoint setpoint(TemperatureSettable device, Temperature target) {
        return new PanelCommand.SetSetpoint(device.id(), target);
    }

    /**
     * @param chlorinator the chlorinator to drive
     * @param percent the requested output percentage (0-100)
     * @return a {@link PanelCommand.SetChlorinatorOutput} for the chlorinator.
     */
    public static PanelCommand.SetChlorinatorOutput chlorinate(Chlorinator chlorinator, int percent) {
        return new PanelCommand.SetChlorinatorOutput(chlorinator.id(), Percentage.of(percent));
    }

    /**
     * Builds a color command for the named mode. The name is first resolved against the light's family catalog (so a
     * known mode carries its catalog index, which the keypad/AllButton path needs); if it is not in the catalog the
     * command is still built with a name-only {@link LightMode#named(String)} mode. This leniency matters because the
     * light family cannot be detected passively over the touchscreen, and the colour-light page the panel serves - not
     * any pre-baked catalog - is the authoritative list of selectable modes there (selection is by label). A name the
     * panel does not actually offer simply fails when the mode button is not found on that page.
     *
     * @param light the color light to drive
     * @param modeName the display name of the desired mode (case-insensitive)
     * @return a {@link PanelCommand.SetColorMode} for the light.
     */
    public static PanelCommand.SetColorMode color(ColorLight light, String modeName) {
        return color(light, light.family(), modeName);
    }

    /**
     * As {@link #color(ColorLight, String)} but resolves the mode name against an explicitly supplied family rather
     * than the light's own (guessed) family. The binding uses this with the family the user configured on the light's
     * channel, which - unlike the passively-decoded light - reflects the actual make of the light, so a known mode
     * carries the correct catalog index. Unknown names still fall back to a name-only mode resolved live on the panel.
     *
     * @param light the color light to drive
     * @param family the family whose catalog the name is resolved against
     * @param modeName the display name of the desired mode (case-insensitive)
     * @return a {@link PanelCommand.SetColorMode} for the light.
     */
    public static PanelCommand.SetColorMode color(ColorLight light, LightFamily family, String modeName) {
        LightMode mode = family.modeByName(modeName).orElseGet(() -> LightMode.named(modeName));
        return new PanelCommand.SetColorMode(light.id(), mode);
    }

    /**
     * @param pump the variable-speed pump to drive
     * @param rpm the requested speed in RPM
     * @return a {@link PanelCommand.SetSpeed} expressed in {@link SpeedMode#RPM}.
     */
    public static PanelCommand.SetSpeed rpm(VariableSpeedPump pump, int rpm) {
        return new PanelCommand.SetSpeed(pump.id(), SpeedMode.RPM, rpm);
    }

    /**
     * @param device the boostable device
     * @param enabled {@code true} to start a boost, {@code false} to cancel
     * @return a {@link PanelCommand.SetBoost} with no explicit duration (panel default).
     */
    public static PanelCommand.SetBoost boost(Boostable device, boolean enabled) {
        return new PanelCommand.SetBoost(device.id(), enabled, Optional.empty());
    }

    /**
     * @param device the boostable device
     * @param enabled {@code true} to start a boost, {@code false} to cancel
     * @param duration the requested boost duration
     * @return a {@link PanelCommand.SetBoost} with the given duration.
     */
    public static PanelCommand.SetBoost boost(Boostable device, boolean enabled, Duration duration) {
        return new PanelCommand.SetBoost(device.id(), enabled, Optional.of(duration));
    }

    /**
     * @param device the timed circuit
     * @param duration the requested run duration
     * @return a {@link PanelCommand.SetTimer} for the device.
     */
    public static PanelCommand.SetTimer timer(Timed device, Duration duration) {
        return new PanelCommand.SetTimer(device.id(), duration);
    }

    /**
     * @param time the instant to set the panel clock to
     * @return a panel-wide {@link PanelCommand.SetClock}.
     */
    public static PanelCommand.SetClock syncClock(Instant time) {
        return new PanelCommand.SetClock(time);
    }

    /**
     * @param device the macro / virtual-button device
     * @return a {@link PanelCommand.RunMacro} for the device.
     */
    public static PanelCommand.RunMacro runMacro(Device device) {
        return new PanelCommand.RunMacro(device.id());
    }
}
