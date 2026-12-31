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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Range validation tests for the value records.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ValueRecordsTest {

    @Test
    public void percentageRange() {
        assertEquals(0, Percentage.of(0).value());
        assertEquals(100, Percentage.of(100).value());
        assertThrows(IllegalArgumentException.class, () -> Percentage.of(-1));
        assertThrows(IllegalArgumentException.class, () -> Percentage.of(101));
    }

    @Test
    public void rpmRange() {
        assertEquals(600, new Rpm(600).value());
        assertThrows(IllegalArgumentException.class, () -> new Rpm(599));
        assertThrows(IllegalArgumentException.class, () -> new Rpm(3451));
    }

    @Test
    public void gpmRange() {
        assertEquals(130, new Gpm(130).value());
        assertThrows(IllegalArgumentException.class, () -> new Gpm(14));
        assertThrows(IllegalArgumentException.class, () -> new Gpm(131));
    }

    @Test
    public void wattsAndSalinityNonNegative() {
        assertEquals(0, new Watts(0).value());
        assertEquals(0, new Salinity(0).ppm());
        assertThrows(IllegalArgumentException.class, () -> new Watts(-1));
        assertThrows(IllegalArgumentException.class, () -> new Salinity(-1));
    }

    @Test
    public void phRange() {
        assertEquals(7.2, new Ph(7.2).value());
        assertThrows(IllegalArgumentException.class, () -> new Ph(-0.1));
        assertThrows(IllegalArgumentException.class, () -> new Ph(14.1));
    }

    @Test
    public void orpNonNegative() {
        assertEquals(650, new Orp(650).millivolts());
        assertThrows(IllegalArgumentException.class, () -> new Orp(-1));
    }

    @Test
    public void deviceIdNonBlank() {
        assertEquals("aux1", new DeviceId("aux1").value());
        assertThrows(IllegalArgumentException.class, () -> new DeviceId(" "));
        assertThrows(IllegalArgumentException.class, () -> new DeviceId(""));
    }

    @Test
    public void indicatorToPowerState() {
        assertEquals(PowerState.ON, IndicatorState.ON.toPowerState());
        assertEquals(PowerState.ON, IndicatorState.FLASHING.toPowerState());
        assertEquals(PowerState.ON, IndicatorState.ENABLED.toPowerState());
        assertEquals(PowerState.OFF, IndicatorState.OFF.toPowerState());
        assertEquals(PowerState.UNKNOWN, IndicatorState.UNKNOWN.toPowerState());
    }
}
