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
import org.openhab.binding.aqualinkrs.internal.client.value.ChlorinatorStatus.Severity;

/**
 * Tests for {@link ChlorinatorStatus#fromStatusByte(int)} and severity/health classification.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ChlorinatorStatusTest {

    @Test
    public void statusByteMapping() {
        assertEquals(ChlorinatorStatus.GENERATING, ChlorinatorStatus.fromStatusByte(0x00));
        assertEquals(ChlorinatorStatus.NO_FLOW, ChlorinatorStatus.fromStatusByte(0x01));
        assertEquals(ChlorinatorStatus.LOW_SALT, ChlorinatorStatus.fromStatusByte(0x02));
        assertEquals(ChlorinatorStatus.HIGH_SALT, ChlorinatorStatus.fromStatusByte(0x04));
        assertEquals(ChlorinatorStatus.CLEANING_CELL, ChlorinatorStatus.fromStatusByte(0x08));
        assertEquals(ChlorinatorStatus.SHUTTING_DOWN, ChlorinatorStatus.fromStatusByte(0x09));
        assertEquals(ChlorinatorStatus.HIGH_CURRENT, ChlorinatorStatus.fromStatusByte(0x10));
        assertEquals(ChlorinatorStatus.LOW_VOLTAGE, ChlorinatorStatus.fromStatusByte(0x20));
        assertEquals(ChlorinatorStatus.LOW_WATER_TEMP, ChlorinatorStatus.fromStatusByte(0x40));
        assertEquals(ChlorinatorStatus.CHECK_CONTROL_BOARD, ChlorinatorStatus.fromStatusByte(0x80));
        assertEquals(ChlorinatorStatus.GENERAL_FAULT, ChlorinatorStatus.fromStatusByte(0xFD));
        assertEquals(ChlorinatorStatus.UNKNOWN, ChlorinatorStatus.fromStatusByte(0xFE));
        assertEquals(ChlorinatorStatus.OFF, ChlorinatorStatus.fromStatusByte(0xFF));
    }

    @Test
    public void unknownForUnmappedByte() {
        assertEquals(ChlorinatorStatus.UNKNOWN, ChlorinatorStatus.fromStatusByte(0x55));
    }

    @Test
    public void severityAndHealth() {
        assertEquals(Severity.OK, ChlorinatorStatus.GENERATING.severity());
        assertTrue(ChlorinatorStatus.GENERATING.isHealthy());
        assertTrue(ChlorinatorStatus.OFF.isHealthy());
        assertTrue(ChlorinatorStatus.CLEANING_CELL.isHealthy());
        assertFalse(ChlorinatorStatus.NO_FLOW.isHealthy());
        assertEquals(Severity.FAULT, ChlorinatorStatus.NO_FLOW.severity());
        assertFalse(ChlorinatorStatus.LOW_SALT.isHealthy());
    }
}
