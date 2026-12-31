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

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.SpeedControllable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.Gpm;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpProtocol;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpType;
import org.openhab.binding.aqualinkrs.internal.client.value.Rpm;
import org.openhab.binding.aqualinkrs.internal.client.value.SpeedMode;
import org.openhab.binding.aqualinkrs.internal.client.value.Watts;

/**
 * A variable-speed pump reporting speed, flow, power draw and a protocol-level status. Immutable; evolve state with the
 * {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class VariableSpeedPump implements Equipment, Switchable, SpeedControllable {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final PumpType type;
    private final PumpProtocol protocol;
    private final Rpm minRpm;
    private final Rpm maxRpm;
    private final IndicatorState indicator;
    private final PumpStatus status;
    private final SpeedMode speedMode;
    private final @Nullable Rpm rpm;
    private final @Nullable Gpm gpm;
    private final @Nullable Watts watts;
    private final @Nullable DeviceId linkedCircuit;

    public VariableSpeedPump(DeviceId id, String name, String label, PumpType type, PumpProtocol protocol, Rpm minRpm,
            Rpm maxRpm, IndicatorState indicator, PumpStatus status, SpeedMode speedMode, @Nullable Rpm rpm,
            @Nullable Gpm gpm, @Nullable Watts watts, @Nullable DeviceId linkedCircuit) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.type = type;
        this.protocol = protocol;
        this.minRpm = minRpm;
        this.maxRpm = maxRpm;
        this.indicator = indicator;
        this.status = status;
        this.speedMode = speedMode;
        this.rpm = rpm;
        this.gpm = gpm;
        this.watts = watts;
        this.linkedCircuit = linkedCircuit;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @param type the pump type
     * @param protocol the pump protocol
     * @param minRpm the minimum supported speed
     * @param maxRpm the maximum supported speed
     * @return an initial, off pump reporting in RPM with no readings yet.
     */
    public static VariableSpeedPump initial(DeviceId id, String name, String label, PumpType type,
            PumpProtocol protocol, Rpm minRpm, Rpm maxRpm) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, IndicatorState.OFF,
                PumpStatus.OFF, SpeedMode.RPM, null, null, null, null);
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
        return DeviceKind.VARIABLE_SPEED_PUMP;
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
    public SpeedMode speedMode() {
        return speedMode;
    }

    @Override
    public Optional<Rpm> rpm() {
        return Optional.ofNullable(rpm);
    }

    @Override
    public Optional<Gpm> gpm() {
        return Optional.ofNullable(gpm);
    }

    @Override
    public Optional<Watts> watts() {
        return Optional.ofNullable(watts);
    }

    @Override
    public Rpm minRpm() {
        return minRpm;
    }

    @Override
    public Rpm maxRpm() {
        return maxRpm;
    }

    /**
     * @return the pump type.
     */
    public PumpType type() {
        return type;
    }

    /**
     * @return the pump protocol.
     */
    public PumpProtocol protocol() {
        return protocol;
    }

    /**
     * @return the protocol-level pump status.
     */
    public PumpStatus status() {
        return status;
    }

    /**
     * @return the id of the circuit this pump is linked to, if any.
     */
    public Optional<DeviceId> linkedCircuit() {
        return Optional.ofNullable(linkedCircuit);
    }

    /**
     * @param newIndicator the new indicator state
     * @return a copy with the given indicator state.
     */
    public VariableSpeedPump withIndicator(IndicatorState newIndicator) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, newIndicator, status, speedMode,
                rpm, gpm, watts, linkedCircuit);
    }

    /**
     * @param newStatus the new pump status
     * @return a copy with the given status.
     */
    public VariableSpeedPump withStatus(PumpStatus newStatus) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, indicator, newStatus, speedMode,
                rpm, gpm, watts, linkedCircuit);
    }

    /**
     * @param newSpeedMode the new speed reporting mode
     * @return a copy with the given speed mode.
     */
    public VariableSpeedPump withSpeedMode(SpeedMode newSpeedMode) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, indicator, status, newSpeedMode,
                rpm, gpm, watts, linkedCircuit);
    }

    /**
     * @param newRpm the new speed reading, or {@code null} to clear it
     * @return a copy with the given speed.
     */
    public VariableSpeedPump withRpm(@Nullable Rpm newRpm) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, indicator, status, speedMode,
                newRpm, gpm, watts, linkedCircuit);
    }

    /**
     * @param newGpm the new flow reading, or {@code null} to clear it
     * @return a copy with the given flow.
     */
    public VariableSpeedPump withGpm(@Nullable Gpm newGpm) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, indicator, status, speedMode, rpm,
                newGpm, watts, linkedCircuit);
    }

    /**
     * @param newWatts the new power-draw reading, or {@code null} to clear it
     * @return a copy with the given power draw.
     */
    public VariableSpeedPump withWatts(@Nullable Watts newWatts) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, indicator, status, speedMode, rpm,
                gpm, newWatts, linkedCircuit);
    }

    /**
     * @param newLinkedCircuit the linked circuit id, or {@code null} to clear it
     * @return a copy with the given linked circuit.
     */
    public VariableSpeedPump withLinkedCircuit(@Nullable DeviceId newLinkedCircuit) {
        return new VariableSpeedPump(id, name, label, type, protocol, minRpm, maxRpm, indicator, status, speedMode, rpm,
                gpm, watts, newLinkedCircuit);
    }
}
