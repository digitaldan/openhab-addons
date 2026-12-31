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
package org.openhab.binding.aqualinkrs.internal.client.sensor;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * An immutable snapshot of the panel's thermal readings.
 *
 * @param poolTemp the pool water temperature
 * @param spaTemp the spa water temperature
 * @param airTemp the ambient air temperature
 * @param freezeSetpoint the temperature at which freeze protection starts
 * @param unit the unit in which the readings are expressed
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record Thermal(Temperature poolTemp, Temperature spaTemp, Temperature airTemp, Temperature freezeSetpoint,
        TemperatureUnit unit) {
}
