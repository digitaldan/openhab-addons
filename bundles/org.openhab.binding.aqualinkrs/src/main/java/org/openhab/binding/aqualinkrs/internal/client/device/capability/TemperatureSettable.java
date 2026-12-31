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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.value.Setpoint;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;

/**
 * A device with an adjustable temperature setpoint.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface TemperatureSettable extends Device {

    /**
     * @return the current setpoint together with its valid range.
     */
    Setpoint setpoint();

    /**
     * @return the lowest temperature that may be set.
     */
    Temperature minSetpoint();

    /**
     * @return the highest temperature that may be set.
     */
    Temperature maxSetpoint();
}
