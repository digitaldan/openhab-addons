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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link ChecksumPolicy} validation and the two tolerated quirks, in isolation from the reader.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class ChecksumPolicyTest {

    private final ChecksumPolicy policy = new ChecksumPolicy();

    @Test
    void jandyAcceptsGoodChecksum() {
        // DLE STX 50 11 4B CHK DLE ETX, checksum = (0x10+0x02+0x50+0x11+0x4B)&0xFF = 0xBE.
        byte[] frame = new byte[] { 0x10, 0x02, 0x50, 0x11, 0x4B, (byte) 0xBE, 0x10, 0x03 };
        assertTrue(policy.jandyValid(frame, frame.length));
    }

    @Test
    void jandyRejectsBadChecksum() {
        byte[] frame = new byte[] { 0x10, 0x02, 0x50, 0x11, 0x4B, (byte) 0xAA, 0x10, 0x03 };
        assertFalse(policy.jandyValid(frame, frame.length));
    }

    @Test
    void jandyAcceptsOneTouchLongMessageQuirk() {
        // check_jandy_checksum quirk: frame[3]=0x04, frame[4]=0x03, stored checksum=0x0a (computed=0x0d).
        byte[] frame = new byte[] { 0x10, 0x02, 0x43, 0x04, 0x03, 0x20, 0x20, 0x20, 0x20, 0x35, 0x3a, 0x30, 0x35, 0x20,
                0x50, 0x4d, 0x20, 0x20, 0x20, 0x20, 0x20, 0x0a, 0x10, 0x03 };
        assertTrue(policy.jandyValid(frame, frame.length));
    }

    @Test
    void jandyDoesNotApplyQuirkWhenPatternDiffers() {
        // Same bad checksum 0x0a but command is not 0x04 -> must be rejected.
        byte[] frame = new byte[] { 0x10, 0x02, 0x43, 0x05, 0x03, 0x20, 0x0a, 0x10, 0x03 };
        assertFalse(policy.jandyValid(frame, frame.length));
    }

    @Test
    void pentairAcceptsGoodChecksum() {
        // Layout: FF 00 FF A5 SUBTYPE TO FROM CMD LEN ... HI LO. sum(A5,00,60,10,07,00) = 0x11C.
        byte[] frame = new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x00, 0x60, 0x10, 0x07, 0x00, 0x01,
                0x1C };
        assertTrue(policy.pentairValid(frame, frame.length));
    }

    @Test
    void pentairAcceptsWorkedExampleChecksum() {
        // The aq_serial.c worked example: LEN=0x0D, checksum 0x029E, sum spans packet[3..n) with n = packet[8] + 9.
        byte[] frame = new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x07, 0x0F, 0x10, 0x08, 0x0D, 0x55,
                0x55, 0x5B, 0x2A, 0x2B, 0x00, 0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x02, (byte) 0x9E };
        assertTrue(policy.pentairValid(frame, frame.length));
    }

    @Test
    void pentairRejectsBadChecksum() {
        byte[] frame = new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x00, 0x60, 0x10, 0x07, 0x00, 0x02,
                0x22 };
        assertFalse(policy.pentairValid(frame, frame.length));
    }

    @Test
    void pentairAcceptsWrongLengthButCorrectChecksumQuirk() {
        // Declared LEN=0 -> n = packet[8] + 9 = 9, so the "correct" checksum sits at index 9,10 (0x01 0x1C). Two extra
        // trailing bytes make the framed length disagree; check_pentair_checksum's secondary path
        // (packet[n],packet[n+1])
        // still accepts it.
        byte[] frame = new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x00, 0x60, 0x10, 0x07, 0x00, 0x01,
                0x1C, (byte) 0xDE, (byte) 0xAD };
        assertTrue(policy.pentairValid(frame, frame.length));
    }
}
