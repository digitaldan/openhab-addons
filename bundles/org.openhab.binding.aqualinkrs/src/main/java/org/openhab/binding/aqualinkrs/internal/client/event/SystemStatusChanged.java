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
package org.openhab.binding.aqualinkrs.internal.client.event;

import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.sensor.SystemStatus;

/**
 * Emitted when overall panel system status changes.
 *
 * @param timestamp the instant of the change
 * @param status the new system status snapshot
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SystemStatusChanged(Instant timestamp, SystemStatus status) implements PanelEvent {
}
