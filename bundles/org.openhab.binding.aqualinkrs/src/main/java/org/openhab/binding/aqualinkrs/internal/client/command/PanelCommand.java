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
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;
import org.openhab.binding.aqualinkrs.internal.client.value.SpeedMode;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * A high-level, value-typed command the domain layer accepts. Each permitted implementation is an immutable record
 * mirroring one {@code GatewayIntent} but expressed in domain terms (validated value types rather than raw integers).
 * <p>
 * The type parameter {@code R} is the result a successfully-applied command resolves to (e.g. the confirmed power state
 * or setpoint). Final confirmation is best-effort: it reflects completion of the underlying gateway dispatch rather
 * than
 * an independent read-back from the panel.
 *
 * @param <R> the type of result this command resolves to when applied
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public sealed interface PanelCommand<R>
        permits PanelCommand.SetPower, PanelCommand.SetSpeed, PanelCommand.SetBrightness, PanelCommand.SetColorMode,
        PanelCommand.SetSetpoint, PanelCommand.AdjustSetpoint, PanelCommand.SetChlorinatorOutput, PanelCommand.SetBoost,
        PanelCommand.SetTimer, PanelCommand.SetClock, PanelCommand.RunMacro {

    /**
     * @return the unique identity of this command instance.
     */
    CommandId id();

    /**
     * @return the device this command targets, or empty for panel-wide commands (e.g. clock sync).
     */
    Optional<DeviceId> target();

    /**
     * Turns a switchable device on or off.
     *
     * @param id the command id
     * @param device the target device id
     * @param on {@code true} to switch on, {@code false} to switch off
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetPower(CommandId id, DeviceId device, boolean on) implements PanelCommand<Boolean> {
        /**
         * @param device the target device id
         * @param on {@code true} to switch on
         */
        public SetPower(DeviceId device, boolean on) {
            this(CommandId.random(), device, on);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Sets a variable-speed pump to a speed expressed in the given {@link SpeedMode}.
     *
     * @param id the command id
     * @param device the target device id
     * @param mode the speed mode the value is expressed in
     * @param value the speed value in the unit of {@code mode}
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetSpeed(CommandId id, DeviceId device, SpeedMode mode, int value) implements PanelCommand<Integer> {
        /**
         * @param device the target device id
         * @param mode the speed mode
         * @param value the speed value
         */
        public SetSpeed(DeviceId device, SpeedMode mode, int value) {
            this(CommandId.random(), device, mode, value);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Sets the brightness of a dimmable device.
     *
     * @param id the command id
     * @param device the target device id
     * @param brightness the requested brightness
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetBrightness(CommandId id, DeviceId device, Percentage brightness) implements PanelCommand<Percentage> {
        /**
         * @param device the target device id
         * @param brightness the requested brightness
         */
        public SetBrightness(DeviceId device, Percentage brightness) {
            this(CommandId.random(), device, brightness);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Selects a color/show mode on a color light.
     *
     * @param id the command id
     * @param device the target device id
     * @param mode the mode to select
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetColorMode(CommandId id, DeviceId device, LightMode mode) implements PanelCommand<LightMode> {
        /**
         * @param device the target device id
         * @param mode the mode to select
         */
        public SetColorMode(DeviceId device, LightMode mode) {
            this(CommandId.random(), device, mode);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Sets an absolute temperature setpoint on a temperature-settable device.
     *
     * @param id the command id
     * @param device the target device id
     * @param value the requested setpoint
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetSetpoint(CommandId id, DeviceId device, Temperature value) implements PanelCommand<Temperature> {
        /**
         * @param device the target device id
         * @param value the requested setpoint
         */
        public SetSetpoint(DeviceId device, Temperature value) {
            this(CommandId.random(), device, value);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Nudges a setpoint up or down by a whole-degree delta.
     *
     * @param id the command id
     * @param device the target device id
     * @param deltaDegrees the signed number of degrees to adjust by
     *
     * @author Dan Cunningham - Initial contribution
     */
    record AdjustSetpoint(CommandId id, DeviceId device, int deltaDegrees) implements PanelCommand<Integer> {
        /**
         * @param device the target device id
         * @param deltaDegrees the signed number of degrees to adjust by
         */
        public AdjustSetpoint(DeviceId device, int deltaDegrees) {
            this(CommandId.random(), device, deltaDegrees);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Sets a chlorinator's output level.
     *
     * @param id the command id
     * @param device the target device id
     * @param output the requested output level
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetChlorinatorOutput(CommandId id, DeviceId device, Percentage output) implements PanelCommand<Percentage> {
        /**
         * @param device the target device id
         * @param output the requested output level
         */
        public SetChlorinatorOutput(DeviceId device, Percentage output) {
            this(CommandId.random(), device, output);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Enables or disables a boost (super-chlorinate) cycle, optionally for a fixed duration.
     *
     * @param id the command id
     * @param device the target device id
     * @param enabled {@code true} to start a boost, {@code false} to cancel one
     * @param duration the requested boost duration, or empty for the panel default
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetBoost(CommandId id, DeviceId device, boolean enabled,
            Optional<Duration> duration) implements PanelCommand<Boolean> {
        /**
         * @param device the target device id
         * @param enabled {@code true} to start a boost
         * @param duration the requested boost duration, or empty for the panel default
         */
        public SetBoost(DeviceId device, boolean enabled, Optional<Duration> duration) {
            this(CommandId.random(), device, enabled, duration);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Sets a countdown timer on a timed circuit.
     *
     * @param id the command id
     * @param device the target device id
     * @param duration the requested run duration
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetTimer(CommandId id, DeviceId device, Duration duration) implements PanelCommand<Duration> {
        /**
         * @param device the target device id
         * @param duration the requested run duration
         */
        public SetTimer(DeviceId device, Duration duration) {
            this(CommandId.random(), device, duration);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }

    /**
     * Synchronizes the panel clock to the given instant. Panel-wide; carries no device target.
     *
     * @param id the command id
     * @param time the instant to set the panel clock to
     *
     * @author Dan Cunningham - Initial contribution
     */
    record SetClock(CommandId id, Instant time) implements PanelCommand<Instant> {
        /**
         * @param time the instant to set the panel clock to
         */
        public SetClock(Instant time) {
            this(CommandId.random(), time);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.empty();
        }
    }

    /**
     * Runs a macro / virtual button.
     *
     * @param id the command id
     * @param device the target macro/virtual-button device id
     *
     * @author Dan Cunningham - Initial contribution
     */
    record RunMacro(CommandId id, DeviceId device) implements PanelCommand<Void> {
        /**
         * @param device the target macro/virtual-button device id
         */
        public RunMacro(DeviceId device) {
            this(CommandId.random(), device);
        }

        @Override
        public Optional<DeviceId> target() {
            return Optional.of(device);
        }
    }
}
