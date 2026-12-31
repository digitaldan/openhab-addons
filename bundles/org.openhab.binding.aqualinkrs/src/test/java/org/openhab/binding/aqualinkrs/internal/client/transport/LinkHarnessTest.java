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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for the {@link RecordedLink} and {@link LoopbackLink} test harness links.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class LinkHarnessTest {

    @Test
    public void recordedLinkServesInboundThenQuietBus() throws IOException {
        try (RecordedLink link = new RecordedLink(new byte[] { 0x10, 0x02, 0x00 })) {
            byte[] buf = new byte[8];
            int n = link.read(buf, 0, buf.length);
            assertEquals(3, n);
            assertArrayEquals(new byte[] { 0x10, 0x02, 0x00 }, Arrays.copyOf(buf, 3));
            // Exhausted -> quiet bus (0)
            assertEquals(0, link.read(buf, 0, buf.length));
        }
    }

    @Test
    public void recordedLinkCapturesWrites() throws IOException {
        try (RecordedLink link = new RecordedLink(new byte[0])) {
            link.write(new byte[] { 0x01, 0x02, 0x03, 0x04 }, 1, 2);
            assertArrayEquals(new byte[] { 0x02, 0x03 }, link.written());
        }
    }

    @Test
    public void recordedLinkEofAfterClose() throws IOException {
        RecordedLink link = new RecordedLink(new byte[] { 0x01 });
        assertTrue(link.isOpen());
        link.close();
        assertFalse(link.isOpen());
        assertEquals(-1, link.read(new byte[4], 0, 4));
    }

    @Test
    public void loopbackRoundTrip() throws IOException {
        Rs485Link[] pair = LoopbackLink.pair();
        Rs485Link a = pair[0];
        Rs485Link b = pair[1];
        byte[] payload = new byte[] { 0x10, 0x02, 0x00, (byte) 0xFF, 0x55 };
        a.write(payload, 0, payload.length);
        byte[] buf = new byte[16];
        int n = b.read(buf, 0, buf.length);
        assertEquals(payload.length, n);
        assertArrayEquals(payload, Arrays.copyOf(buf, n));
        // Reverse direction
        b.write(new byte[] { 0x42 }, 0, 1);
        int m = a.read(buf, 0, buf.length);
        assertEquals(1, m);
        assertEquals(0x42, buf[0]);
        a.close();
        b.close();
    }
}
