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
package org.openhab.binding.aqualinkrs.internal.client.device;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * A device on the panel. A device is an observable value holder: it carries a stable identity and an immutable snapshot
 * of its current state. Consumers read state through accessors and react to change events; new state is produced via
 * copy-on-change ("wither") methods on the concrete types.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface Device {

    /**
     * @return the stable identity of this device.
     */
    DeviceId id();

    /**
     * @return the technical (panel) name of this device.
     */
    String name();

    /**
     * @return the human-readable label of this device.
     */
    String label();

    /**
     * @return the kind of this device.
     */
    DeviceKind kind();
}
