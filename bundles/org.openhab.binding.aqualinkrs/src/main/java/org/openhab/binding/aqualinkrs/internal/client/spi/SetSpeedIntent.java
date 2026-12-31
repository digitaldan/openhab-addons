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
import org.openhab.binding.aqualinkrs.internal.client.value.SpeedMode;

/**
 * Intent to set a variable-speed pump's speed.
 *
 * @param target the pump to control
 * @param mode the unit in which {@code value} is expressed
 * @param value the requested speed/flow/power
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SetSpeedIntent(DeviceId target, SpeedMode mode, int value) implements GatewayIntent {
}
