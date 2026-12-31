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
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.ack.AckMode;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadKeys;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reference {@link ControlInterface} emulating the AllButton wired keypad (addresses {@code 0x08-0x0B}).
 * <p>
 * Decodes the panel's display traffic per AqualinkD's {@code allbutton.c}: {@code CMD_MSG}/{@code CMD_MSG_LONG} carry a
 * one-byte segment index followed by 16 ASCII characters ({@code AQ_MSGLEN}). A single {@code CMD_MSG} (index 0) is a
 * complete message; a {@code CMD_MSG_LONG} sequence (index 1..5) is reassembled, each segment placed at offset
 * {@code (index-1) * 16}, and processed when the final segment (index 5) or a non-long frame arrives. The decoded text
 * is published as a {@link DisplaySnapshot} and set as {@link DecodedSystemUpdate#lastMessage()}.
 * <p>
 * The message text gives the temperatures {@code allbutton.c} clearly decodes: the
 * {@code "AIR TEMP"}, {@code "POOL TEMP"}, {@code "SPA TEMP"} and {@code "WATER TEMP"} loop messages (value via
 * {@code atoi} after the label, unit from the trailing {@code F}/{@code C} character via {@code setUnits}).
 * <p>
 * Per {@code caculate_ack_packet}, the ack type is {@link AckMode#SCREEN_BUSY_SCROLL} in reply to {@code CMD_MSG_LONG}
 * and {@link AckMode#NORMAL} otherwise; the echoed command is the popped queue/programming key from the base class.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class KeypadInterface extends AbstractControlInterface {

    /** Number of ASCII characters in one display message segment ({@code AQ_MSGLEN}). */
    private static final int MESSAGE_LENGTH = 16;
    /** Maximum reassembled long-message length ({@code AQ_MSGLONGLEN}). */
    private static final int LONG_MESSAGE_LENGTH = 128;

    private static final String MSG_AIR_TEMP = "AIR TEMP";
    private static final String MSG_POOL_TEMP = "POOL TEMP";
    private static final String MSG_SPA_TEMP = "SPA TEMP";
    private static final String MSG_WATER_TEMP = "WATER TEMP";

    // Setpoint loop messages (LNG_MSG_*_SET in aq_serial.h); the panel broadcasts these in its display loop.
    private static final String SET_POOL = "POOL TEMP IS SET TO";
    private static final String SET_SPA = "SPA TEMP IS SET TO";
    private static final String SET_FREEZE = "FREEZE PROTECTION IS SET TO";
    private static final String SET_TEMP1 = "TEMP1 (HIGH TEMP) IS SET TO";
    private static final String SET_TEMP2 = "TEMP2 (LOW TEMP) IS SET TO";

    private static final DeviceId POOL_HEATER_ID = new DeviceId("pool-heater");
    private static final DeviceId SPA_HEATER_ID = new DeviceId("spa-heater");
    private static final DeviceId SOLAR_HEATER_ID = new DeviceId("solar-heater");

    // ---- AllButton LED status decode (processLEDstate) ------------------------------------------------------------
    /** Number of LED-state bytes in a CMD_STATUS frame (AQ_PSTLEN); 2 bits per LED, so 4 LEDs per byte, 20 LEDs. */
    private static final int STATUS_LED_BYTES = 5;
    /**
     * LED index -&gt; circuit map for the RS4/RS8 panel layout, from AqualinkD {@code aq_panel.c initButtons} +
     * {@code aq_serial.h *_HTR_LED_INDEX}.
     * The indices deliberately jump around (Pump=6, Spa=5, Aux1-3=4/3/2, Aux4-5=8/7, Aux6=11, Aux7=0). RS12/16 panels
     * remap Aux4-7 to other LEDs and are NOT handled here.
     */
    private static final int LED_FILTER_PUMP = 6;
    private static final int LED_SPA = 5;
    private static final int[] LED_AUX = { 4, 3, 2, 8, 7, 11, 0 }; // Aux1..Aux7
    private static final int LED_POOL_HEATER = 14; // paired with LED 15 (the "enabled, not heating" indicator)
    private static final int LED_SPA_HEATER = 16; // paired with LED 17
    private static final int LED_SOLAR_HEATER = 18; // paired with LED 19

    private static final String DELAY_NOTICE = "WILL TURN";
    /** The time, date and air temperature, which the panel only shows while it is idle. */
    private static final Pattern IDLE_MESSAGE = Pattern
            .compile("\\d{1,2}:\\d{2} [AP]M|\\d{1,2}/\\d{1,2}/\\d{2}.*|AIR TEMP.*", Pattern.CASE_INSENSITIVE);

    /**
     * The LEDs from the most recent status frame.
     *
     * @param sequence increases by one for every status frame
     * @param states the LED states by index, empty until the first status frame
     */
    public record LedSnapshot(long sequence, List<IndicatorState> states) {
    }

    private final Logger logger = LoggerFactory.getLogger(KeypadInterface.class);

    private volatile LedSnapshot leds = new LedSnapshot(0, List.of());
    private volatile long delayNotices;
    private volatile long idleMessages;

    /**
     * Which LED indices have ever been non-OFF. A heater is only surfaced once its LED has been seen active, because
     * the status does not tell us which heaters exist. The pump, spa and auxiliaries are always surfaced so they can be
     * switched on after a restart.
     */
    private final boolean[] ledEverActive = new boolean[STATUS_LED_BYTES * 4];

    // Long-message reassembly buffer. Guarded by this instance's monitor; the reader thread is single-threaded for a
    // given interface, but onInboundFrame and computeResponse may interleave, so keep mutation synchronized.
    private final byte[] longMessageBuffer = new byte[LONG_MESSAGE_LENGTH];
    private int longMessageHighWater = 0;

    /**
     * Creates a keypad bound to the AllButton address range {@code 0x08-0x0B}.
     */
    public KeypadInterface() {
        super(InterfaceKind.KEYPAD, AddressRange.ALL_BUTTON);
    }

    /**
     * @param boundAddress the single AllButton address to emulate (within 0x08-0x0B)
     */
    public KeypadInterface(int boundAddress) {
        super(InterfaceKind.KEYPAD, AddressRange.ALL_BUTTON, boundAddress);
    }

    /**
     * @return the LEDs from the most recent status frame
     */
    public LedSnapshot leds() {
        return leds;
    }

    /**
     * @return how many "... will turn on/off after ..." messages the panel has shown
     */
    public long delayNotices() {
        return delayNotices;
    }

    /**
     * @return how many idle messages the panel has shown. These stop while a color light is showing its color menu.
     */
    public long idleMessages() {
        return idleMessages;
    }

    @Override
    protected AckMode ackModeFor(BusFrame frame) {
        // caculate_ack_packet: ALLBUTTON uses ACK_SCREEN_BUSY_SCROLL for CMD_MSG_LONG, ACK_NORMAL otherwise.
        return frame.command() == CMD_MSG_LONG ? AckMode.SCREEN_BUSY_SCROLL : AckMode.NORMAL;
    }

    @Override
    public void onInboundFrame(BusFrame frame, PanelUpdateSink sink) {
        switch (frame.command()) {
            case CMD_MSG, CMD_MSG_LONG -> decodeMessage(frame, sink);
            case CMD_MSG_LOOP_ST -> resetAssembly();
            case CMD_STATUS -> decodeStatusLeds(frame, sink);
            default -> {
                // PROBE, ACK: no content to decode.
            }
        }
    }

    /**
     * Decodes the AllButton {@code CMD_STATUS} LED bytes into circuit on/off, mirroring AqualinkD
     * {@code processLEDstate}
     * ({@code allbutton.c}). The payload's first {@link #STATUS_LED_BYTES} bytes hold 20 LEDs, 2 bits each: the high
     * bit
     * of a pair means FLASHING, the low bit means ON, neither means OFF. Circuits are read at the fixed LED indices in
     * {@link #LED_AUX} etc.; heaters use two adjacent LEDs (heating + "enabled"). Heaters are only emitted
     * once their LED has been seen active.
     */
    private void decodeStatusLeds(BusFrame frame, PanelUpdateSink sink) {
        if (frame.payloadLength() < STATUS_LED_BYTES) {
            return;
        }
        IndicatorState[] led = new IndicatorState[ledEverActive.length];
        for (int byteIndex = 0; byteIndex < STATUS_LED_BYTES; byteIndex++) {
            int value = frame.byteAt(byteIndex) & 0xFF;
            for (int bit = 0; bit < 8; bit += 2) {
                int index = byteIndex * 4 + bit / 2;
                IndicatorState state = ((value >> (bit + 1)) & 1) == 1 ? IndicatorState.FLASHING
                        : ((value >> bit) & 1) == 1 ? IndicatorState.ON : IndicatorState.OFF;
                led[index] = state;
                if (state != IndicatorState.OFF) {
                    ledEverActive[index] = true;
                }
            }
        }

        emitCircuit(sink, DeviceKind.FILTER_PUMP, "Filter Pump", led, LED_FILTER_PUMP);
        emitCircuit(sink, DeviceKind.SPA, "Spa", led, LED_SPA);
        for (int i = 0; i < LED_AUX.length; i++) {
            emitCircuit(sink, DeviceKind.AUXILIARY, "Aux" + (i + 1), led, LED_AUX[i]);
        }
        emitHeater(sink, DeviceKind.POOL_HEATER, POOL_HEATER_ID, led, LED_POOL_HEATER);
        emitHeater(sink, DeviceKind.SPA_HEATER, SPA_HEATER_ID, led, LED_SPA_HEATER);
        emitHeater(sink, DeviceKind.SOLAR_HEATER, SOLAR_HEATER_ID, led, LED_SOLAR_HEATER);
        leds = new LedSnapshot(leds.sequence() + 1, List.of(led));
    }

    /**
     * Reads the state of the circuit or heater that a toggle key controls.
     *
     * @param snapshot the LEDs to read
     * @param key the toggle key, see {@link KeypadKeys}
     * @return the state, or {@link IndicatorState#UNKNOWN} if there is no status yet or the key has no LED
     */
    public static IndicatorState stateForKey(LedSnapshot snapshot, int key) {
        List<IndicatorState> led = snapshot.states();
        if (led.isEmpty()) {
            return IndicatorState.UNKNOWN;
        }
        return switch (key) {
            case KeypadKeys.PUMP -> led.get(LED_FILTER_PUMP);
            case KeypadKeys.SPA -> led.get(LED_SPA);
            case KeypadKeys.AUX1 -> led.get(LED_AUX[0]);
            case KeypadKeys.AUX2 -> led.get(LED_AUX[1]);
            case KeypadKeys.AUX3 -> led.get(LED_AUX[2]);
            case KeypadKeys.AUX4 -> led.get(LED_AUX[3]);
            case KeypadKeys.AUX5 -> led.get(LED_AUX[4]);
            case KeypadKeys.AUX6 -> led.get(LED_AUX[5]);
            case KeypadKeys.AUX7 -> led.get(LED_AUX[6]);
            case KeypadKeys.POOL_HEATER -> heaterState(led.get(LED_POOL_HEATER), led.get(LED_POOL_HEATER + 1));
            case KeypadKeys.SPA_HEATER -> heaterState(led.get(LED_SPA_HEATER), led.get(LED_SPA_HEATER + 1));
            default -> IndicatorState.UNKNOWN;
        };
    }

    private static IndicatorState heaterState(IndicatorState heating, IndicatorState enabled) {
        return heating != IndicatorState.OFF ? IndicatorState.ON
                : enabled != IndicatorState.OFF ? IndicatorState.ENABLED : IndicatorState.OFF;
    }

    private void emitCircuit(PanelUpdateSink sink, DeviceKind kind, String label, IndicatorState[] led, int ledIndex) {
        sink.onDeviceUpdate(
                DecodedDeviceUpdate.builder(new DeviceId(label), kind).label(label).indicator(led[ledIndex]).build());
    }

    /**
     * A heater occupies two adjacent LEDs: {@code heating} (on and actively heating) and the next one, the "enabled but
     * not currently heating" indicator (AqualinkD's ENABLE state). Reports ON when heating, ENABLED when only the
     * second
     * LED is lit, otherwise OFF.
     */
    private void emitHeater(PanelUpdateSink sink, DeviceKind kind, DeviceId id, IndicatorState[] led, int heating) {
        int enabled = heating + 1;
        if (!ledEverActive[heating] && !ledEverActive[enabled]) {
            return;
        }
        sink.onDeviceUpdate(
                DecodedDeviceUpdate.builder(id, kind).indicator(heaterState(led[heating], led[enabled])).build());
    }

    private synchronized void decodeMessage(BusFrame frame, PanelUpdateSink sink) {
        if (frame.payloadLength() < 1) {
            return;
        }
        // payload[0] is the segment index (PKT_DATA); payload[1..16] are the 16 ASCII chars (PKT_DATA+1).
        int index = frame.byteAt(0);
        int textOffset = 1;
        int available = Math.min(MESSAGE_LENGTH, frame.payloadLength() - textOffset);
        if (available < 0) {
            available = 0;
        }

        if (index <= 1) {
            // Start of a (possibly long) message: clear buffer and write the first segment at offset 0.
            java.util.Arrays.fill(longMessageBuffer, (byte) 0);
            copySegment(frame, textOffset, 0, available);
            longMessageHighWater = available;
        } else {
            // Continuation segment placed at (index-1) * 16.
            int dest = (index - 1) * MESSAGE_LENGTH;
            if (dest + available <= LONG_MESSAGE_LENGTH) {
                copySegment(frame, textOffset, dest, available);
                longMessageHighWater = Math.max(longMessageHighWater, dest + available);
            } else {
                logger.debug("Long message segment index {} overflows reassembly buffer; truncating", index);
            }
        }

        // index 0 == complete short message; index 5 == final long-message segment (allbutton.c).
        if (index == 0 || index == 5) {
            processCompletedMessage(sink);
        }
    }

    private void copySegment(BusFrame frame, int payloadFrom, int destOffset, int length) {
        for (int i = 0; i < length; i++) {
            longMessageBuffer[destOffset + i] = (byte) frame.byteAt(payloadFrom + i);
        }
    }

    private void processCompletedMessage(PanelUpdateSink sink) {
        String raw = new String(longMessageBuffer, 0, longMessageHighWater, StandardCharsets.US_ASCII);
        String message = stripControlAndTrim(raw);

        publishDisplayLine(message);
        if (message.toUpperCase(Locale.ROOT).contains(DELAY_NOTICE)) {
            delayNotices++;
        }
        if (IDLE_MESSAGE.matcher(message).matches()) {
            idleMessages++;
        }

        DecodedSystemUpdate.Builder builder = DecodedSystemUpdate.builder().lastMessage(message);
        if (!applySetpoint(message, builder, sink)) {
            applyTemperature(message, builder);
        }
        sink.onSystemUpdate(builder.build());
    }

    /**
     * Decodes the setpoint loop messages ({@code "... IS SET TO nn"}), mirroring the {@code LNG_MSG_*_SET} branches of
     * {@code allbutton.c}. Pool/spa heater setpoints are emitted as device updates; the freeze-protect setpoint goes on
     * the system update. Returns {@code true} if the message was a setpoint message (so the current-temperature decode
     * is skipped - the setpoint strings also start with "POOL TEMP"/"SPA TEMP").
     */
    private boolean applySetpoint(String message, DecodedSystemUpdate.Builder builder, PanelUpdateSink sink) {
        String upper = message.toUpperCase(java.util.Locale.ROOT);
        if (upper.contains(SET_FREEZE)) {
            parseValueAfter(message, SET_FREEZE).ifPresent(builder::freezeSetpoint);
            return true;
        }
        if (upper.contains(SET_POOL) || upper.contains(SET_TEMP1)) {
            String token = upper.contains(SET_POOL) ? SET_POOL : SET_TEMP1;
            parseValueAfter(message, token).ifPresent(t -> sink.onDeviceUpdate(
                    DecodedDeviceUpdate.builder(POOL_HEATER_ID, DeviceKind.POOL_HEATER).setpoint(t).build()));
            return true;
        }
        if (upper.contains(SET_SPA) || upper.contains(SET_TEMP2)) {
            String token = upper.contains(SET_SPA) ? SET_SPA : SET_TEMP2;
            parseValueAfter(message, token).ifPresent(t -> sink.onDeviceUpdate(
                    DecodedDeviceUpdate.builder(SPA_HEATER_ID, DeviceKind.SPA_HEATER).setpoint(t).build()));
            return true;
        }
        return false;
    }

    private java.util.Optional<Temperature> parseValueAfter(String message, String upperToken) {
        int idx = message.toUpperCase(java.util.Locale.ROOT).indexOf(upperToken);
        if (idx < 0) {
            return java.util.Optional.empty();
        }
        return parseValueUnit(message.substring(idx + upperToken.length()).trim());
    }

    private synchronized void resetAssembly() {
        // Mirrors processMessageReset on CMD_MSG_LOOP_ST: a new display loop is starting.
        longMessageHighWater = 0;
    }

    /**
     * Decodes the temperature loop messages, mirroring the {@code MSG_*_TEMP} branches of {@code _processMessage}.
     */
    private void applyTemperature(String message, DecodedSystemUpdate.Builder builder) {
        if (matches(message, MSG_AIR_TEMP)) {
            parseTemperature(message, MSG_AIR_TEMP).ifPresent(builder::airTemp);
        } else if (matches(message, MSG_POOL_TEMP)) {
            parseTemperature(message, MSG_POOL_TEMP).ifPresent(builder::poolTemp);
        } else if (matches(message, MSG_SPA_TEMP)) {
            parseTemperature(message, MSG_SPA_TEMP).ifPresent(builder::spaTemp);
        } else if (matches(message, MSG_WATER_TEMP)) {
            // WATER TEMP applies to both pool and spa on a single-body panel (allbutton.c).
            parseTemperature(message, MSG_WATER_TEMP).ifPresent(t -> {
                builder.poolTemp(t);
                builder.spaTemp(t);
            });
        }
    }

    private static boolean matches(String message, String label) {
        return message.regionMatches(true, 0, label, 0, label.length());
    }

    /**
     * Parses a temperature value and unit from a label-prefixed message such as {@code "POOL TEMP 78`F"}, mirroring
     * {@code atoi(msg + LEN)} and {@code setUnits} (unit taken from the trailing {@code F}/{@code C}).
     */
    private java.util.Optional<Temperature> parseTemperature(String message, String label) {
        return parseValueUnit(message.substring(label.length()).trim());
    }

    /**
     * Parses a temperature value and unit from the text following a label/token, mirroring {@code atoi} plus
     * {@code setUnits} (unit taken from the trailing {@code F}/{@code C} character).
     */
    private java.util.Optional<Temperature> parseValueUnit(String rest) {
        if (rest.isEmpty()) {
            return java.util.Optional.empty();
        }
        char last = Character.toUpperCase(rest.charAt(rest.length() - 1));
        TemperatureUnit unit = last == 'C' ? TemperatureUnit.CELSIUS : TemperatureUnit.FAHRENHEIT;

        java.util.OptionalInt value = leadingInt(rest);
        if (value.isEmpty()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new Temperature(value.getAsInt(), unit));
    }

    /**
     * Mimics C {@code atoi}: parse a leading optional sign and digits, ignoring any trailing characters.
     */
    private static java.util.OptionalInt leadingInt(String s) {
        int i = 0;
        int n = s.length();
        while (i < n && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        int start = i;
        if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
            i++;
        }
        int digitsStart = i;
        while (i < n && Character.isDigit(s.charAt(i))) {
            i++;
        }
        if (i == digitsStart) {
            return java.util.OptionalInt.empty();
        }
        try {
            return java.util.OptionalInt.of(Integer.parseInt(s.substring(start, i)));
        } catch (NumberFormatException e) {
            return java.util.OptionalInt.empty();
        }
    }

    private static String stripControlAndTrim(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append(c < 0x20 ? ' ' : c);
        }
        return sb.toString().trim();
    }
}
