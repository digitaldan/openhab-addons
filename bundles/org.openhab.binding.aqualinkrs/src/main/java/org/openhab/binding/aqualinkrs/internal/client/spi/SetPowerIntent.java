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
 * Intent to turn a device on or off.
 *
 * @param target the device to control
 * @param on {@code true} to turn on, {@code false} to turn off
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SetPowerIntent(DeviceId target, boolean on) implements GatewayIntent {
}
