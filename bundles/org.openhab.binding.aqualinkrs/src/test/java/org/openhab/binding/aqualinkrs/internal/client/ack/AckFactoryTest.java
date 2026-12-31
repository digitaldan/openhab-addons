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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link AckFactory} against hand-built ack frames matching {@code _send_ack} in {@code aq_serial.c}, including
 * the DLE-in-command escape case.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class AckFactoryTest {

    private final AckFactory factory = new AckFactory();

    @Test
    void buildsNormalAckEchoingKey() {
        // _send_ack lays out: NUL DLE STX DEV_MASTER(0x00) CMD_ACK(0x01) ack_type cmd checksum DLE ETX.
        // checksum = (0x00+0x10+0x02+0x00+0x01+0x80+0x09) & 0xFF = 0x9C.
        byte[] bytes = factory.ack(AckMode.NORMAL, 0x09);
        assertArrayEquals(new byte[] { 0x00, 0x10, 0x02, 0x00, 0x01, (byte) 0x80, 0x09, (byte) 0x9C, 0x10, 0x03 },
                bytes);
    }

    @Test
    void bareAckHasNoKey() {
        // checksum = (0x10+0x02+0x00+0x01+0x80+0x00) & 0xFF = 0x93.
        byte[] bytes = factory.ack(AckMode.NORMAL, KeypressQueue.NO_KEY);
        assertArrayEquals(new byte[] { 0x00, 0x10, 0x02, 0x00, 0x01, (byte) 0x80, 0x00, (byte) 0x93, 0x10, 0x03 },
                bytes);
    }

    @Test
    void escapesDleInCommand() {
        // command == DLE (0x10): _send_ack inserts a NUL after the escaped 0x10 command, before the checksum.
        // checksum = (0x00+0x10+0x02+0x00+0x01+0x80+0x10) & 0xFF = 0xA3 (not DLE, so not escaped).
        byte[] bytes = factory.ack(AckMode.NORMAL, 0x10);
        assertArrayEquals(new byte[] { 0x00, 0x10, 0x02, 0x00, 0x01, (byte) 0x80, 0x10, 0x00, (byte) 0xA3, 0x10, 0x03 },
                bytes);
    }

    @Test
    void scrollAckTypeByte() {
        // SCREEN_BUSY_SCROLL = 0x81; checksum = (0x10+0x02+0x00+0x01+0x81+0x09) & 0xFF = 0x9D.
        byte[] bytes = factory.ack(AckMode.SCREEN_BUSY_SCROLL, 0x09);
        assertArrayEquals(new byte[] { 0x00, 0x10, 0x02, 0x00, 0x01, (byte) 0x81, 0x09, (byte) 0x9D, 0x10, 0x03 },
                bytes);
    }
}
