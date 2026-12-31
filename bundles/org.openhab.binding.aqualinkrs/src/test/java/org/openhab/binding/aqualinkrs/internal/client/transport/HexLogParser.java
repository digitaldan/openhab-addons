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

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Parses AqualinkD-style packet hex logs into raw bytes.
 * <p>
 * Supported format: a frame is a run of hex bytes, each optionally prefixed with {@code 0x}, delimited by spaces or
 * pipe
 * characters ({@code |}), matching the {@code packetLogger.c} output (e.g. {@code 0x10|0x02|0x00|...}). Both
 * {@code 0x10 0x02 0x00} (space-delimited) and {@code 10|02|00} (pipe-delimited, with or without the {@code 0x} prefix)
 * are accepted. If a line contains a {@code HEX:} marker (as in AqualinkD debug logs), only the text after the last
 * {@code HEX:} is parsed. Blank lines and lines with no hex bytes are ignored by {@link #parseLog}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class HexLogParser {

    private HexLogParser() {
    }

    /**
     * Parses a single log line into a frame of bytes.
     *
     * @param line the log line
     * @return the decoded bytes (empty array if the line contains no hex bytes)
     */
    public static byte[] parseFrame(String line) {
        String body = line;
        int marker = body.lastIndexOf("HEX:");
        if (marker >= 0) {
            body = body.substring(marker + "HEX:".length());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String token : body.split("[\\s|]+")) {
            String t = token.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (t.startsWith("0x") || t.startsWith("0X")) {
                t = t.substring(2);
            }
            if (t.isEmpty() || !t.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
                continue;
            }
            // Each token is one byte; pad odd-length tokens are not expected, take low byte.
            out.write(Integer.parseInt(t, 16) & 0xFF);
        }
        return out.toByteArray();
    }

    /**
     * Parses a multi-line log into one frame per non-empty line.
     *
     * @param multiline the multi-line log text
     * @return one byte[] frame per line that yielded at least one byte
     */
    public static List<byte[]> parseLog(String multiline) {
        List<byte[]> frames = new ArrayList<>();
        for (String line : multiline.split("\\R")) {
            byte[] frame = parseFrame(line);
            if (frame.length > 0) {
                frames.add(frame);
            }
        }
        return frames;
    }
}
