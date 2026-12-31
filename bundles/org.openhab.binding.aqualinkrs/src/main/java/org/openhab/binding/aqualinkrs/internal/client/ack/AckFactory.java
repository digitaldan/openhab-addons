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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.JandyFrameCodec;

/**
 * Builds the on-wire bytes of the Jandy ack packet an emulated control interface sends back to the panel master.
 * <p>
 * Mirrors {@code _send_ack} in AqualinkD's {@code aq_serial.c}, which lays out the ack as
 *
 * <pre>
 * NUL DLE STX DEV_MASTER(0x00) CMD_ACK(0x01) ack_type command checksum DLE ETX [NUL]
 * </pre>
 *
 * In {@link BusFrame} terms this is a Jandy frame to {@link #MASTER_DESTINATION} with command {@link #ACK_COMMAND} and
 * a
 * two-byte payload {@code [ack_type, command]}. {@link JandyFrameCodec} supplies the leading {@code NUL}, the
 * {@code DLE STX} preamble, the checksum over {@code NUL..command}, the {@code DLE ETX} trailer, and the DLE escaping.
 * <p>
 * <b>DLE-in-command edge case.</b> {@code _send_ack} special-cases {@code command == DLE (0x10)}: it escapes the
 * {@code 0x10} command byte by inserting a {@code NUL} after it before the checksum. {@link JandyFrameCodec#encode}
 * already escapes every payload {@code 0x10} (and the checksum) with a trailing {@code NUL}, so encoding a payload that
 * contains {@code 0x10} produces the same escaped stream without any special casing here.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class AckFactory {

    /** The master device address ({@code DEV_MASTER}) the ack is addressed to. */
    public static final int MASTER_DESTINATION = 0x00;

    /** The {@code CMD_ACK} command code. */
    public static final int ACK_COMMAND = 0x01;

    private final JandyFrameCodec codec = new JandyFrameCodec();

    /**
     * Reusable two-byte payload {@code [ack_type, command]}.
     * <p>
     * <b>Single-thread assumption.</b> The reader thread is the only caller of {@link #ack(int, int)} (it builds the
     * reply inside its read/dispatch loop). The transient {@link BusFrame} built around this array is encoded and
     * discarded synchronously inside {@link #ack(int, int)} - it never escapes and {@link JandyFrameCodec#encode} only
     * reads the payload - so the array is reused to avoid a per-ack allocation on the chatty bus hot path.
     */
    private final byte[] payloadScratch = new byte[2];

    /**
     * Builds the encoded ack packet bytes.
     *
     * @param ackTypeByte the ack-type byte (e.g. from {@link AckMode#typeByte()})
     * @param command the command/key code to echo back (use {@link KeypressQueue#NO_KEY} for a bare ack)
     * @return the full on-wire byte sequence, ready to write to the bus
     */
    public byte[] ack(int ackTypeByte, int command) {
        payloadScratch[0] = (byte) (ackTypeByte & 0xFF);
        payloadScratch[1] = (byte) (command & 0xFF);
        BusFrame frame = BusFrame.jandy(MASTER_DESTINATION, ACK_COMMAND, payloadScratch);
        return codec.encode(frame);
    }

    /**
     * Convenience overload taking an {@link AckMode}.
     *
     * @param mode the ack disposition
     * @param command the command/key code to echo back
     * @return the full on-wire byte sequence
     */
    public byte[] ack(AckMode mode, int command) {
        return ack(mode.typeByte(), command);
    }
}
