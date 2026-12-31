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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.transport.RecordedLink;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;

/**
 * Tests {@link FrameReader} framing, escaping, round-trips, the two tolerated checksum quirks and error outcomes.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class FrameReaderTest {

    private final JandyFrameCodec jandyCodec = new JandyFrameCodec();
    private final PentairFrameCodec pentairCodec = new PentairFrameCodec();

    private static BusFrame decodeOne(byte[] wire) throws IOException {
        FrameReader reader = new FrameReader(new RecordedLink(wire));
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Decoded.class, read, () -> "expected Decoded, got " + read);
        return ((FrameRead.Decoded) read).frame();
    }

    @Test
    void jandyRoundTripWideRange() throws IOException {
        for (int dest = 0; dest <= 0xFF; dest += 17) {
            for (int cmd = 0; cmd <= 0xFF; cmd += 23) {
                for (int plen = 0; plen <= 6; plen++) {
                    byte[] payload = new byte[plen];
                    for (int i = 0; i < plen; i++) {
                        // Include 0x10 to exercise escaping.
                        payload[i] = (byte) ((i == 0) ? 0x10 : (dest + cmd + i) & 0xFF);
                    }
                    BusFrame original = BusFrame.jandy(dest, cmd, payload);
                    BusFrame decoded = decodeOne(jandyCodec.encode(original));
                    assertEquals(original, decoded);
                }
            }
        }
    }

    @Test
    void jandyPayloadFullOfDleRoundTrips() throws IOException {
        byte[] payload = new byte[] { 0x10, 0x10, 0x10, 0x10 };
        BusFrame original = BusFrame.jandy(0x33, 0x25, payload);
        assertEquals(original, decodeOne(jandyCodec.encode(original)));
    }

    @Test
    void singleEscapedDleDecodesToOneByte() throws IOException {
        // Wire has 0x10 0x00 inside the body; decoded payload must contain a single 0x10.
        byte[] wire = jandyCodec.encode(BusFrame.jandy(0x00, 0x00, new byte[] { 0x10 }));
        BusFrame decoded = decodeOne(wire);
        assertEquals(1, decoded.payloadLength());
        assertEquals(0x10, decoded.byteAt(0));
    }

    @Test
    void pentairRoundTrip() throws IOException {
        BusFrame original = BusFrame.pentair(0x00, 0x60, 0x10, 0x01, new byte[] { 0x02, (byte) 0xC4, 0x09 });
        assertEquals(original, decodeOne(pentairCodec.encode(original)));
    }

    @Test
    void pentairZeroDataRoundTrip() throws IOException {
        BusFrame original = BusFrame.pentair(0x00, 0x60, 0x10, 0x07, new byte[0]);
        assertEquals(original, decodeOne(pentairCodec.encode(original)));
    }

    @Test
    void pentairWorkedExampleDecodesWithCorrectFields() throws IOException {
        // The aq_serial.c worked example (LEN=0x0D, checksum 0x029E). Layout: A5 SUBTYPE(07) TO(0F) FROM(10) CMD(08)
        // LEN(0D) data... HI LO. Field indices follow PEN_PKT_DEST=5, PEN_PKT_FROM=6, PEN_PKT_CMD=7.
        byte[] wire = new byte[] { (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xA5, 0x07, 0x0F, 0x10, 0x08, 0x0D, 0x55,
                0x55, 0x5B, 0x2A, 0x2B, 0x00, 0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x02, (byte) 0x9E };
        assertEquals(0x0D + 11, wire.length, "worked example total length must be LEN + 11");
        BusFrame frame = decodeOne(wire);
        assertEquals(BusProtocol.PENTAIR, frame.protocol());
        assertEquals(0x07, frame.subType());
        assertEquals(0x0F, frame.destination());
        assertEquals(0x10, frame.source());
        assertEquals(0x08, frame.command());
        assertEquals(0x0D, frame.payloadLength());
        assertEquals(0x55, frame.byteAt(0));
        assertEquals(0x64, frame.byteAt(9));
    }

    @Test
    void backToBackFramesDecodeSequentially() throws IOException {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        byte[] f1 = jandyCodec.encode(BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B }));
        byte[] f2 = pentairCodec.encode(BusFrame.pentair(0x00, 0x60, 0x10, 0x07, new byte[0]));
        byte[] f3 = jandyCodec.encode(BusFrame.jandy(0x00, 0x16, new byte[] { 0x0C, 0x00 }));
        stream.write(f1, 0, f1.length);
        stream.write(f2, 0, f2.length);
        stream.write(f3, 0, f3.length);
        FrameReader reader = new FrameReader(new RecordedLink(stream.toByteArray()));

        assertEquals(BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B }), ((FrameRead.Decoded) reader.next()).frame());
        assertEquals(BusFrame.pentair(0x00, 0x60, 0x10, 0x07, new byte[0]),
                ((FrameRead.Decoded) reader.next()).frame());
        assertEquals(BusFrame.jandy(0x00, 0x16, new byte[] { 0x0C, 0x00 }),
                ((FrameRead.Decoded) reader.next()).frame());
        assertInstanceOf(FrameRead.Idle.class, reader.next());
    }

    @Test
    void quietBusReturnsIdle() throws IOException {
        FrameReader reader = new FrameReader(new RecordedLink(new byte[0]));
        assertInstanceOf(FrameRead.Idle.class, reader.next());
    }

    @Test
    void jandyOneTouchLongMessageQuirkIsTolerated() throws IOException {
        // Exact pattern from check_jandy_checksum: CMD=0x04, payload[0]=0x03, stored checksum=0x0a (computed != 0x0a).
        byte[] wire = new byte[] { 0x10, 0x02, 0x43, 0x04, 0x03, 0x20, 0x20, 0x20, 0x20, 0x35, 0x3a, 0x30, 0x35, 0x20,
                0x50, 0x4d, 0x20, 0x20, 0x20, 0x20, 0x20, 0x0a, 0x10, 0x03 };
        FrameReader reader = new FrameReader(new RecordedLink(wire));
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Decoded.class, read, () -> "OneTouch quirk should decode, got " + read);
        BusFrame frame = ((FrameRead.Decoded) read).frame();
        assertEquals(0x43, frame.destination());
        assertEquals(0x04, frame.command());
        assertEquals(0x03, frame.byteAt(0));
    }

    @Test
    void corruptChecksumIsMalformed() throws IOException {
        byte[] wire = jandyCodec.encode(BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B }));
        wire[5] = (byte) 0xAA; // corrupt a payload byte without fixing the checksum
        FrameReader reader = new FrameReader(new RecordedLink(wire));
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Malformed.class, read);
        assertEquals(MalformedReason.BAD_CHECKSUM, ((FrameRead.Malformed) read).reason());
    }

    @Test
    void oversizeFrameIsTooLarge() throws IOException {
        // A Jandy frame that never ends, exceeding the small max length.
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        stream.write(0x10);
        stream.write(0x02);
        for (int i = 0; i < 64; i++) {
            stream.write(0x55);
        }
        FrameReader reader = new FrameReader(new RecordedLink(stream.toByteArray()), 16);
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Malformed.class, read);
        assertEquals(MalformedReason.TOO_LARGE, ((FrameRead.Malformed) read).reason());
    }

    @Test
    void truncatedFrameReturnsLinkErrorAtEof() throws IOException {
        // Jandy start with no terminator, then EOF (RecordedLink returns 0 on exhaustion -> mid-frame quiet limit).
        byte[] wire = new byte[] { 0x10, 0x02, 0x50, 0x11, 0x4B };
        FrameReader reader = new FrameReader(new RecordedLink(wire));
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Malformed.class, read);
        assertEquals(MalformedReason.LINK_ERROR, ((FrameRead.Malformed) read).reason());
    }

    @Test
    void leadingNoiseBeforeJandyFrameIsSkipped() throws IOException {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        stream.write(0x00);
        stream.write(0x00);
        byte[] frame = jandyCodec.encode(BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B }));
        stream.write(frame, 0, frame.length);
        BusFrame decoded = decodeOne(stream.toByteArray());
        assertEquals(BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B }), decoded);
    }

    @Test
    void eofMidFrameReturnsLinkError() throws IOException {
        // A link that yields a partial Jandy frame then signals EOF (read returns -1) must report LINK_ERROR.
        byte[] partial = new byte[] { 0x10, 0x02, 0x50, 0x11, 0x4B };
        FrameReader reader = new FrameReader(new EofLink(partial));
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Malformed.class, read, () -> "expected Malformed, got " + read);
        assertEquals(MalformedReason.LINK_ERROR, ((FrameRead.Malformed) read).reason());
    }

    @Test
    void eofOnQuietBusIsLinkError() throws IOException {
        FrameReader reader = new FrameReader(new EofLink(new byte[0]));
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Malformed.class, read);
        assertEquals(MalformedReason.LINK_ERROR, ((FrameRead.Malformed) read).reason());
    }

    @Test
    void unexpectedByteAfterDleThatStartsNewFrameIsNotLost() throws IOException {
        // A corrupt Jandy frame whose post-DLE byte is itself a frame start (DLE) must not swallow the next frame.
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        // Corrupt frame: DLE STX 0x50 0x11 0x4B DLE, where the byte after the second DLE is the start of a fresh,
        // valid Jandy frame (DLE STX 0x50 0x11 0x4B checksum DLE ETX). Written without a leading NUL so the next DLE
        // is the first byte the reader sees after the corruption.
        stream.write(0x10);
        stream.write(0x02);
        stream.write(0x50);
        stream.write(0x11);
        stream.write(0x4B);
        stream.write(0x10); // DLE -> enters JANDY_AFTER_DLE; next byte (0x10) is unexpected but starts a new frame
        // The recovery frame on the wire: DLE STX 0x50 0x11 0x4B 0xBE DLE ETX (checksum 0xBE).
        stream.write(new byte[] { 0x10, 0x02, 0x50, 0x11, 0x4B, (byte) 0xBE, 0x10, 0x03 }, 0, 8);

        FrameReader reader = new FrameReader(new RecordedLink(stream.toByteArray()));
        FrameRead first = reader.next();
        assertInstanceOf(FrameRead.Malformed.class, first, () -> "corrupt frame should be malformed, got " + first);
        assertEquals(MalformedReason.BAD_CHECKSUM, ((FrameRead.Malformed) first).reason());
        // The pushed-back 0x10 plus the following STX must reconstruct the good frame instead of being dropped.
        FrameRead second = reader.next();
        assertInstanceOf(FrameRead.Decoded.class, second, () -> "recovered frame should decode, got " + second);
        assertEquals(BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B }), ((FrameRead.Decoded) second).frame());
    }

    @Test
    void tooSmallFrameIsRejected() throws IOException {
        // DLE STX DEST DLE ETX (no command/checksum) -> below minimum.
        byte[] wire = new byte[] { 0x10, 0x02, 0x50, 0x10, 0x03 };
        FrameReader reader = new FrameReader(new RecordedLink(wire));
        FrameRead read = reader.next();
        assertInstanceOf(FrameRead.Malformed.class, read);
        assertTrue(((FrameRead.Malformed) read).reason() == MalformedReason.TOO_SMALL
                || ((FrameRead.Malformed) read).reason() == MalformedReason.BAD_CHECKSUM);
    }

    /**
     * A test link that serves a fixed prefix of bytes once and then returns {@code -1} (EOF) on every subsequent read,
     * exercising the reader's end-of-stream handling.
     */
    @NonNullByDefault
    private static final class EofLink implements Rs485Link {
        private final byte[] data;
        private int pos = 0;

        EofLink(byte[] data) {
            this.data = data.clone();
        }

        @Override
        public int read(byte[] dst, int off, int len) {
            int available = data.length - pos;
            if (available <= 0) {
                return -1; // EOF
            }
            int n = Math.min(len, available);
            System.arraycopy(data, pos, dst, off, n);
            pos += n;
            return n;
        }

        @Override
        public void write(byte[] src, int off, int len) {
        }

        @Override
        public void setReadTimeout(Duration timeout) {
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {
        }
    }
}
