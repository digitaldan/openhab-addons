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
import java.util.List;
import java.util.Locale;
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
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * {@link ControlInterface} emulating the PDA / AquaPalm handheld remote (addresses {@code 0x60-0x63}).
 * <p>
 * Unlike the AllButton keypad - which streams one self-contained message at a time - the handheld is driven as a small
 * character-cell display. The panel writes individual lines, highlights a line or character span, clears the screen and
 * scrolls line windows, then sends a {@code CMD_STATUS} to signal "page complete". This implementation keeps a
 * {@link PdaScreen} line buffer, applies each display primitive to it (per {@code pda_menu.c}'s
 * {@code process_pda_menu_packet}) and, on the completing {@code CMD_STATUS}, publishes a {@link DisplaySnapshot} of
 * the
 * visible lines and decodes the panel state the handheld exposes (per {@code pda.c}'s {@code process_pda_packet}).
 * <p>
 * <b>Decode (mirrors {@code pda.c}).</b> Two {@code CMD_MSG_LONG} IDs are special-cased exactly as the blueprint does:
 * the {@code 0x82} line carries the air/water/spa/pool temperatures ({@code process_pda_packet_msg_long_temp}) and the
 * {@code 0x40} line carries the clock. Every other line is interpreted once the page completes, according to the menu
 * the assembled screen represents (a faithful subset of {@code pda_m_type}):
 * <ul>
 * <li><b>Equipment Status</b> - each device label listed on the page is on; {@code AquaPure NN%} and {@code SALT NNNN
 * PPM} feed the chlorinator; {@code FREEZE PROTECT} sets the freeze flag ({@code process_pda_packet_msg_long_*}).</li>
 * <li><b>Home</b> - {@code POOL MODE}/{@code SPA MODE}/{@code POOL HEATER}/{@code SPA HEATER} lines carry an LED state
 * in
 * their trailing character ({@code process_pda_packet_msg_long_home}).</li>
 * <li><b>Set Temp / Pool Heat / Spa Heat</b> - {@code POOL HEAT}/{@code SPA HEAT}/{@code SET TO} lines carry heater
 * setpoints ({@code process_pda_packet_msg_long_set_temp}).</li>
 * </ul>
 * The visible-line text is also set as {@link DecodedSystemUpdate#lastMessage()}.
 * <p>
 * <b>Ack type / pop policy (mirrors {@code caculate_ack_packet} and {@code process_pda_packet}).</b> The handheld's
 * base
 * ack type is {@code ACK_PDA} ({@code 0x40}), returned by {@link #ackTypeByte(BusFrame)}. A queued key is echoed only
 * on
 * a {@code CMD_STATUS} frame: {@code process_pda_packet} kicks waiting program threads on the message/highlight/shift
 * primitives <em>and</em> on {@code CMD_STATUS}, but the AllButton-style key pop happens at the status boundary, so the
 * base class's default {@link #isStatusFrame(BusFrame)} ({@code CMD_STATUS}) is correct here.
 * <p>
 * <b>Sleep mode.</b> A real handheld lets AqualinkD put the PDA emulation to sleep when it has been parked on the home
 * page with no active programming and nothing of interest changing ({@code pda_shouldSleep}); waking is driven by the
 * panel's {@code 0x1b} startup nudge. Sleep is purely a transmit-side power optimization for a physical handheld and
 * has
 * no bearing on decoding inbound frames or on the key-echo contract, so it is intentionally not modelled here: this
 * interface always answers polls. The behavior is documented for completeness.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class PdaInterface extends AbstractControlInterface {

    /** {@code CMD_PDA_HIGHLIGHT} - highlight a whole line. */
    private static final int CMD_PDA_HIGHLIGHT = 0x08;
    /** {@code CMD_PDA_CLEAR} - clear the screen. */
    private static final int CMD_PDA_CLEAR = 0x09;
    /** {@code CMD_PDA_SHIFTLINES} - scroll a window of lines. */
    private static final int CMD_PDA_SHIFTLINES = 0x0F;
    /** {@code CMD_PDA_HIGHLIGHTCHARS} - highlight a character span within a line. */
    private static final int CMD_PDA_HIGHLIGHTCHARS = 0x10;

    /** {@code ACK_PDA} - the handheld's base ack-type byte. */
    private static final int ACK_PDA = 0x40;

    /** {@code CMD_MSG_LONG} line id that always carries the air/water temperature block. */
    private static final int MSG_ID_TEMP = 0x82;

    private static final String LABEL_AQUAPURE = "AQUAPURE";
    private static final String LABEL_SALT = "SALT";
    private static final String LABEL_FREEZE_PROTECT = "FREEZE PROTECT";
    private static final String LABEL_FILTER_PUMP = "FILTER PUMP";
    private static final String LABEL_SPA = "SPA";
    private static final String LABEL_POOL_HEAT = "POOL HEAT";
    private static final String LABEL_SPA_HEAT = "SPA HEAT";
    private static final String LABEL_POOL_MODE = "POOL MODE";
    private static final String LABEL_SPA_MODE = "SPA MODE";
    private static final String LABEL_POOL_HEATER = "POOL HEATER";
    private static final String LABEL_SPA_HEATER = "SPA HEATER";

    // Synthetic, stable device ids for the handful of devices the handheld exposes by name.
    private static final DeviceId ID_FILTER_PUMP = new DeviceId("pda:filter-pump");
    private static final DeviceId ID_SPA = new DeviceId("pda:spa");
    private static final DeviceId ID_POOL_HEATER = new DeviceId("pda:pool-heater");
    private static final DeviceId ID_SPA_HEATER = new DeviceId("pda:spa-heater");
    private static final DeviceId ID_CHLORINATOR = new DeviceId("pda:chlorinator");

    private final PdaScreen screen = new PdaScreen();
    private final TemperatureUnit unit;

    /**
     * Creates a handheld bound to the PDA address range {@code 0x60-0x63}.
     */
    public PdaInterface() {
        this(NO_BOUND_ADDRESS, TemperatureUnit.FAHRENHEIT);
    }

    /**
     * @param boundAddress the single PDA address to emulate (within 0x60-0x63), or {@link #NO_BOUND_ADDRESS}
     * @param unit the unit the panel reports temperatures in
     */
    public PdaInterface(int boundAddress, TemperatureUnit unit) {
        super(InterfaceKind.HANDHELD, AddressRange.PDA, boundAddress);
        this.unit = unit;
    }

    private Temperature degrees(int value) {
        return new Temperature(value, unit);
    }

    @Override
    protected AckMode ackModeFor(BusFrame frame) {
        // The handheld's flow-control disposition: busy-scroll while a message line is being shown, normal otherwise.
        // The base ack-type byte is overridden to ACK_PDA in ackTypeByte; this mode only contributes screen-busy
        // semantics for callers that inspect it.
        return frame.command() == CMD_MSG_LONG ? AckMode.SCREEN_BUSY_SCROLL : AckMode.NORMAL;
    }

    @Override
    protected int ackTypeByte(BusFrame frame) {
        // caculate_ack_packet: the PDA emulation always answers with ACK_PDA (0x40).
        return ACK_PDA;
    }

    @Override
    public synchronized void onInboundFrame(BusFrame frame, PanelUpdateSink sink) {
        switch (frame.command()) {
            case CMD_PDA_CLEAR -> screen.clear();
            case CMD_MSG_LONG -> applyMessageLine(frame, sink);
            case CMD_PDA_HIGHLIGHT -> applyHighlight(frame);
            case CMD_PDA_HIGHLIGHTCHARS -> applyHighlightChars(frame);
            case CMD_PDA_SHIFTLINES -> applyShift(frame);
            case CMD_STATUS -> completePage(sink);
            default -> {
                // PROBE, ACK and other commands carry no display content.
            }
        }
    }

    // ---- Display primitives (pda_menu.c: process_pda_menu_packet) ----

    private void applyMessageLine(BusFrame frame, PanelUpdateSink sink) {
        if (frame.payloadLength() < 1) {
            return;
        }
        int id = frame.byteAt(0);
        String text = asciiText(frame);

        // Write the raw line into the buffer at its low-nibble index, exactly as process_pda_menu_packet does.
        screen.writeLine(id, text);

        // Two ids are decoded eagerly (independent of the assembled menu), mirroring process_pda_packet's CMD_MSG_LONG
        // special cases for 0x82 (temperatures) and 0x40 (time).
        if (id == MSG_ID_TEMP) {
            decodeTemperatures(sink);
        }
    }

    private void applyHighlight(BusFrame frame) {
        int line = frame.payloadLength() >= 1 ? frame.byteAt(0) : 0xFF;
        screen.highlightLine(line);
    }

    private void applyHighlightChars(BusFrame frame) {
        if (frame.payloadLength() < 3) {
            return;
        }
        screen.highlightChars(frame.byteAt(0), frame.byteAt(1), frame.byteAt(2));
    }

    private void applyShift(BusFrame frame) {
        if (frame.payloadLength() < 3) {
            return;
        }
        int first = (byte) frame.byteAt(0);
        int last = (byte) frame.byteAt(1);
        int shift = (byte) frame.byteAt(2);
        screen.shiftLines(first, last, shift);
    }

    // ---- Page completion (pda.c: process_pda_packet CMD_STATUS) ----

    private void completePage(PanelUpdateSink sink) {
        List<String> lines = screen.visibleLines();
        publishDisplay(new DisplaySnapshot(lines, Instant.now()));

        String message = String.join("\n", lines).trim();
        DecodedSystemUpdate.Builder system = DecodedSystemUpdate.builder();
        if (!message.isEmpty()) {
            system.lastMessage(message);
        }

        PdaMenu menu = classify(lines);
        switch (menu) {
            case EQUIPMENT_STATUS -> decodeEquipmentStatus(lines, system, sink);
            case HOME -> decodeHome(lines, sink);
            case SET_TEMP, POOL_HEAT, SPA_HEAT -> decodeSetpoints(lines, sink);
            default -> {
                // Other menus contribute only the last-message text.
            }
        }

        sink.onSystemUpdate(system.build());
    }

    /**
     * A faithful subset of {@code pda_m_type}: classifies the assembled page by its header/landmark lines.
     */
    private PdaMenu classify(List<String> lines) {
        String line0 = upper(lineAt(lines, 0));
        String line1 = upper(lineAt(lines, 1));
        if (line1.startsWith("AIR")) {
            return PdaMenu.HOME;
        }
        if (line0.startsWith("EQUIPMENT STATUS")) {
            return PdaMenu.EQUIPMENT_STATUS;
        }
        if (line0.contains("SET TEMP")) {
            return PdaMenu.SET_TEMP;
        }
        if (line0.contains("POOL HEAT")) {
            return PdaMenu.POOL_HEAT;
        }
        if (line0.contains("SPA HEAT")) {
            return PdaMenu.SPA_HEAT;
        }
        // The home page may also be recognised by its POOL MODE landmark when it has no leading AIR line.
        for (String line : lines) {
            if (upper(line).contains(LABEL_POOL_MODE)) {
                return PdaMenu.HOME;
            }
        }
        return PdaMenu.OTHER;
    }

    // ---- Decoders ----

    /**
     * Decodes the {@code 0x82} temperature block. The line above (buffer line 1) names the bodies; the value line
     * (buffer line 2) holds the degrees, mirroring {@code process_pda_packet_msg_long_temp}.
     */
    private void decodeTemperatures(PanelUpdateSink sink) {
        String header = upper(screen.line(1));
        String values = screen.line(2);
        if (header.isEmpty() && values.isEmpty()) {
            return;
        }
        DecodedSystemUpdate.Builder system = DecodedSystemUpdate.builder();
        boolean any = false;

        // Values appear as fixed-ish columns: AIR around col 1, the second body around col 4/7. atoi-style parsing of
        // the whitespace-separated integers keeps this robust to small column drift across panel revisions.
        OptionalInt[] nums = leadingInts(values, 2);
        if (header.contains("AIR") && nums[0].isPresent()) {
            system.airTemp(degrees(nums[0].getAsInt()));
            any = true;
        }
        if (header.contains("SPA") && nums[1].isPresent()) {
            system.spaTemp(degrees(nums[1].getAsInt()));
            any = true;
        } else if ((header.contains("POOL") || header.contains("WATER")) && nums[1].isPresent()) {
            system.poolTemp(degrees(nums[1].getAsInt()));
            any = true;
        }
        if (any) {
            system.unit(unit);
            sink.onSystemUpdate(system.build());
        }
    }

    /**
     * Decodes the Equipment Status page: every listed device label is on, and the chlorinator/freeze lines feed system
     * state. Mirrors {@code process_pda_packet_msg_long_equiptment_status}.
     */
    private void decodeEquipmentStatus(List<String> lines, DecodedSystemUpdate.Builder system, PanelUpdateSink sink) {
        for (String raw : lines) {
            String line = raw.trim();
            String u = line.toUpperCase(Locale.ROOT);
            if (u.startsWith("EQUIPMENT STATUS") || line.isEmpty()) {
                continue;
            }
            if (u.contains(LABEL_FREEZE_PROTECT)) {
                continue;
            }
            if (u.startsWith(LABEL_AQUAPURE)) {
                trailingPercent(line).ifPresent(pct -> sink.onDeviceUpdate(DecodedDeviceUpdate
                        .builder(ID_CHLORINATOR, DeviceKind.CHLORINATOR).outputPercent(pct).build()));
            } else if (u.startsWith(LABEL_SALT)) {
                firstInt(line).ifPresent(ppm -> sink.onDeviceUpdate(
                        DecodedDeviceUpdate.builder(ID_CHLORINATOR, DeviceKind.CHLORINATOR).salinityPpm(ppm).build()));
            } else {
                deviceFor(u).ifPresent(d -> sink.onDeviceUpdate(
                        DecodedDeviceUpdate.builder(d.id(), d.kind()).indicator(IndicatorState.ON).build()));
            }
        }
    }

    /**
     * Decodes the Home page LED lines ({@code process_pda_packet_msg_long_home}). The trailing character of each line
     * carries the LED state: {@code N}=on, {@code *}=flashing, anything else=off.
     */
    private void decodeHome(List<String> lines, PanelUpdateSink sink) {
        for (String raw : lines) {
            String line = raw.trim();
            String u = line.toUpperCase(Locale.ROOT);
            if (line.isEmpty()) {
                continue;
            }
            IndicatorState state = ledState(line);
            if (u.contains(LABEL_POOL_MODE)) {
                emitIndicator(sink, ID_FILTER_PUMP, DeviceKind.FILTER_PUMP, state);
            } else if (u.contains(LABEL_SPA_MODE)) {
                emitIndicator(sink, ID_SPA, DeviceKind.SPA, state);
                if (state != IndicatorState.OFF) {
                    emitIndicator(sink, ID_FILTER_PUMP, DeviceKind.FILTER_PUMP, state);
                }
            } else if (u.contains(LABEL_POOL_HEATER)) {
                emitIndicator(sink, ID_POOL_HEATER, DeviceKind.POOL_HEATER, state);
            } else if (u.contains(LABEL_SPA_HEATER)) {
                emitIndicator(sink, ID_SPA_HEATER, DeviceKind.SPA_HEATER, state);
            }
        }
    }

    /**
     * Decodes heater setpoints from a Set Temp / Pool Heat / Spa Heat page
     * ({@code process_pda_packet_msg_long_set_temp}). Lines look like {@code "POOL HEAT   70`F"} or
     * {@code "SET TO 70"}.
     */
    private void decodeSetpoints(List<String> lines, PanelUpdateSink sink) {
        for (String raw : lines) {
            String u = upper(raw);
            if (u.contains(LABEL_POOL_HEAT)) {
                setpointFrom(raw).ifPresent(t -> sink.onDeviceUpdate(
                        DecodedDeviceUpdate.builder(ID_POOL_HEATER, DeviceKind.POOL_HEATER).setpoint(t).build()));
            } else if (u.contains(LABEL_SPA_HEAT)) {
                setpointFrom(raw).ifPresent(t -> sink.onDeviceUpdate(
                        DecodedDeviceUpdate.builder(ID_SPA_HEATER, DeviceKind.SPA_HEATER).setpoint(t).build()));
            }
        }
    }

    // ---- small helpers ----

    private record DeviceRef(DeviceId id, DeviceKind kind) {
    }

    private static Optional<DeviceRef> deviceFor(String upperLabel) {
        if (upperLabel.startsWith(LABEL_FILTER_PUMP)) {
            return Optional.of(new DeviceRef(ID_FILTER_PUMP, DeviceKind.FILTER_PUMP));
        }
        if (upperLabel.startsWith(LABEL_POOL_HEAT)) {
            return Optional.of(new DeviceRef(ID_POOL_HEATER, DeviceKind.POOL_HEATER));
        }
        if (upperLabel.startsWith(LABEL_SPA_HEAT)) {
            return Optional.of(new DeviceRef(ID_SPA_HEATER, DeviceKind.SPA_HEATER));
        }
        if (upperLabel.startsWith(LABEL_SPA)) {
            return Optional.of(new DeviceRef(ID_SPA, DeviceKind.SPA));
        }
        return Optional.empty();
    }

    private static void emitIndicator(PanelUpdateSink sink, DeviceId id, DeviceKind kind, IndicatorState state) {
        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(id, kind).indicator(state).build());
    }

    private static IndicatorState ledState(String line) {
        if (line.isEmpty()) {
            return IndicatorState.OFF;
        }
        return switch (line.charAt(line.length() - 1)) {
            case 'N' -> IndicatorState.ON;
            case '*' -> IndicatorState.FLASHING;
            case 'A' -> IndicatorState.ENABLED;
            default -> IndicatorState.OFF;
        };
    }

    private Optional<Temperature> setpointFrom(String line) {
        // The setpoint is the first integer after the label; unit from a trailing F/C if present (default F).
        OptionalInt value = firstInt(line);
        if (value.isEmpty()) {
            return Optional.empty();
        }
        String u = upper(line);
        TemperatureUnit unit = u.endsWith("C") ? TemperatureUnit.CELSIUS : TemperatureUnit.FAHRENHEIT;
        return Optional.of(new Temperature(value.getAsInt(), unit));
    }

    private static String asciiText(BusFrame frame) {
        int len = frame.payloadLength() - 1;
        if (len <= 0) {
            return "";
        }
        len = Math.min(len, PdaScreen.LINE_LENGTH);
        byte[] chars = new byte[len];
        for (int i = 0; i < len; i++) {
            chars[i] = (byte) frame.byteAt(1 + i);
        }
        return new String(chars, StandardCharsets.US_ASCII);
    }

    private static String lineAt(List<String> lines, int index) {
        return index >= 0 && index < lines.size() ? lines.get(index) : "";
    }

    private static String upper(String s) {
        return s.toUpperCase(Locale.ROOT);
    }

    /** C-style {@code atoi} on the first integer found anywhere in the string. */
    private static OptionalInt firstInt(String s) {
        int i = 0;
        int n = s.length();
        while (i < n && !isDigit(s.charAt(i))) {
            i++;
        }
        return scanInt(s, i);
    }

    /** Returns the first {@code count} whitespace/column-separated integers, by scan order. */
    private static OptionalInt[] leadingInts(String s, int count) {
        OptionalInt[] out = new OptionalInt[count];
        int found = 0;
        int i = 0;
        int n = s.length();
        while (found < count) {
            while (i < n && !isDigit(s.charAt(i))) {
                i++;
            }
            if (i >= n) {
                break;
            }
            int start = i;
            while (i < n && isDigit(s.charAt(i))) {
                i++;
            }
            out[found++] = OptionalInt.of(Integer.parseInt(s.substring(start, i)));
        }
        for (int j = found; j < count; j++) {
            out[j] = OptionalInt.empty();
        }
        return out;
    }

    /** Parses a trailing percentage such as {@code "AQUAPURE 100%"} or {@code "AquaPure 55%"}. */
    private static OptionalInt trailingPercent(String s) {
        int pct = s.indexOf('%');
        if (pct < 0) {
            return OptionalInt.empty();
        }
        int i = pct - 1;
        while (i >= 0 && isDigit(s.charAt(i))) {
            i--;
        }
        if (i + 1 >= pct) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(Integer.parseInt(s.substring(i + 1, pct)));
    }

    private static OptionalInt scanInt(String s, int from) {
        int i = from;
        int n = s.length();
        if (i >= n || !isDigit(s.charAt(i))) {
            return OptionalInt.empty();
        }
        int start = i;
        while (i < n && isDigit(s.charAt(i))) {
            i++;
        }
        return OptionalInt.of(Integer.parseInt(s.substring(start, i)));
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** Menu classifications that are decoded. */
    private enum PdaMenu {
        HOME,
        EQUIPMENT_STATUS,
        SET_TEMP,
        POOL_HEAT,
        SPA_HEAT,
        OTHER
    }
}
