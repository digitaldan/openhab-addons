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
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * An arbitrary externally-reported sensor reading not modelled by a dedicated device type.
 *
 * @param id the stable identity of the sensor
 * @param name the sensor name
 * @param value the current reading as a string
 * @param unit the unit of the reading (may be empty)
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record ExternalSensor(DeviceId id, String name, String value, String unit) {
}
