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

/**
 * Intent to nudge a heater's setpoint by a relative number of degrees.
 *
 * @param target the heater to control
 * @param deltaDegrees the signed number of degrees to adjust by
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record AdjustSetpointIntent(DeviceId target, int deltaDegrees) implements GatewayIntent {
}
