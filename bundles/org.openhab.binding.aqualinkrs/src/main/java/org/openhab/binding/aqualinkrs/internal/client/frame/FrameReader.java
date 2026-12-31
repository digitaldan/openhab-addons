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

import java.io.IOException;
import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;

/**
 * Reads framed messages off an {@link Rs485Link}, auto-detecting the Jandy and Pentair protocols.
 * <p>
 * Each {@link #next()} call returns exactly one outcome (see {@link FrameRead}): the next complete decoded frame, an
 * {@link FrameRead.Idle} signal on a quiet bus, or a {@link FrameRead.Malformed} report. The reader is an explicit
 * state machine modelled on AqualinkD's {@code get_packet} in {@code aq_serial.c}:
 * <ul>
 * <li>A leading {@code DLE (0x10)} begins a Jandy frame; the next byte must be {@code STX}. After that, payload bytes
 * accumulate until a {@code DLE} is seen: {@code DLE NUL} is an escaped {@code 0x10} (one {@code 0x10} is kept and the
 * {@code NUL} dropped), and {@code DLE ETX} ends the frame.</li>
 * <li>The run {@code FF 00 FF A5} begins a Pentair frame; the reader then reads the four header bytes
 * {@code subType to from cmd}, the {@code len} byte, exactly {@code len} data bytes, and the two checksum bytes.</li>
 * </ul>
 * Link semantics: {@code read} returning {@code 0} between frames yields {@link FrameRead.Idle}; returning {@code 0}
 * mid-frame is retried up to a bounded number of times before giving up with {@link MalformedReason#LINK_ERROR};
 * returning {@code -1} (EOF) yields {@link FrameRead.Malformed} with {@link MalformedReason#LINK_ERROR}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class FrameReader {

    /** How many consecutive quiet reads to tolerate mid-frame before declaring a link error. */
    private static final int MID_FRAME_QUIET_LIMIT = 10;

    private enum State {
        /** Outside any frame; hunting for a start marker. */
        IDLE,
        /** Saw DLE outside a frame; expecting STX to start a Jandy frame. */
        JANDY_EXPECT_STX,
        /** Inside a Jandy frame, accumulating bytes. */
        JANDY_BODY,
        /** Inside a Jandy frame, last byte was DLE; next decides escape (NUL) or end (ETX). */
        JANDY_AFTER_DLE,
        /** Inside a Pentair frame, accumulating header + data + checksum. */
        PENTAIR_BODY
    }

    private final Rs485Link link;
    private final int maxFrameLength;
    private final ChecksumPolicy checksumPolicy = new ChecksumPolicy();

    private final byte[] readBuffer = new byte[256];
    private int readBufferPos = 0;
    private int readBufferLen = 0;
    /** A single byte pushed back to be re-read by the next {@link #nextByte()}, or {@code -1} if none. */
    private int pushback = -1;

    /**
     * Reusable frame accumulator, shared across {@link #next()} calls to avoid a per-call allocation on the reader hot
     * path. Only ever touched by the single reader thread that calls {@link #next()}. Sized with a little headroom over
     * {@code maxFrameLength} so the size guards (which fire one byte past the limit) and the two trailing framing bytes
     * written at frame end always fit.
     */
    private final byte[] bodyBuf;
    /** Number of valid bytes currently in {@link #bodyBuf}. */
    private int bodyLen;

    /**
     * @param link the link to read from
     */
    public FrameReader(Rs485Link link) {
        this(link, FrameBytes.MAX_FRAME_LENGTH);
    }

    /**
     * @param link the link to read from
     * @param maxFrameLength the maximum accepted on-wire frame length
     */
    public FrameReader(Rs485Link link, int maxFrameLength) {
        this.link = link;
        this.maxFrameLength = maxFrameLength;
        // Headroom: a guard fires after writing the byte that pushes size past maxFrameLength (+1), and frame-end
        // writes
        // the two trailing framing bytes (DLE ETX) before the length is re-checked (+2).
        this.bodyBuf = new byte[maxFrameLength + 3];
    }

    /**
     * Reads the next outcome from the link.
     *
     * @return the next decoded frame, an idle signal, or a malformed report
     * @throws IOException if the link throws while reading
     */
    public FrameRead next() throws IOException {
        State state = State.IDLE;
        // Pentair header detection counter and Jandy/Pentair body accumulator (the reusable instance buffer).
        int pentairPre = 0;
        bodyLen = 0;
        int pentairDataLen = -1;
        int midFrameQuiet = 0;

        while (true) {
            int b = nextByte();
            if (b == -2) {
                // Quiet bus.
                if (state == State.IDLE) {
                    return new FrameRead.Idle();
                }
                if (++midFrameQuiet > MID_FRAME_QUIET_LIMIT) {
                    return new FrameRead.Malformed(MalformedReason.LINK_ERROR, bodyBytes());
                }
                continue;
            }
            if (b == -1) {
                return new FrameRead.Malformed(MalformedReason.LINK_ERROR, bodyBytes());
            }
            midFrameQuiet = 0;

            switch (state) {
                case IDLE -> {
                    if (b == FrameBytes.DLE) {
                        state = State.JANDY_EXPECT_STX;
                        pentairPre = 0;
                    } else {
                        pentairPre = advancePentairPre(b, pentairPre);
                        if (pentairPre == 4) {
                            state = State.PENTAIR_BODY;
                            bodyLen = 0;
                            append(FrameBytes.PP1);
                            append(FrameBytes.PP2);
                            append(FrameBytes.PP3);
                            append(FrameBytes.PP4);
                            pentairDataLen = -1;
                            pentairPre = 0;
                        }
                    }
                }
                case JANDY_EXPECT_STX -> {
                    if (b == FrameBytes.STX) {
                        bodyLen = 0;
                        append(FrameBytes.DLE);
                        append(FrameBytes.STX);
                        state = State.JANDY_BODY;
                    } else if (b == FrameBytes.DLE) {
                        // Another DLE; stay waiting for STX.
                        state = State.JANDY_EXPECT_STX;
                    } else {
                        // Spurious; restart hunting (the byte may itself begin a Pentair run).
                        state = State.IDLE;
                        pentairPre = advancePentairPre(b, 0);
                    }
                }
                case JANDY_BODY -> {
                    if (b == FrameBytes.DLE) {
                        state = State.JANDY_AFTER_DLE;
                    } else {
                        append(b);
                        if (bodyLen > maxFrameLength) {
                            return new FrameRead.Malformed(MalformedReason.TOO_LARGE, bodyBytes());
                        }
                    }
                }
                case JANDY_AFTER_DLE -> {
                    if (b == FrameBytes.NUL) {
                        // Escaped DLE: keep one 0x10, drop the NUL.
                        append(FrameBytes.DLE);
                        state = State.JANDY_BODY;
                        if (bodyLen > maxFrameLength) {
                            return new FrameRead.Malformed(MalformedReason.TOO_LARGE, bodyBytes());
                        }
                    } else if (b == FrameBytes.ETX) {
                        // End of Jandy frame.
                        append(FrameBytes.DLE);
                        append(FrameBytes.ETX);
                        return finishJandy(bodyBytes());
                    } else {
                        // Unexpected byte after DLE; treat as end of a corrupt frame. If that byte could itself begin a
                        // new frame (DLE starts a Jandy frame, PP1/0xFF starts a Pentair run), push it back so the
                        // re-hunt on the next next() call does not silently drop a frame after corruption.
                        byte[] partial = bodyBytes();
                        if (b == FrameBytes.DLE || b == FrameBytes.PP1) {
                            pushback = b;
                        }
                        return new FrameRead.Malformed(MalformedReason.BAD_CHECKSUM, partial);
                    }
                }
                case PENTAIR_BODY -> {
                    append(b);
                    int size = bodyLen;
                    if (size > maxFrameLength) {
                        return new FrameRead.Malformed(MalformedReason.TOO_LARGE, bodyBytes());
                    }
                    // Length field is the 9th byte (index 8): FF 00 FF A5 SUBTYPE TO FROM CMD LEN data... HI LO.
                    // get_packet reads it when index == 9, i.e. once the byte stored at packet[8] has arrived.
                    if (size == 9) {
                        pentairDataLen = b & 0xFF;
                    }
                    // Total on-wire length is LEN + 11 (9 header bytes + LEN data + 2 checksum).
                    if (pentairDataLen >= 0 && size >= 9 + pentairDataLen + 2) {
                        return finishPentair(bodyBytes());
                    }
                }
            }
        }
    }

    /**
     * Appends one byte to the reusable body accumulator, growing it only in the (already-malformed) case where the size
     * guard would otherwise be checked one byte too late.
     */
    private void append(int b) {
        if (bodyLen >= bodyBuf.length) {
            // Should not happen given the headroom over maxFrameLength, but never write out of bounds.
            return;
        }
        bodyBuf[bodyLen++] = (byte) b;
    }

    /**
     * @return a freshly copied byte[] of the bytes currently accumulated. Only the bytes handed to a {@link FrameRead}
     *         result escape, so they are copied; the scratch buffer itself is reused on the next {@link #next()} call.
     */
    private byte[] bodyBytes() {
        return Arrays.copyOf(bodyBuf, bodyLen);
    }

    private FrameRead finishJandy(byte[] frame) {
        int len = frame.length;
        // frame = DLE STX DEST CMD payload... CHECKSUM DLE ETX
        if (len < FrameBytes.MIN_FRAME_LENGTH) {
            return new FrameRead.Malformed(MalformedReason.TOO_SMALL, frame);
        }
        // Need at least DLE STX DEST CMD CHECKSUM DLE ETX = 7 bytes for a zero-length payload.
        if (len < 7) {
            return new FrameRead.Malformed(MalformedReason.TOO_SMALL, frame);
        }
        if (!checksumPolicy.jandyValid(frame, len)) {
            return new FrameRead.Malformed(MalformedReason.BAD_CHECKSUM, frame);
        }
        int dest = frame[2] & 0xFF;
        int cmd = frame[3] & 0xFF;
        byte[] payload = Arrays.copyOfRange(frame, 4, len - 3);
        return new FrameRead.Decoded(BusFrame.jandy(dest, cmd, payload));
    }

    private FrameRead finishPentair(byte[] frame) {
        int len = frame.length;
        // frame = FF 00 FF A5 SUBTYPE TO FROM CMD LEN data... HI LO.
        // A structurally valid frame is at least 11 bytes (LEN == 0 => 9 header + 0 data + 2 checksum).
        if (len < 11) {
            return new FrameRead.Malformed(MalformedReason.TOO_SMALL, frame);
        }
        if (!checksumPolicy.pentairValid(frame, len)) {
            return new FrameRead.Malformed(MalformedReason.BAD_CHECKSUM, frame);
        }
        int subType = frame[4] & 0xFF;
        int to = frame[5] & 0xFF;
        int from = frame[6] & 0xFF;
        int cmd = frame[7] & 0xFF;
        int dataLen = frame[8] & 0xFF;
        byte[] payload = Arrays.copyOfRange(frame, 9, 9 + dataLen);
        return new FrameRead.Decoded(BusFrame.pentair(subType, to, from, cmd, payload));
    }

    /**
     * Advances the {@code FF 00 FF A5} detection counter for one byte.
     *
     * @param b the byte just read
     * @param pre the current run length (0..3)
     * @return the new run length (0..4); 4 means the full header was just completed
     */
    private static int advancePentairPre(int b, int pre) {
        if (pre == 0 && b == FrameBytes.PP1) {
            return 1;
        }
        if (pre == 1 && b == FrameBytes.PP2) {
            return 2;
        }
        if (pre == 2 && b == FrameBytes.PP3) {
            return 3;
        }
        if (pre == 3 && b == FrameBytes.PP4) {
            return 4;
        }
        // Two consecutive 0xFF should not reset to 0 (PP1 PP1 ... PP1 PP2 ...).
        if (b == FrameBytes.PP1) {
            return 1;
        }
        return 0;
    }

    /**
     * Reads the next byte from the link, refilling the internal buffer as needed.
     *
     * @return the next byte (0..255), {@code -2} on a quiet-bus timeout, or {@code -1} at end of stream
     * @throws IOException if the link throws
     */
    private int nextByte() throws IOException {
        if (pushback >= 0) {
            int b = pushback;
            pushback = -1;
            return b;
        }
        if (readBufferPos >= readBufferLen) {
            int n = link.read(readBuffer, 0, readBuffer.length);
            if (n == 0) {
                return -2;
            }
            if (n < 0) {
                return -1;
            }
            readBufferLen = n;
            readBufferPos = 0;
        }
        return readBuffer[readBufferPos++] & 0xFF;
    }
}
