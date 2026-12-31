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
 * A variable-flow pump flow rate in gallons per minute. A running pump reports 15..130; a stopped pump reports
 * {@code 0} (no flow), which is also valid. Intermediate values (1..14) are rejected as implausible.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record Gpm(int value) {
    public Gpm {
        if (value != 0 && (value < 15 || value > 130)) {
            throw new IllegalArgumentException("GPM must be 0 (no flow) or between 15 and 130, got " + value);
        }
    }
}
