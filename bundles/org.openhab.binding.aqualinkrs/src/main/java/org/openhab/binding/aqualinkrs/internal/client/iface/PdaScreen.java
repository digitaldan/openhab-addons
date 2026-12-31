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
package org.openhab.binding.aqualinkrs.internal.client.iface;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * In-memory model of the PDA / AquaPalm handheld's line-buffer display.
 * <p>
 * The panel drives the handheld's small character display with a handful of primitives, mirrored from AqualinkD's
 * {@code pda_menu.c} ({@code process_pda_menu_packet}):
 * <ul>
 * <li><b>write line</b> - a {@code CMD_MSG_LONG} addresses a line by its low nibble and writes up to 16 characters into
 * it ({@link #writeLine(int, String)}).</li>
 * <li><b>clear</b> - {@code CMD_PDA_CLEAR} blanks every line and drops the highlight ({@link #clear()}).</li>
 * <li><b>highlight line</b> - {@code CMD_PDA_HIGHLIGHT} marks one line as selected; an out-of-range index clears the
 * highlight ({@link #highlightLine(int)}).</li>
 * <li><b>highlight characters</b> - {@code CMD_PDA_HIGHLIGHTCHARS} marks a character span within a line
 * ({@link #highlightChars(int, int, int)}).</li>
 * <li><b>shift lines</b> - {@code CMD_PDA_SHIFTLINES} scrolls a window of lines up or down by a signed amount,
 * vacating the line that scrolls off ({@link #shiftLines(int, int, int)}).</li>
 * </ul>
 * The buffer holds {@link #LINE_COUNT} lines (matching {@code PDA_LINES}, one more than the nine visible lines so a
 * shift never indexes out of bounds). Each line is at most {@link #LINE_LENGTH} characters ({@code AQ_MSGLEN}).
 * <p>
 * This is a pure, single-threaded data holder; callers serialize access (the PDA reader thread is single-threaded per
 * interface, and {@link PdaInterface} guards mutation on its own monitor).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
final class PdaScreen {

    /** Number of buffer lines ({@code PDA_LINES}): nine visible plus one shift-scratch line. */
    static final int LINE_COUNT = 10;

    /** Maximum characters in one line ({@code AQ_MSGLEN}). */
    static final int LINE_LENGTH = 16;

    /** Sentinel for "no highlight" ({@code -1} in {@code pda_menu.c}). */
    static final int NO_HIGHLIGHT = -1;

    private final String[] lines = new String[LINE_COUNT];

    private int highlightLine = NO_HIGHLIGHT;
    private int highlightCharStart = NO_HIGHLIGHT;
    private int highlightCharEnd = NO_HIGHLIGHT;

    PdaScreen() {
        clear();
    }

    /**
     * Blanks every line and drops any highlight. Mirrors the {@code CMD_PDA_CLEAR} branch.
     */
    void clear() {
        for (int i = 0; i < LINE_COUNT; i++) {
            lines[i] = "";
        }
        highlightLine = NO_HIGHLIGHT;
        highlightCharStart = NO_HIGHLIGHT;
        highlightCharEnd = NO_HIGHLIGHT;
    }

    /**
     * Writes a single line. The index is taken modulo the buffer the same way {@code pda_menu.c} masks it
     * ({@code packet[PKT_DATA] & 0xF}); indices that land at or beyond {@link #LINE_COUNT} are ignored, matching the
     * {@code index < 10} guard. The text is truncated to {@link #LINE_LENGTH} characters.
     *
     * @param index the target line index (already masked to its low nibble by the caller is fine; re-masked here)
     * @param text the text to place on the line
     */
    void writeLine(int index, String text) {
        int line = index & 0xF;
        if (line < 0 || line >= LINE_COUNT) {
            return;
        }
        lines[line] = text.length() > LINE_LENGTH ? text.substring(0, LINE_LENGTH) : text;
    }

    /**
     * Sets the highlighted line. An index greater than {@link #LINE_COUNT} clears the highlight (the panel sends
     * {@code 255} to turn highlighting off), mirroring the {@code CMD_PDA_HIGHLIGHT} branch.
     *
     * @param index the line to highlight, or an out-of-range value to clear
     */
    void highlightLine(int index) {
        if (index >= 0 && index <= LINE_COUNT) {
            highlightLine = index;
            highlightCharStart = NO_HIGHLIGHT;
            highlightCharEnd = NO_HIGHLIGHT;
        } else {
            highlightLine = NO_HIGHLIGHT;
            highlightCharStart = NO_HIGHLIGHT;
            highlightCharEnd = NO_HIGHLIGHT;
        }
    }

    /**
     * Marks a character span within a line as highlighted, mirroring the {@code CMD_PDA_HIGHLIGHTCHARS} branch.
     *
     * @param index the line index
     * @param start the first highlighted character
     * @param end the last highlighted character
     */
    void highlightChars(int index, int start, int end) {
        if (index >= 0 && index <= LINE_COUNT) {
            highlightLine = index;
            highlightCharStart = start;
            highlightCharEnd = end;
        } else {
            highlightLine = NO_HIGHLIGHT;
            highlightCharStart = NO_HIGHLIGHT;
            highlightCharEnd = NO_HIGHLIGHT;
        }
    }

    /**
     * Scrolls a window of lines by a signed amount, mirroring the {@code CMD_PDA_SHIFTLINES} branch. A negative shift
     * scrolls the window up (content moves toward lower indices) and blanks {@code lastLine}; a positive shift scrolls
     * down (content moves toward higher indices) and blanks {@code firstLine}.
     *
     * @param firstLine the first line of the affected window
     * @param lastLine the last line of the affected window
     * @param shift the signed number of lines to move (interpreted as a signed byte by the caller)
     */
    void shiftLines(int firstLine, int lastLine, int shift) {
        if (shift == 0) {
            return;
        }
        if (shift < 0) {
            for (int i = firstLine - shift; i <= lastLine; i++) {
                if (inRange(i + shift) && inRange(i)) {
                    lines[i + shift] = lines[i];
                }
            }
            if (inRange(lastLine)) {
                lines[lastLine] = "";
            }
        } else {
            for (int i = lastLine; i >= firstLine + shift; i--) {
                if (inRange(i) && inRange(i - shift)) {
                    lines[i] = lines[i - shift];
                }
            }
            if (inRange(firstLine)) {
                lines[firstLine] = "";
            }
        }
    }

    private static boolean inRange(int index) {
        return index >= 0 && index < LINE_COUNT;
    }

    /**
     * @param index the line index
     * @return the line at {@code index}, or {@code ""} if out of range
     */
    String line(int index) {
        return inRange(index) ? lines[index] : "";
    }

    /**
     * @return the index of the highlighted line, or {@link #NO_HIGHLIGHT}
     */
    int highlightedLine() {
        return highlightLine;
    }

    /**
     * @return the text of the highlighted line, or {@code ""} if nothing is highlighted
     */
    String highlightedText() {
        return highlightLine == NO_HIGHLIGHT ? "" : line(highlightLine);
    }

    /**
     * @return the first highlighted character index, or {@link #NO_HIGHLIGHT}
     */
    int highlightCharStart() {
        return highlightCharStart;
    }

    /**
     * @return the last highlighted character index, or {@link #NO_HIGHLIGHT}
     */
    int highlightCharEnd() {
        return highlightCharEnd;
    }

    /**
     * Returns the current visible lines, trailing blank lines removed, each trimmed of control characters and
     * surrounding whitespace. This is what the display snapshot publishes.
     *
     * @return the visible, cleaned lines top to bottom
     */
    List<String> visibleLines() {
        List<String> out = new ArrayList<>(LINE_COUNT);
        int lastNonBlank = -1;
        String[] cleaned = new String[LINE_COUNT];
        for (int i = 0; i < LINE_COUNT; i++) {
            cleaned[i] = clean(lines[i]);
            if (!cleaned[i].isEmpty()) {
                lastNonBlank = i;
            }
        }
        for (int i = 0; i <= lastNonBlank; i++) {
            out.add(cleaned[i]);
        }
        return out;
    }

    private static String clean(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append(c < 0x20 ? ' ' : c);
        }
        return sb.toString().trim();
    }
}
