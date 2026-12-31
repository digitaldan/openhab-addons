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
package org.openhab.binding.aqualinkrs.internal.client.spi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;

/**
 * Tests that the sparse-update builders set only the fields provided.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class DecodedUpdateBuilderTest {

    @Test
    public void deviceUpdateOnlySetsProvidedFields() {
        DecodedDeviceUpdate u = DecodedDeviceUpdate.builder(new DeviceId("pump1"), DeviceKind.VARIABLE_SPEED_PUMP)
                .rpm(2400).indicator(IndicatorState.ON).build();
        assertEquals(new DeviceId("pump1"), u.deviceId());
        assertEquals(DeviceKind.VARIABLE_SPEED_PUMP, u.kind());
        assertTrue(u.rpm().isPresent());
        assertEquals(2400, u.rpm().get());
        assertTrue(u.indicator().isPresent());
        assertEquals(IndicatorState.ON, u.indicator().get());
        assertFalse(u.gpm().isPresent());
        assertFalse(u.setpoint().isPresent());
        assertFalse(u.label().isPresent());
    }

    @Test
    public void systemUpdateOnlySetsProvidedFields() {
        DecodedSystemUpdate s = DecodedSystemUpdate.builder().poolTemp(Temperature.fahrenheit(82.0)).serviceMode(true)
                .build();
        assertTrue(s.poolTemp().isPresent());
        assertEquals(Temperature.fahrenheit(82.0), s.poolTemp().get());
        assertTrue(s.serviceMode().isPresent());
        assertTrue(s.serviceMode().get());
        assertFalse(s.spaTemp().isPresent());
        assertFalse(s.airTemp().isPresent());
    }
}
