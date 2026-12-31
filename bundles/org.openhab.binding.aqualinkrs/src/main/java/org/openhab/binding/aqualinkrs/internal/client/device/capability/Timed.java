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
 * A device that can run on a countdown timer.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface Timed extends Device {

    /**
     * @return the time remaining on the timer, if a timer is active.
     */
    Optional<Duration> remaining();

    /**
     * @return {@code true} if a timer is currently active.
     */
    boolean timerActive();
}
