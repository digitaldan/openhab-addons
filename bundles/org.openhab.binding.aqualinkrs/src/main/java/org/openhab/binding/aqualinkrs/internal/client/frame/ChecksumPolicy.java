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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Validates Jandy and Pentair checksums on received frames, including the two tolerated bad-checksum quirks documented
 * in AqualinkD's {@code aq_serial.c}.
 * <p>
 * <b>Jandy OneTouch long-message bug</b> ({@code check_jandy_checksum}): some long messages ({@code CMD == 0x04}) to
 * OneTouch devices arrive with a wrong checksum. AqualinkD accepts them when {@code packet[3] == 0x04},
 * {@code packet[4] == 0x03} and the stored checksum byte {@code packet[length-3] == 0x0a}. In the on-wire frame those
 * are the command byte, the first payload byte, and the checksum byte respectively.
 * <p>
 * <b>Pentair length tolerance</b> ({@code check_pentair_checksum}): when the stored 16-bit checksum is arithmetically
 * correct but the length field is wrong, AqualinkD still accepts the frame. Here we treat a frame whose computed sum
 * matches the stored checksum as valid; if it only matches once the (possibly wrong) length is taken at face value, it
 * is accepted with a warning.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class ChecksumPolicy {

    private final Logger logger = LoggerFactory.getLogger(ChecksumPolicy.class);
    private final JandyFrameCodec jandyCodec = new JandyFrameCodec();
    private final PentairFrameCodec pentairCodec = new PentairFrameCodec();

    /**
     * Validates a Jandy frame in its on-wire (unescaped) layout: {@code DLE STX DEST CMD payload... CHECKSUM DLE ETX}.
     *
     * @param frame the unescaped framed bytes
     * @param len the number of valid bytes
     * @return {@code true} if the checksum is valid or matches the tolerated OneTouch quirk
     */
    public boolean jandyValid(byte[] frame, int len) {
        int storedIndex = len - 3;
        int stored = frame[storedIndex] & 0xFF;
        if (jandyCodec.checksum(frame, len) == stored) {
            return true;
        }
        // OneTouch long-message bug: frame[3]=CMD, frame[4]=first payload byte, frame[len-3]=checksum.
        if ((frame[3] & 0xFF) == 0x04 && (frame[4] & 0xFF) == 0x03 && stored == 0x0a) {
            logger.warn("Accepting Jandy frame with bad checksum: known OneTouch long-message protocol bug");
            return true;
        }
        return false;
    }

    /**
     * Validates a Pentair frame in its on-wire layout: {@code FF 00 FF A5 SUBTYPE TO FROM CMD LEN data... HI LO}.
     * <p>
     * Mirrors {@code check_pentair_checksum} exactly: with {@code n = packet[8] + 9}, the 16-bit sum spans
     * {@code packet[3..n)} (the {@code A5} marker through the last data byte). That single sum is compared against the
     * checksum at the framed end ({@code packet[len-2..len-1]}) and against the checksum at the declared position
     * ({@code packet[n..n+1]}); a match at the declared position with a different framed length is the tolerated
     * "checksum correct but length wrong" quirk.
     *
     * @param frame the framed bytes
     * @param len the number of valid bytes
     * @return {@code true} if the checksum is valid (possibly with a wrong length field, accepted with a warning)
     */
    public boolean pentairValid(byte[] frame, int len) {
        int n = (frame[8] & 0xFF) + 9;
        int sum = 0;
        for (int i = PentairFrameCodec.CHECKSUM_START; i < n; i++) {
            sum += frame[i] & 0xFF;
        }
        sum &= 0xFFFF;
        // Check against the calculated (framed) length.
        if (sum == (((frame[len - 2] & 0xFF) << 8) | (frame[len - 1] & 0xFF))) {
            return true;
        }
        // Check against the declared length field's checksum position.
        if (n + 1 < len && sum == (((frame[n] & 0xFF) << 8) | (frame[n + 1] & 0xFF))) {
            logger.warn("Accepting Pentair frame: checksum is correct but length is not");
            return true;
        }
        return false;
    }
}
