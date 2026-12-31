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
 * A pH reading, constrained to the inclusive range 0.0..14.0.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record Ph(double value) {
    public Ph {
        if (value < 0.0 || value > 14.0) {
            throw new IllegalArgumentException("pH must be between 0.0 and 14.0, got " + value);
        }
    }
}
