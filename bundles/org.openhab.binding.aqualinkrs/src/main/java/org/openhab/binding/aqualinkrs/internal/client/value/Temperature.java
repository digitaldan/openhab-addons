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
 * An immutable temperature reading carrying its unit.
 * <p>
 * The {@link #UNKNOWN} sentinel models the AqualinkD "no reading" value (-999); use {@link #isKnown()} to test for it.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record Temperature(double value, TemperatureUnit unit) implements Comparable<Temperature> {

    /**
     * Sentinel value representing an unknown/unavailable temperature (modelling the AqualinkD -999 value).
     */
    public static final Temperature UNKNOWN = new Temperature(-999.0, TemperatureUnit.CELSIUS);

    /**
     * @param value the value in degrees Fahrenheit
     * @return a Fahrenheit {@link Temperature}
     */
    public static Temperature fahrenheit(double value) {
        return new Temperature(value, TemperatureUnit.FAHRENHEIT);
    }

    /**
     * @param value the value in degrees Celsius
     * @return a Celsius {@link Temperature}
     */
    public static Temperature celsius(double value) {
        return new Temperature(value, TemperatureUnit.CELSIUS);
    }

    /**
     * @return {@code true} unless this is the {@link #UNKNOWN} sentinel.
     */
    public boolean isKnown() {
        return !this.equals(UNKNOWN);
    }

    /**
     * @return this temperature converted to Celsius (the {@link #UNKNOWN} sentinel is returned unchanged).
     */
    public Temperature toCelsius() {
        if (!isKnown() || unit == TemperatureUnit.CELSIUS) {
            return this;
        }
        return new Temperature((value - 32.0) * 5.0 / 9.0, TemperatureUnit.CELSIUS);
    }

    /**
     * @return this temperature converted to Fahrenheit (the {@link #UNKNOWN} sentinel is returned unchanged).
     */
    public Temperature toFahrenheit() {
        if (!isKnown() || unit == TemperatureUnit.FAHRENHEIT) {
            return this;
        }
        return new Temperature(value * 9.0 / 5.0 + 32.0, TemperatureUnit.FAHRENHEIT);
    }

    @Override
    public int compareTo(Temperature other) {
        return Double.compare(toCelsius().value, other.toCelsius().value);
    }
}
