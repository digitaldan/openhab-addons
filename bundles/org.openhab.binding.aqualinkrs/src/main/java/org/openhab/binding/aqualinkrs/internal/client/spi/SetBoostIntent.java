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

import java.time.Duration;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * Intent to enable or disable a chlorinator boost (super-chlorinate), optionally for a fixed duration.
 *
 * @param target the chlorinator to control
 * @param enabled {@code true} to start boost, {@code false} to stop
 * @param duration optional duration for the boost
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SetBoostIntent(DeviceId target, boolean enabled, Optional<Duration> duration) implements GatewayIntent {
}
