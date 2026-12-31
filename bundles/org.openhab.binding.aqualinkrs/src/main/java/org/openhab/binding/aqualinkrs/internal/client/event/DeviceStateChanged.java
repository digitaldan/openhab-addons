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
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * Emitted when a device's state changes, carrying an immutable snapshot of the new state and the set of fields that
 * changed.
 *
 * @param timestamp the instant of the change
 * @param deviceId the affected device
 * @param snapshot the new immutable device state
 * @param changedFields the fields that changed
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record DeviceStateChanged(Instant timestamp, DeviceId deviceId, Device snapshot,
        Set<StateField> changedFields) implements PanelEvent {
}
