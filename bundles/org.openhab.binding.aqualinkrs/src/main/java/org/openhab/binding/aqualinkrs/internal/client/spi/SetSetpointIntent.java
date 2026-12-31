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
package org.openhab.binding.aqualinkrs.internal.client.spi;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;

/**
 * Intent to set a heater's temperature setpoint to an absolute value.
 *
 * @param target the heater to control
 * @param value the requested setpoint temperature
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SetSetpointIntent(DeviceId target, Temperature value) implements GatewayIntent {
}
