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
package org.openhab.binding.aqualinkrs.internal.client.value;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A variable-speed pump speed in revolutions per minute. A running pump reports 600..3450; a stopped pump reports
 * {@code 0}, which is also valid (it means "off"). Intermediate values (1..599) are rejected as implausible.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record Rpm(int value) {
    public Rpm {
        if (value != 0 && (value < 600 || value > 3450)) {
            throw new IllegalArgumentException("RPM must be 0 (stopped) or between 600 and 3450, got " + value);
        }
    }
}
