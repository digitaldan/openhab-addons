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
 * Tests {@link JandyFrameCodec} encoding, checksum vectors and DLE escaping against the AqualinkD {@code aq_serial.c}
 * blueprint.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class JandyFrameCodecTest {

    private final JandyFrameCodec codec = new JandyFrameCodec();

    @Test
    void encodesSwgSetPercent() {
        // NUL DLE STX DEST(0x50) CMD(0x11) 0x4B CHKSUM DLE ETX, checksum = (0x10+0x02+0x50+0x11+0x4B)&0xFF = 0xBE
        byte[] wire = codec.encode(BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B }));
        assertArrayEquals(new byte[] { 0x00, 0x10, 0x02, 0x50, 0x11, 0x4B, (byte) 0xBE, 0x10, 0x03 }, wire);
    }

    @Test
    void checksumVectorMatchesBlueprintRange() {
        // generate_checksum sums [0, len-3): NUL + DLE + STX + DEST + CMD + payload.
        byte[] framed = new byte[] { 0x00, 0x10, 0x02, 0x00, 0x16, 0x0C, 0x00, 0x00, 0x10, 0x03 };
        // sum = 0x10+0x02+0x00+0x16+0x0C+0x00 = 0x34
        assertEquals(0x34, codec.checksum(framed, framed.length));
    }

    @Test
    void checksumIgnoresLeadingNul() {
        byte[] withNul = new byte[] { 0x00, 0x10, 0x02, 0x50, 0x11, 0x4B, 0x00, 0x10, 0x03 };
        assertEquals(0xBE, codec.checksum(withNul, withNul.length));
    }

    @Test
    void escapesDleInPayload() {
        // Payload byte 0x10 must be emitted as 0x10 0x00.
        byte[] wire = codec.encode(BusFrame.jandy(0x00, 0x00, new byte[] { 0x10 }));
        // checksum = (0x10+0x02+0x00+0x00+0x10) & 0xFF = 0x22 (no DLE so not escaped)
        assertArrayEquals(new byte[] { 0x00, 0x10, 0x02, 0x00, 0x00, 0x10, 0x00, 0x22, 0x10, 0x03 }, wire);
    }

    @Test
    void escapesDleInChecksum() {
        // Find a frame whose checksum byte equals 0x10 so the checksum itself is escaped.
        // DEST=0x10 alone: checksum = 0x10(DLE)+0x02(STX)+0x10(DEST)+0x00(CMD) = 0x22, not 0x10.
        // Use payload that drives checksum to 0x10: need (0x12 + dest + cmd + payload) & 0xFF == 0x10.
        // dest=0x00 cmd=0x00 payload byte = (0x10 - 0x12) & 0xFF = 0xFE.
        byte[] wire = codec.encode(BusFrame.jandy(0x00, 0x00, new byte[] { (byte) 0xFE }));
        // body: NUL DLE STX 00 00 FE, checksum = (0x10+0x02+0x00+0x00+0xFE)&0xFF = 0x10 -> escaped as 0x10 0x00
        assertArrayEquals(new byte[] { 0x00, 0x10, 0x02, 0x00, 0x00, (byte) 0xFE, 0x10, 0x00, 0x10, 0x03 }, wire);
    }

    @Test
    void protocolIsJandy() {
        assertEquals(BusProtocol.JANDY, codec.protocol());
    }
}
