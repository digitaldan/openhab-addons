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

import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Encodes {@link BusFrame}s using the Jandy DLE/STX/ETX framing.
 * <p>
 * Mirrors {@code send_jandy_command} in AqualinkD's {@code aq_serial.c}: a frame is laid out as
 *
 * <pre>
 * NUL DLE STX DEST CMD payload... CHECKSUM DLE ETX
 * </pre>
 *
 * The checksum is the low byte of the sum of every byte from the leading framing byte through the last payload byte
 * (the leading NUL contributes zero, so it is equivalently DLE+STX+DEST+CMD+payload). Any {@code 0x10} (DLE) byte in
 * the payload or checksum is escaped by appending a {@code 0x00} (NUL) in the output.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class JandyFrameCodec implements FrameCodec {

    /**
     * Reusable scratch buffer for {@link #encode(BusFrame)}, grown on demand.
     * <p>
     * <b>Single-thread assumption.</b> Each {@code JandyFrameCodec} instance is owned by a single caller that encodes
     * on
     * one thread - in production the bus reader thread, which is the only thread that builds acks/replies. The scratch
     * is therefore reused without synchronization to avoid two {@code ByteArrayOutputStream} allocations per frame on
     * the
     * chatty bus hot path. {@code encode} still returns a fresh, exact-length array (callers retain the result), so
     * this
     * buffer never escapes.
     */
    private byte[] scratch = new byte[32];

    @Override
    public BusProtocol protocol() {
        return BusProtocol.JANDY;
    }

    @Override
    public byte[] encode(BusFrame frame) {
        if (frame.protocol() != BusProtocol.JANDY) {
            throw new IllegalArgumentException("JandyFrameCodec cannot encode " + frame.protocol() + " frames");
        }
        byte[] payload = frame.payload();

        // The checksum is the low byte of NUL + DLE + STX + DEST + CMD + payload (the leading NUL contributes zero),
        // per
        // generate_checksum over the unescaped framed bytes.
        int sum = FrameBytes.DLE + FrameBytes.STX + (frame.destination() & 0xFF) + (frame.command() & 0xFF);
        for (byte b : payload) {
            sum += b & 0xFF;
        }
        sum &= 0xFF;

        // Worst case every escapable byte (DEST, CMD, payload, checksum) doubles: fixed NUL DLE STX (3) + DLE ETX (2)
        // plus 2 * (2 + payload.length + 1) escapable bytes.
        int maxLen = 5 + 2 * (payload.length + 3);
        ensureScratch(maxLen);
        byte[] out = scratch;
        int pos = 0;
        out[pos++] = (byte) FrameBytes.NUL;
        out[pos++] = (byte) FrameBytes.DLE;
        out[pos++] = (byte) FrameBytes.STX;
        pos = writeEscaped(out, pos, frame.destination());
        pos = writeEscaped(out, pos, frame.command());
        for (byte b : payload) {
            pos = writeEscaped(out, pos, b & 0xFF);
        }
        pos = writeEscaped(out, pos, sum);
        out[pos++] = (byte) FrameBytes.DLE;
        out[pos++] = (byte) FrameBytes.ETX;
        return Arrays.copyOf(out, pos);
    }

    private void ensureScratch(int needed) {
        if (scratch.length < needed) {
            scratch = new byte[needed];
        }
    }

    private static int writeEscaped(byte[] out, int pos, int value) {
        int v = value & 0xFF;
        out[pos++] = (byte) v;
        if (v == FrameBytes.DLE) {
            out[pos++] = (byte) FrameBytes.NUL;
        }
        return pos;
    }

    @Override
    public int checksum(byte[] frameBytes, int length) {
        // aq_serial.c generate_checksum: n = length - 3; sum bytes [0, n); mask to 8 bits.
        int n = length - 3;
        int sum = 0;
        for (int i = 0; i < n; i++) {
            sum += frameBytes[i] & 0xFF;
        }
        return sum & 0xFF;
    }
}
