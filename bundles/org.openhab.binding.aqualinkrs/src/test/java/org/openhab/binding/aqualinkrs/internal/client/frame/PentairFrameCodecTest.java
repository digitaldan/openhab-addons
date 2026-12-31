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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link PentairFrameCodec} encoding and 16-bit checksum against the AqualinkD {@code aq_serial.c} blueprint.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class PentairFrameCodecTest {

    private final PentairFrameCodec codec = new PentairFrameCodec();

    @Test
    void checksumMatchesBlueprintExample() {
        // From the aq_serial.c send_pentair_command comment: produces checksum 0x02 0x9E.
        byte[] frame = new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x07, 0x0F, 0x10, 0x08, 0x0D, 0x55,
                0x55, 0x5B, 0x2A, 0x2B, 0x00, 0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x02, (byte) 0x9E };
        assertEquals(0x029E, codec.checksum(frame, frame.length));
    }

    @Test
    void encodesStatusRequest() {
        // subType 0x00, to 0x60, from 0x10, cmd 0x07, no data. Layout: FF 00 FF A5 SUBTYPE TO FROM CMD LEN ... HI LO.
        byte[] wire = codec.encode(BusFrame.pentair(0x00, 0x60, 0x10, 0x07, new byte[0]));
        // sum(A5,00,60,10,07,00) = 0x11C -> hi 0x01 lo 0x1C
        assertArrayEquals(
                new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x00, 0x60, 0x10, 0x07, 0x00, 0x01, 0x1C },
                wire);
    }

    @Test
    void encodesSpeedCommandWithData() {
        byte[] wire = codec.encode(BusFrame.pentair(0x00, 0x60, 0x10, 0x01, new byte[] { 0x02, (byte) 0xC4, 0x09 }));
        assertArrayEquals(new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x00, 0x60, 0x10, 0x01, 0x03, 0x02,
                (byte) 0xC4, 0x09, 0x01, (byte) 0xE8 }, wire);
    }

    @Test
    void encodedTotalLengthIsLenPlusEleven() {
        // The on-wire frame is 9 header bytes + LEN data bytes + 2 checksum bytes = LEN + 11.
        for (int len = 0; len <= 16; len++) {
            byte[] wire = codec.encode(BusFrame.pentair(0x00, 0x60, 0x10, 0x07, new byte[len]));
            assertEquals(len + 11, wire.length, () -> "frame total length must be LEN + 11");
            assertEquals(len, wire[8] & 0xFF, "LEN field lives at index 8");
        }
    }

    @Test
    void protocolIsPentair() {
        assertEquals(BusProtocol.PENTAIR, codec.protocol());
    }
}
