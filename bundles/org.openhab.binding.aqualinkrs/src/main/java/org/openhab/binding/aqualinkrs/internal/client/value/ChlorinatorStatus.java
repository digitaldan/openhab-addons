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
 * Status of a salt-water (chlorine) generator (SWG).
 * <p>
 * The {@link #fromStatusByte(int)} mapping mirrors the SWG status bytes reported on the RS485 bus as documented in the
 * AqualinkD behavioural blueprint.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum ChlorinatorStatus {
    GENERATING(Severity.OK),
    NO_FLOW(Severity.FAULT),
    LOW_SALT(Severity.WARNING),
    HIGH_SALT(Severity.WARNING),
    CLEANING_CELL(Severity.INFO),
    SHUTTING_DOWN(Severity.INFO),
    HIGH_CURRENT(Severity.FAULT),
    LOW_VOLTAGE(Severity.FAULT),
    LOW_WATER_TEMP(Severity.WARNING),
    CHECK_CONTROL_BOARD(Severity.FAULT),
    GENERAL_FAULT(Severity.FAULT),
    UNKNOWN(Severity.UNKNOWN),
    OFF(Severity.OK);

    /**
     * Coarse severity classification of a chlorinator status.
     */
    public enum Severity {
        OK,
        INFO,
        WARNING,
        FAULT,
        UNKNOWN
    }

    private final Severity severity;

    ChlorinatorStatus(Severity severity) {
        this.severity = severity;
    }

    /**
     * @return the coarse {@link Severity} of this status.
     */
    public Severity severity() {
        return severity;
    }

    /**
     * @return {@code true} when this status represents normal/healthy operation (no warning or fault).
     */
    public boolean isHealthy() {
        return severity == Severity.OK || severity == Severity.INFO;
    }

    /**
     * Maps a raw SWG status byte from the RS485 bus to a {@link ChlorinatorStatus}.
     *
     * @param b the status byte (only the low 8 bits are considered)
     * @return the corresponding status, or {@link #UNKNOWN} for unrecognised values
     */
    public static ChlorinatorStatus fromStatusByte(int b) {
        return switch (b & 0xFF) {
            case 0x00 -> GENERATING;
            case 0x01 -> NO_FLOW;
            case 0x02 -> LOW_SALT;
            case 0x04 -> HIGH_SALT;
            case 0x08 -> CLEANING_CELL;
            case 0x09 -> SHUTTING_DOWN;
            case 0x10 -> HIGH_CURRENT;
            case 0x20 -> LOW_VOLTAGE;
            case 0x40 -> LOW_WATER_TEMP;
            case 0x80 -> CHECK_CONTROL_BOARD;
            case 0xFD -> GENERAL_FAULT;
            case 0xFF -> OFF;
            default -> UNKNOWN;
        };
    }
}
