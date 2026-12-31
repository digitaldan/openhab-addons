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

import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Intent to set the panel's clock.
 *
 * @param time the time to set on the panel
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SetClockIntent(Instant time) implements GatewayIntent {
}
