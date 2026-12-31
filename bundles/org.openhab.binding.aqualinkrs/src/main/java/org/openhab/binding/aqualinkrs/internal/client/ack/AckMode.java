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
package org.openhab.binding.aqualinkrs.internal.client.ack;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The flow-control disposition carried in the ack "type" byte that an emulated control interface sends back to the
 * panel master.
 * <p>
 * Mirrors the {@code ACK_NORMAL}/{@code ACK_SCREEN_BUSY_SCROLL}/{@code ACK_SCREEN_BUSY_BLOCK} constants in AqualinkD's
 * {@code aq_serial.h}. The repository (correctly) uses the high-bit variants {@code 0x80}/{@code 0x81}/{@code 0x83};
 * the low variants {@code 0x00}/{@code 0x01}/{@code 0x03} are an earlier definition that triggers a message loop and is
 * not used here.
 * <ul>
 * <li>{@link #NORMAL} ({@code 0x80}) - ready, send the next thing.</li>
 * <li>{@link #SCREEN_BUSY_SCROLL} ({@code 0x81}) - busy displaying the last message but may cache the next one; sent in
 * reply to a {@code CMD_MSG_LONG}.</li>
 * <li>{@link #SCREEN_BUSY_BLOCK} ({@code 0x83}) - busy, do not send anything more.</li>
 * </ul>
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum AckMode {

    /** Ready for the next command ({@code ACK_NORMAL}, {@code 0x80}). */
    NORMAL(0x80),

    /** Busy displaying, may cache next ({@code ACK_SCREEN_BUSY_SCROLL}, {@code 0x81}). */
    SCREEN_BUSY_SCROLL(0x81),

    /** Busy, send nothing more ({@code ACK_SCREEN_BUSY_BLOCK}, {@code 0x83}). */
    SCREEN_BUSY_BLOCK(0x83);

    private final int typeByte;

    AckMode(int typeByte) {
        this.typeByte = typeByte;
    }

    /**
     * @return the ack-type byte (in the range {@code 0..255}) this mode maps to on the wire.
     */
    public int typeByte() {
        return typeByte;
    }
}
