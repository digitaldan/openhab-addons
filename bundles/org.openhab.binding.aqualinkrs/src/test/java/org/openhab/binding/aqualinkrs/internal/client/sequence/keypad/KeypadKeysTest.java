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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * Tests that every circuit id emitted by the keypad interface resolves to its toggle key.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class KeypadKeysTest {

    @ParameterizedTest
    @CsvSource({ "Filter Pump, 2", "Filter_Pump, 2", "Spa, 1", "Aux1, 5", "Aux2, 10", "Aux3, 15", "Aux4, 6", "Aux5, 11",
            "Aux6, 16", "Aux7, 21", "pool-heater, 18", "spa-heater, 23" })
    void resolvesKeypadDeviceIds(String id, int key) {
        assertEquals(Optional.of(key), KeypadKeys.keyFor(new DeviceId(id)));
    }
}
