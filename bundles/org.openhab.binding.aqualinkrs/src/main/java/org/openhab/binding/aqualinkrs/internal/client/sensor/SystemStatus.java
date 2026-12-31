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

import java.time.Instant;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * An immutable snapshot of overall panel system status.
 *
 * @param serviceMode {@code true} if the panel is in service mode
 * @param batteryLow {@code true} if the panel reports a low battery
 * @param lastMessage the most recent panel display message
 * @param panelTime the panel's reported clock time, if known
 * @param panelModel the panel model string
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SystemStatus(boolean serviceMode, boolean batteryLow, String lastMessage, Optional<Instant> panelTime,
        String panelModel) {
}
