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
package org.openhab.binding.aqualinkrs.internal.client.value;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * State of a panel indicator (LED), modelling the panel LED states reported over the bus.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum IndicatorState {
    OFF,
    ON,
    FLASHING,
    ENABLED,
    UNKNOWN;

    /**
     * Collapses this indicator state into a simple {@link PowerState}.
     *
     * @return {@link PowerState#ON} for ON/FLASHING/ENABLED, {@link PowerState#OFF} for OFF, otherwise
     *         {@link PowerState#UNKNOWN}.
     */
    public PowerState toPowerState() {
        return switch (this) {
            case ON, FLASHING, ENABLED -> PowerState.ON;
            case OFF -> PowerState.OFF;
            case UNKNOWN -> PowerState.UNKNOWN;
        };
    }
}
