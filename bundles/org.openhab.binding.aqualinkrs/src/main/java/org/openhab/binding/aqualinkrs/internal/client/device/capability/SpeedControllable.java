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
package org.openhab.binding.aqualinkrs.internal.client.device.capability;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.value.Gpm;
import org.openhab.binding.aqualinkrs.internal.client.value.Rpm;
import org.openhab.binding.aqualinkrs.internal.client.value.SpeedMode;
import org.openhab.binding.aqualinkrs.internal.client.value.Watts;

/**
 * A device whose running speed can be controlled and reported (e.g. a variable-speed pump).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface SpeedControllable extends Device {

    /**
     * @return the units in which this device's speed is currently expressed.
     */
    SpeedMode speedMode();

    /**
     * @return the current speed in revolutions per minute, if reported.
     */
    Optional<Rpm> rpm();

    /**
     * @return the current flow in gallons per minute, if reported.
     */
    Optional<Gpm> gpm();

    /**
     * @return the current power draw in watts, if reported.
     */
    Optional<Watts> watts();

    /**
     * @return the minimum supported speed.
     */
    Rpm minRpm();

    /**
     * @return the maximum supported speed.
     */
    Rpm maxRpm();
}
