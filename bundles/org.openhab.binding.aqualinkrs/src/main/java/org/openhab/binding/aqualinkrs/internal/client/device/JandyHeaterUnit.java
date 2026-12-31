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
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterFault;
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterUnitType;

/**
 * A Jandy heating appliance (e.g. JXi/LX/heat-pump) reporting its unit type and any fault. Immutable; evolve state with
 * the {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class JandyHeaterUnit implements Equipment {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final HeaterUnitType unitType;
    private final HeaterFault fault;

    public JandyHeaterUnit(DeviceId id, String name, String label, HeaterUnitType unitType, HeaterFault fault) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.unitType = unitType;
        this.fault = fault;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @param unitType the heater unit type
     * @return an initial heater unit reporting no fault.
     */
    public static JandyHeaterUnit initial(DeviceId id, String name, String label, HeaterUnitType unitType) {
        return new JandyHeaterUnit(id, name, label, unitType, HeaterFault.NONE);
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
        return DeviceKind.HEATER_UNIT;
    }

    /**
     * @return the heater unit type.
     */
    public HeaterUnitType unitType() {
        return unitType;
    }

    /**
     * @return the current fault state.
     */
    public HeaterFault fault() {
        return fault;
    }

    /**
     * @param newFault the new fault state
     * @return a copy with the given fault.
     */
    public JandyHeaterUnit withFault(HeaterFault newFault) {
        return new JandyHeaterUnit(id, name, label, unitType, newFault);
    }
}
