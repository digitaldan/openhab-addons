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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link Temperature} conversion, comparison, and the UNKNOWN sentinel, plus {@link Setpoint} range checks.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class TemperatureTest {

    @Test
    public void fahrenheitToCelsius() {
        Temperature c = Temperature.fahrenheit(212.0).toCelsius();
        assertEquals(TemperatureUnit.CELSIUS, c.unit());
        assertEquals(100.0, c.value(), 0.0001);
    }

    @Test
    public void celsiusToFahrenheit() {
        Temperature f = Temperature.celsius(0.0).toFahrenheit();
        assertEquals(TemperatureUnit.FAHRENHEIT, f.unit());
        assertEquals(32.0, f.value(), 0.0001);
    }

    @Test
    public void unknownSentinel() {
        assertFalse(Temperature.UNKNOWN.isKnown());
        assertTrue(Temperature.celsius(20.0).isKnown());
        // Conversions of UNKNOWN return the sentinel unchanged.
        assertEquals(Temperature.UNKNOWN, Temperature.UNKNOWN.toFahrenheit());
        assertEquals(Temperature.UNKNOWN, Temperature.UNKNOWN.toCelsius());
    }

    @Test
    public void comparisonAcrossUnits() {
        // 100C == 212F
        assertEquals(0, Temperature.celsius(100.0).compareTo(Temperature.fahrenheit(212.0)));
        assertTrue(Temperature.celsius(10.0).compareTo(Temperature.fahrenheit(32.0)) > 0);
    }

    @Test
    public void setpointRange() {
        Setpoint sp = new Setpoint(Temperature.fahrenheit(80.0), Temperature.fahrenheit(60.0),
                Temperature.fahrenheit(104.0));
        assertTrue(sp.isWithinRange(Temperature.fahrenheit(80.0)));
        assertTrue(sp.isWithinRange(Temperature.fahrenheit(60.0)));
        assertTrue(sp.isWithinRange(Temperature.fahrenheit(104.0)));
        assertFalse(sp.isWithinRange(Temperature.fahrenheit(59.0)));
        assertFalse(sp.isWithinRange(Temperature.fahrenheit(105.0)));
    }
}
