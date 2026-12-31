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
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Boostable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.OutputAdjustable;
import org.openhab.binding.aqualinkrs.internal.client.value.ChlorinatorStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;
import org.openhab.binding.aqualinkrs.internal.client.value.Salinity;

/**
 * A salt-water chlorinator reporting salinity, an adjustable output level and a boost (super-chlorinate) cycle.
 * Immutable; evolve state with the {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class Chlorinator implements Equipment, OutputAdjustable, Boostable {

    private static final Percentage MIN_OUTPUT = Percentage.of(0);
    private static final Percentage MAX_OUTPUT = Percentage.of(100);

    private final DeviceId id;
    private final String name;
    private final String label;
    private final Percentage output;
    private final ChlorinatorStatus status;
    private final Salinity salinity;
    private final boolean offline;
    private final @Nullable Duration boostRemaining;

    public Chlorinator(DeviceId id, String name, String label, Percentage output, ChlorinatorStatus status,
            Salinity salinity, boolean offline, @Nullable Duration boostRemaining) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.output = output;
        this.status = status;
        this.salinity = salinity;
        this.offline = offline;
        this.boostRemaining = boostRemaining;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @return an initial, off chlorinator at 0% output and 0 ppm salinity.
     */
    public static Chlorinator initial(DeviceId id, String name, String label) {
        return new Chlorinator(id, name, label, MIN_OUTPUT, ChlorinatorStatus.OFF, new Salinity(0), false, null);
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
        return DeviceKind.CHLORINATOR;
    }

    @Override
    public Percentage output() {
        return output;
    }

    @Override
    public Percentage minOutput() {
        return MIN_OUTPUT;
    }

    @Override
    public Percentage maxOutput() {
        return MAX_OUTPUT;
    }

    @Override
    public boolean boostActive() {
        return boostRemaining != null;
    }

    @Override
    public Optional<Duration> boostRemaining() {
        return Optional.ofNullable(boostRemaining);
    }

    /**
     * @return the chlorinator status.
     */
    public ChlorinatorStatus status() {
        return status;
    }

    /**
     * @return the measured salinity.
     */
    public Salinity salinity() {
        return salinity;
    }

    /**
     * @return {@code true} if the chlorinator is currently offline/unreachable.
     */
    public boolean offline() {
        return offline;
    }

    /**
     * @param newOutput the new output level
     * @return a copy with the given output.
     */
    public Chlorinator withOutput(Percentage newOutput) {
        return new Chlorinator(id, name, label, newOutput, status, salinity, offline, boostRemaining);
    }

    /**
     * @param newStatus the new status
     * @return a copy with the given status.
     */
    public Chlorinator withStatus(ChlorinatorStatus newStatus) {
        return new Chlorinator(id, name, label, output, newStatus, salinity, offline, boostRemaining);
    }

    /**
     * @param newSalinity the new salinity reading
     * @return a copy with the given salinity.
     */
    public Chlorinator withSalinity(Salinity newSalinity) {
        return new Chlorinator(id, name, label, output, status, newSalinity, offline, boostRemaining);
    }

    /**
     * @param newOffline the new offline flag
     * @return a copy with the given offline state.
     */
    public Chlorinator withOffline(boolean newOffline) {
        return new Chlorinator(id, name, label, output, status, salinity, newOffline, boostRemaining);
    }

    /**
     * @param newBoostRemaining the boost time remaining, or {@code null} to clear it
     * @return a copy with the given boost state.
     */
    public Chlorinator withBoostRemaining(@Nullable Duration newBoostRemaining) {
        return new Chlorinator(id, name, label, output, status, salinity, offline, newBoostRemaining);
    }
}
