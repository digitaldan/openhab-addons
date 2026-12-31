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
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.Orp;
import org.openhab.binding.aqualinkrs.internal.client.value.Ph;

/**
 * A water-chemistry monitor reporting pH and ORP readings. Immutable; evolve state with the {@code with*} methods.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class ChemistryMonitor implements Equipment {

    private final DeviceId id;
    private final String name;
    private final String label;
    private final @Nullable Ph ph;
    private final @Nullable Orp orp;

    public ChemistryMonitor(DeviceId id, String name, String label, @Nullable Ph ph, @Nullable Orp orp) {
        this.id = id;
        this.name = name;
        this.label = label;
        this.ph = ph;
        this.orp = orp;
    }

    /**
     * @param id the device id
     * @param name the device name
     * @param label the device label
     * @return an initial chemistry monitor with no readings yet.
     */
    public static ChemistryMonitor initial(DeviceId id, String name, String label) {
        return new ChemistryMonitor(id, name, label, null, null);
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
        return DeviceKind.CHEMISTRY_MONITOR;
    }

    /**
     * @return the most recent pH reading, if any.
     */
    public Optional<Ph> ph() {
        return Optional.ofNullable(ph);
    }

    /**
     * @return the most recent ORP reading, if any.
     */
    public Optional<Orp> orp() {
        return Optional.ofNullable(orp);
    }

    /**
     * @param newPh the new pH reading, or {@code null} to clear it
     * @return a copy with the given pH.
     */
    public ChemistryMonitor withPh(@Nullable Ph newPh) {
        return new ChemistryMonitor(id, name, label, newPh, orp);
    }

    /**
     * @param newOrp the new ORP reading, or {@code null} to clear it
     * @return a copy with the given ORP.
     */
    public ChemistryMonitor withOrp(@Nullable Orp newOrp) {
        return new ChemistryMonitor(id, name, label, ph, newOrp);
    }
}
