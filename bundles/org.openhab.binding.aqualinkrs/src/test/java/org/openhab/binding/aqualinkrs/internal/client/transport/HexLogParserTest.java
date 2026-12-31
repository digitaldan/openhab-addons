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
package org.openhab.binding.aqualinkrs.internal.client.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link HexLogParser} against AqualinkD-style hex log formats.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class HexLogParserTest {

    @Test
    public void pipeDelimitedWithPrefix() {
        byte[] frame = HexLogParser.parseFrame("0x10|0x02|0x00|0x01|0x13|");
        assertArrayEquals(new byte[] { 0x10, 0x02, 0x00, 0x01, 0x13 }, frame);
    }

    @Test
    public void spaceDelimitedWithPrefix() {
        byte[] frame = HexLogParser.parseFrame("0x10 0x02 0x00 0xFF");
        assertArrayEquals(new byte[] { 0x10, 0x02, 0x00, (byte) 0xFF }, frame);
    }

    @Test
    public void bareHexNoPrefix() {
        byte[] frame = HexLogParser.parseFrame("10|02|00|ff");
        assertArrayEquals(new byte[] { 0x10, 0x02, 0x00, (byte) 0xFF }, frame);
    }

    @Test
    public void stripsTextBeforeHexMarker() {
        byte[] frame = HexLogParser.parseFrame("Read Packet To 0x00 of type Status | HEX: 0x10|0x02|0x00|0x04|0x16|");
        assertArrayEquals(new byte[] { 0x10, 0x02, 0x00, 0x04, 0x16 }, frame);
    }

    @Test
    public void parseLogMultipleFramesSkipsBlankLines() {
        String log = "0x10|0x02|0x00\n\n0x10|0x03|0x01\n";
        List<byte[]> frames = HexLogParser.parseLog(log);
        assertEquals(2, frames.size());
        assertArrayEquals(new byte[] { 0x10, 0x02, 0x00 }, frames.get(0));
        assertArrayEquals(new byte[] { 0x10, 0x03, 0x01 }, frames.get(1));
    }
}
