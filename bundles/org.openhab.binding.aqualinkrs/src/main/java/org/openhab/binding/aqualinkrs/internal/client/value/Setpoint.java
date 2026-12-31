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
 * A temperature setpoint with its valid (inclusive) min/max range.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record Setpoint(Temperature target, Temperature min, Temperature max) {

    /**
     * @param t the temperature to test
     * @return {@code true} when {@code t} is within the inclusive [min, max] range.
     */
    public boolean isWithinRange(Temperature t) {
        return t.compareTo(min) >= 0 && t.compareTo(max) <= 0;
    }
}
