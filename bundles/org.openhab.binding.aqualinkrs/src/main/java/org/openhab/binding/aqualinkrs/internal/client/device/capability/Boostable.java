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

import java.time.Duration;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;

/**
 * A device supporting a temporary "boost" mode (e.g. a chlorinator super-chlorinate cycle).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface Boostable extends Device {

    /**
     * @return {@code true} if boost mode is currently active.
     */
    boolean boostActive();

    /**
     * @return the time remaining on the boost cycle, if active.
     */
    Optional<Duration> boostRemaining();
}
