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
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;

/**
 * A device with an adjustable percentage output level (e.g. a chlorinator's salt-cell output).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface OutputAdjustable extends Device {

    /**
     * @return the current output level.
     */
    Percentage output();

    /**
     * @return the lowest output that may be set.
     */
    Percentage minOutput();

    /**
     * @return the highest output that may be set.
     */
    Percentage maxOutput();
}
