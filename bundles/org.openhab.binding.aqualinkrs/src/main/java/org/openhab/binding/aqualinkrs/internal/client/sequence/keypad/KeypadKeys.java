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
package org.openhab.binding.aqualinkrs.internal.client.sequence.keypad;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * The AllButton keypad key codes and the {@link DeviceId} -&gt; key-code mapping for toggle-style commands.
 * <p>
 * The {@code KEY_*} constants are the AllButton button bytes from AqualinkD's {@code aq_serial.h}. The navigation keys
 * ({@link #MENU}, {@link #RIGHT}, {@link #LEFT}, {@link #ENTER}, {@link #CANCEL}) drive the menu sequences; the
 * equipment keys ({@link #PUMP}, {@link #SPA}, {@link #AUX1}..{@link #AUX7}, {@link #POOL_HEATER}, {@link #SPA_HEATER})
 * are pressed once to toggle a device on or off, mirroring how a physical AllButton keypad press toggles the
 * corresponding circuit (the panel has no separate "on" vs "off" key; a press flips the LED state).
 * <p>
 * {@link #keyFor(DeviceId)} resolves a device id to its toggle key. It accepts the AqualinkD canonical button labels
 * ({@code Filter_Pump}, {@code Spa}, {@code Aux_1}, {@code Pool_Heater}, ...) and common aliases used by the domain
 * layer ({@code PUMP}, {@code AUX1}, {@code POOLHEAT}, ...), matched case-insensitively and ignoring
 * {@code _}/{@code -}/space separators.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypadKeys {

    /** {@code KEY_PUMP} (0x02): the filter pump toggle. */
    public static final int PUMP = 0x02;
    /** {@code KEY_SPA} (0x01): the spa toggle. */
    public static final int SPA = 0x01;
    /** {@code KEY_AUX1} (0x05). */
    public static final int AUX1 = 0x05;
    /** {@code KEY_AUX2} (0x0a). */
    public static final int AUX2 = 0x0a;
    /** {@code KEY_AUX3} (0x0f). */
    public static final int AUX3 = 0x0f;
    /** {@code KEY_AUX4} (0x06). */
    public static final int AUX4 = 0x06;
    /** {@code KEY_AUX5} (0x0b). */
    public static final int AUX5 = 0x0b;
    /** {@code KEY_AUX6} (0x10). */
    public static final int AUX6 = 0x10;
    /** {@code KEY_AUX7} (0x15). */
    public static final int AUX7 = 0x15;
    /** {@code KEY_POOL_HTR} (0x12). */
    public static final int POOL_HEATER = 0x12;
    /** {@code KEY_SPA_HTR} (0x17). */
    public static final int SPA_HEATER = 0x17;
    /** {@code KEY_EXT_AUX} (0x1c). */
    public static final int EXTRA_AUX = 0x1c;

    /** {@code KEY_MENU} (0x09). */
    public static final int MENU = 0x09;
    /** {@code KEY_CANCEL} (0x0e). */
    public static final int CANCEL = 0x0e;
    /** {@code KEY_LEFT} (0x13): decrements a numeric field. */
    public static final int LEFT = 0x13;
    /** {@code KEY_RIGHT} (0x18): scans sub-menus and increments a numeric field. */
    public static final int RIGHT = 0x18;
    /** {@code KEY_HOLD} (0x19). */
    public static final int HOLD = 0x19;
    /** {@code KEY_OVERRIDE} (0x1e). */
    public static final int OVERRIDE = 0x1e;
    /** {@code KEY_ENTER} (0x1d): selects / confirms. */
    public static final int ENTER = 0x1d;

    private static final Map<String, Integer> TOGGLE_KEYS = Map.ofEntries(Map.entry("filterpump", PUMP),
            Map.entry("pump", PUMP), Map.entry("spa", SPA), Map.entry("aux1", AUX1), Map.entry("aux2", AUX2),
            Map.entry("aux3", AUX3), Map.entry("aux4", AUX4), Map.entry("aux5", AUX5), Map.entry("aux6", AUX6),
            Map.entry("aux7", AUX7), Map.entry("poolheater", POOL_HEATER), Map.entry("poolheat", POOL_HEATER),
            Map.entry("poolhtr", POOL_HEATER), Map.entry("spaheater", SPA_HEATER), Map.entry("spaheat", SPA_HEATER),
            Map.entry("spahtr", SPA_HEATER), Map.entry("extraaux", EXTRA_AUX), Map.entry("extaux", EXTRA_AUX));

    private KeypadKeys() {
    }

    /**
     * Resolves a device id to its AllButton toggle key.
     *
     * @param deviceId the device id (matched case-insensitively, ignoring {@code _}, {@code -} and spaces)
     * @return the toggle key code, or empty if the id is not a known toggle-able circuit on the keypad
     */
    public static Optional<Integer> keyFor(DeviceId deviceId) {
        String normalized = deviceId.value().toLowerCase(Locale.ROOT).replaceAll("[_\\-\\s]", "");
        return Optional.ofNullable(TOGGLE_KEYS.get(normalized));
    }
}
