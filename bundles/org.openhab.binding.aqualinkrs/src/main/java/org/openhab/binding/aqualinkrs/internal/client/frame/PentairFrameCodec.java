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
 * Encodes {@link BusFrame}s using the Pentair {@code FF 00 FF A5} framing.
 * <p>
 * Mirrors {@code generate_pentair_checksum} in AqualinkD's {@code aq_serial.c}: a frame is laid out as
 *
 * <pre>
 * FF(0) 00(1) FF(2) A5(3) SUBTYPE(4) TO(5) FROM(6) CMD(7) LEN(8) data...(9..LEN+8) CHKSUM_HI(LEN+9) CHKSUM_LO(LEN+10)
 * </pre>
 *
 * There are <b>four</b> header bytes between the {@code A5} marker and the length byte (labelled
 * {@code type to from type} in {@code aq_serial.h}): the sub-type/version, the destination ({@code PEN_PKT_DEST=5}),
 * the
 * source ({@code PEN_PKT_FROM=6}) and the command ({@code PEN_PKT_CMD=7}). The length byte is at index 8 and the total
 * on-wire length is {@code LEN + 11}. The 16-bit checksum is the sum of every byte from {@code A5} (index 3) through
 * the
 * last data byte (index {@code LEN+8}), stored most-significant byte first at indices {@code LEN+9} and {@code LEN+10}.
 * There is no DLE escaping in the Pentair protocol.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class PentairFrameCodec implements FrameCodec {

    /** Index of the first byte covered by the checksum ({@code A5}). */
    static final int CHECKSUM_START = 3;

    @Override
    public BusProtocol protocol() {
        return BusProtocol.PENTAIR;
    }

    @Override
    public byte[] encode(BusFrame frame) {
        if (frame.protocol() != BusProtocol.PENTAIR) {
            throw new IllegalArgumentException("PentairFrameCodec cannot encode " + frame.protocol() + " frames");
        }
        byte[] data = frame.payload();
        if (data.length > 0xFF) {
            throw new IllegalArgumentException("Pentair payload too large: " + data.length);
        }
        // FF 00 FF A5 SUBTYPE TO FROM CMD LEN data... HI LO -> total = LEN + 11
        int length = 9 + data.length + 2;
        byte[] out = new byte[length];
        out[0] = (byte) FrameBytes.PP1;
        out[1] = (byte) FrameBytes.PP2;
        out[2] = (byte) FrameBytes.PP3;
        out[3] = (byte) FrameBytes.PP4;
        out[4] = (byte) frame.subType();
        out[5] = (byte) frame.destination();
        out[6] = (byte) frame.source();
        out[7] = (byte) frame.command();
        out[8] = (byte) data.length;
        System.arraycopy(data, 0, out, 9, data.length);
        int sum = checksum(out, length);
        out[length - 2] = (byte) ((sum >> 8) & 0xFF);
        out[length - 1] = (byte) (sum & 0xFF);
        return out;
    }

    @Override
    public int checksum(byte[] frameBytes, int length) {
        // generate_pentair_checksum: sum bytes from the A5 header byte through the last data byte (i.e. everything
        // except the leading FF 00 FF and the two trailing checksum bytes), kept as a 16-bit value.
        int sum = 0;
        for (int i = CHECKSUM_START; i < length - 2; i++) {
            sum += frameBytes[i] & 0xFF;
        }
        return sum & 0xFFFF;
    }
}
