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
 * A percentage value, constrained to the inclusive range 0..100.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record Percentage(int value) {
    public Percentage {
        if (value < 0 || value > 100) {
            throw new IllegalArgumentException("Percentage must be between 0 and 100, got " + value);
        }
    }

    /**
     * @param value the percentage, 0..100
     * @return a {@link Percentage} for the given value
     */
    public static Percentage of(int value) {
        return new Percentage(value);
    }
}
