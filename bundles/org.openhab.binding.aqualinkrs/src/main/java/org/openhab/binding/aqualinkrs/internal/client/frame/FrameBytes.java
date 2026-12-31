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
package org.openhab.binding.aqualinkrs.internal.client.frame;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Wire-level framing constants shared by the Jandy and Pentair codecs.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
final class FrameBytes {

    private FrameBytes() {
    }

    // Jandy framing (aq_serial.h: NUL/DLE/STX/ETX)
    static final int NUL = 0x00;
    static final int DLE = 0x10;
    static final int STX = 0x02;
    static final int ETX = 0x03;

    // Pentair framing (aq_serial.h: PP1/PP2/PP3/PP4)
    static final int PP1 = 0xFF;
    static final int PP2 = 0x00;
    static final int PP3 = 0xFF;
    static final int PP4 = 0xA5;

    // Largest accepted on-wire frame (aq_serial.h: AQ_MAXPKTLEN).
    static final int MAX_FRAME_LENGTH = 512;
    // Smallest accepted on-wire frame (aq_serial.h: AQ_MINPKTLEN).
    static final int MIN_FRAME_LENGTH = 5;
}
