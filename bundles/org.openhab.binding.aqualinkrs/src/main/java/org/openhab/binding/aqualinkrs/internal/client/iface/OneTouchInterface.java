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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.ack.AckMode;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * {@link ControlInterface} emulating the OneTouch three-button keypad (addresses {@code 0x40-0x43}).
 * <p>
 * Decodes the panel's display traffic per AqualinkD's {@code onetouch.c}. Unlike the AllButton keypad, which emits a
 * single 16-character line, the OneTouch presents a 12-line ({@code ONETOUCH_LINES}) screen that is painted
 * incrementally:
 * <ul>
 * <li>{@code CMD_PDA_CLEAR} ({@code 0x09}) - blank the whole screen and start a new page.</li>
 * <li>{@code CMD_MSG_LONG} ({@code 0x04}) - {@code payload[0]} is the line index, {@code payload[1..16]} the 16 ASCII
 * characters ({@code AQ_MSGLEN}) painted on that line.</li>
 * <li>{@code CMD_PDA_HIGHLIGHT} ({@code 0x08}) - {@code payload[0]} is the highlighted line index (a value above the
 * line count clears the highlight).</li>
 * <li>{@code CMD_PDA_HIGHLIGHTCHARS} ({@code 0x10}) - {@code payload[0/1/2]} are line / start / stop char of a
 * highlighted span.</li>
 * <li>{@code CMD_PDA_SHIFTLINES} ({@code 0x0F}) - {@code payload[0/1/2]} are first line / last line / shift; scrolls
 * the
 * retained lines up or down by one when paging.</li>
 * </ul>
 * <p>
 * A completed page is recognised exactly as {@code process_onetouch_packet}: when a page is being filled and a
 * {@code CMD_PDA_HIGHLIGHT} or {@code CMD_STATUS} arrives, or when the previous frame was a {@code CMD_MSG_LONG} and
 * the
 * current one is a {@code CMD_PDA_HIGHLIGHT}. On completion the retained lines are published as a
 * {@link DisplaySnapshot}
 * and the joined text is set as {@link DecodedSystemUpdate#lastMessage()}, mirroring {@code new_menu}. From the page
 * text
 * this decodes the system state {@code onetouch.c} clearly extracts: the {@code Set Temp} pool/spa heater setpoints
 * ({@code log_heater_setpoints}), the {@code Freeze Protect} setpoint ({@code log_freeze_setpoints}), the temperature
 * units ({@code setUnits_ot}) and the {@code Version} panel model string ({@code log_panelversion}).
 * <p>
 * Per {@code caculate_ack_packet} (the {@code ONETOUCH} branch), the ack type is always {@code ACK_ONETOUCH}
 * ({@code 0x80}, i.e. {@link AckMode#NORMAL}) regardless of the inbound command - the OneTouch path, unlike AllButton,
 * never replies with a screen-busy type. The echoed command is the popped queue/programming key supplied by the base
 * class (consumed only on {@code CMD_STATUS}).
 * <p>
 * The 12-line page buffer is cross-packet menu state held on the instance; the reader thread is the sole caller of
 * {@link #onInboundFrame(BusFrame, PanelUpdateSink)}, and the buffer is also read by {@link #computeResponse(BusFrame)}
 * (via the page-completion check), so mutation is synchronized on this instance.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class OneTouchInterface extends AbstractControlInterface {

    /** Number of text lines on a OneTouch screen ({@code ONETOUCH_LINES}). */
    private static final int LINE_COUNT = 12;
    /** Number of ASCII characters on one display line ({@code AQ_MSGLEN}). */
    private static final int LINE_LENGTH = 16;

    /** {@code CMD_PDA_HIGHLIGHT} from {@code aq_serial.h} (collides with {@code CMD_MSG_LOOP_ST} in this context). */
    private static final int CMD_PDA_HIGHLIGHT = 0x08;
    /** {@code CMD_PDA_CLEAR} from {@code aq_serial.h}. */
    private static final int CMD_PDA_CLEAR = 0x09;
    /** {@code CMD_PDA_SHIFTLINES} from {@code aq_serial.h}. */
    private static final int CMD_PDA_SHIFTLINES = 0x0F;

    private static final DeviceId POOL_HEATER_ID = new DeviceId("pool-heater");
    private static final DeviceId SPA_HEATER_ID = new DeviceId("spa-heater");

    // Cross-packet page state. Guarded by this instance's monitor: onInboundFrame is called by the single reader
    // thread, but computeResponse reads pageFilling/lastCommand concurrently for the page-completion check.
    private final String[] lines = new String[LINE_COUNT];
    private boolean pageFilling = false;
    private int lastCommand = -1;

    /**
     * Creates a OneTouch interface bound to the OneTouch address range {@code 0x40-0x43}.
     */
    public OneTouchInterface() {
        super(InterfaceKind.THREE_BUTTON, AddressRange.ONE_TOUCH);
        clearPage();
    }

    /**
     * @param boundAddress the single OneTouch address to emulate (within 0x40-0x43)
     */
    public OneTouchInterface(int boundAddress) {
        super(InterfaceKind.THREE_BUTTON, AddressRange.ONE_TOUCH, boundAddress);
        clearPage();
    }

    @Override
    protected AckMode ackModeFor(BusFrame frame) {
        // caculate_ack_packet ONETOUCH branch: always ACK_ONETOUCH (0x80). Unlike ALLBUTTON, the OneTouch path never
        // replies with a screen-busy ack type. ackTypeByte() defaults to this mode's byte (0x80), which is correct.
        return AckMode.NORMAL;
    }

    @Override
    public synchronized void onInboundFrame(BusFrame frame, PanelUpdateSink sink) {
        int command = frame.command();
        switch (command) {
            case CMD_PDA_CLEAR -> clearPage();
            case CMD_MSG_LONG -> applyLine(frame);
            case CMD_PDA_SHIFTLINES -> applyShift(frame);
            default -> {
                // HIGHLIGHT/HIGHLIGHTCHARS only move the on-screen selection (not part of the published snapshot);
                // STATUS and other frames carry no display content. All may still complete a page below.
            }
        }

        // Page-completion detection, mirroring process_onetouch_packet: while filling, a HIGHLIGHT or STATUS frame
        // completes the page; alternatively a MSG_LONG followed by a HIGHLIGHT completes it (page-down case).
        boolean complete = (pageFilling && (command == CMD_PDA_HIGHLIGHT || command == CMD_STATUS))
                || (lastCommand == CMD_MSG_LONG && command == CMD_PDA_HIGHLIGHT);
        if (complete) {
            pageFilling = false;
            publishPage(sink);
        }

        if (command == CMD_PDA_CLEAR) {
            pageFilling = true;
        }
        lastCommand = command;
    }

    private void clearPage() {
        for (int i = 0; i < LINE_COUNT; i++) {
            lines[i] = "";
        }
    }

    /** {@code CMD_MSG_LONG}: payload[0] = line index, payload[1..16] = 16 ASCII chars. */
    private void applyLine(BusFrame frame) {
        if (frame.payloadLength() < 1) {
            return;
        }
        int index = frame.byteAt(0);
        if (index < 0 || index >= LINE_COUNT) {
            return;
        }
        int available = Math.max(0, Math.min(LINE_LENGTH, frame.payloadLength() - 1));
        byte[] text = new byte[available];
        for (int i = 0; i < available; i++) {
            text[i] = (byte) frame.byteAt(1 + i);
        }
        lines[index] = stripControl(new String(text, 0, available, StandardCharsets.US_ASCII));
    }

    /** {@code CMD_PDA_SHIFTLINES}: payload[0] = first line, payload[1] = last line, payload[2] = signed shift. */
    private void applyShift(BusFrame frame) {
        if (frame.payloadLength() < 3) {
            return;
        }
        int first = frame.byteAt(0);
        int last = frame.byteAt(1);
        int shift = (byte) frame.byteAt(2); // signed
        if (first < 0 || last >= LINE_COUNT || first > last || shift == 0) {
            return;
        }
        if (shift < 0) {
            // Scroll up: move lines towards lower indices.
            for (int i = first - shift; i <= last; i++) {
                lines[i + shift] = lines[i];
            }
        } else {
            // Scroll down: move lines towards higher indices.
            for (int i = last; i >= first + shift; i--) {
                lines[i] = lines[i - shift];
            }
        }
    }

    private void publishPage(PanelUpdateSink sink) {
        List<String> snapshotLines = new ArrayList<>(LINE_COUNT);
        for (String line : lines) {
            snapshotLines.add(line.trim());
        }
        publishDisplay(new DisplaySnapshot(List.copyOf(snapshotLines), Instant.now()));

        // lastMessage is the non-blank lines joined, matching the human-visible page content.
        StringBuilder joined = new StringBuilder();
        for (String line : snapshotLines) {
            if (!line.isEmpty()) {
                if (joined.length() > 0) {
                    joined.append(' ');
                }
                joined.append(line);
            }
        }

        DecodedSystemUpdate.Builder builder = DecodedSystemUpdate.builder().lastMessage(joined.toString());
        decodePage(builder, sink);
        sink.onSystemUpdate(builder.build());
    }

    /**
     * Decodes the system-level fields the OneTouch page clearly carries, mirroring {@code log_heater_setpoints},
     * {@code log_freeze_setpoints}, {@code setUnits_ot} and {@code log_panelversion}.
     */
    private void decodePage(DecodedSystemUpdate.Builder builder, PanelUpdateSink sink) {
        String title = line(0).trim();
        if (title.equalsIgnoreCase("Set Temp")) {
            decodeSetTemp(builder, sink);
        } else if (title.equalsIgnoreCase("Freeze Protect")) {
            decodeFreezeProtect(builder);
        } else if (isVersionPage()) {
            decodeVersion(builder);
        }
    }

    /**
     * {@code Set Temp} page (log_heater_setpoints): line 2 is the pool/temp1 heat setpoint, line 3 the spa/temp2 heat
     * setpoint, e.g. {@code "Pool Heat   90`F"} / {@code "Spa Heat   102`F"}.
     */
    private void decodeSetTemp(DecodedSystemUpdate.Builder builder, PanelUpdateSink sink) {
        String poolLine = line(2);
        String spaLine = line(3);
        Optional<TemperatureUnit> unit = unitOf(poolLine).or(() -> unitOf(spaLine));
        unit.ifPresent(builder::unit);

        if (startsWithIgnoreCase(poolLine, "Pool Heat") || startsWithIgnoreCase(poolLine, "Temp1")) {
            parseTemperature(poolLine).ifPresent(t -> sink.onDeviceUpdate(
                    DecodedDeviceUpdate.builder(POOL_HEATER_ID, DeviceKind.POOL_HEATER).setpoint(t).build()));
        }
        if (startsWithIgnoreCase(spaLine, "Spa Heat") || startsWithIgnoreCase(spaLine, "Temp2")) {
            parseTemperature(spaLine).ifPresent(t -> sink.onDeviceUpdate(
                    DecodedDeviceUpdate.builder(SPA_HEATER_ID, DeviceKind.SPA_HEATER).setpoint(t).build()));
        }
    }

    /**
     * {@code Freeze Protect} page (log_freeze_setpoints): line 3 carries the setpoint, e.g. {@code "Temp        38`F"}.
     */
    private void decodeFreezeProtect(DecodedSystemUpdate.Builder builder) {
        String tempLine = line(3);
        if (startsWithIgnoreCase(tempLine, "Temp")) {
            parseTemperature(tempLine).ifPresent(builder::freezeSetpoint);
            unitOf(tempLine).ifPresent(builder::unit);
        }
    }

    /**
     * Version page (log_panelversion): line 5 carries the model/panel string, e.g. {@code "   RS-8 Combo   "}.
     */
    private void decodeVersion(DecodedSystemUpdate.Builder builder) {
        String model = line(5).trim();
        if (!model.isEmpty()) {
            builder.panelModel(model);
        }
    }

    /**
     * A version page has no title and a {@code REV.}-prefixed line 7 (log_panelversion sample /
     * get_onetouch_menu_type).
     */
    private boolean isVersionPage() {
        return line(0).trim().isEmpty() && startsWithIgnoreCase(line(7).trim(), "REV");
    }

    private String line(int index) {
        return (index >= 0 && index < LINE_COUNT) ? lines[index] : "";
    }

    /**
     * Parses the temperature value and unit from a setpoint line such as {@code "Pool Heat   90`F"}, mirroring
     * {@code rsm_atoi} (first run of digits) and the trailing {@code F}/{@code C} unit character.
     */
    private Optional<Temperature> parseTemperature(String line) {
        OptionalInt value = firstInt(line);
        if (value.isEmpty()) {
            return Optional.empty();
        }
        TemperatureUnit unit = unitOf(line).isPresent() ? unitOf(line).get() : TemperatureUnit.FAHRENHEIT;
        return Optional.of(new Temperature(value.getAsInt(), unit));
    }

    /** The unit from a line's trailing {@code F}/{@code C} character (setUnits_ot), if any. */
    private Optional<TemperatureUnit> unitOf(String line) {
        for (int i = line.length() - 1; i >= 0; i--) {
            char c = Character.toUpperCase(line.charAt(i));
            if (c == 'F') {
                return Optional.of(TemperatureUnit.FAHRENHEIT);
            }
            if (c == 'C') {
                return Optional.of(TemperatureUnit.CELSIUS);
            }
            if (Character.isDigit(c)) {
                break; // unit always trails the value; stop once we are back among the digits
            }
        }
        return Optional.empty();
    }

    /** The first run of decimal digits in the string as an int (mimics rsm_atoi after the label). */
    private static OptionalInt firstInt(String s) {
        int i = 0;
        int n = s.length();
        while (i < n && !Character.isDigit(s.charAt(i))) {
            i++;
        }
        int start = i;
        while (i < n && Character.isDigit(s.charAt(i))) {
            i++;
        }
        if (i == start) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(s.substring(start, i)));
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    private static boolean startsWithIgnoreCase(String value, String prefix) {
        String trimmed = value.stripLeading();
        return trimmed.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    /** Replaces sub-0x20 control characters (e.g. the degree glyph) with spaces, preserving column positions. */
    private static String stripControl(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append(c < 0x20 ? ' ' : c);
        }
        return sb.toString();
    }
}
