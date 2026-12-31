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
package org.openhab.binding.aqualinkrs.internal.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.FrameRead;
import org.openhab.binding.aqualinkrs.internal.client.frame.FrameReader;
import org.openhab.binding.aqualinkrs.internal.client.frame.JandyFrameCodec;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadKeys;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;

/**
 * A test helper that plays the role of the RS panel master on the controller side of a
 * {@link org.openhab.binding.aqualinkrs.internal.client.transport.LoopbackLink} pair, emitting a realistic AllButton
 * (address {@code 0x08}) traffic pattern and reading back the emulated keypad's acks.
 * <p>
 * On {@link #pump(int)} it cycles: a PROBE to {@code 0x08}, a MSG frame carrying a display line (the temperature loop),
 * and a STATUS frame; after each frame it reads the ack the {@link BusEngine} writes back and records the echoed key
 * code (the third byte of the ack payload region). A STATUS ack is where queued keypresses surface, so any pressed key
 * appears in {@link #echoedKeys()}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class SimulatedAllButtonPanel {

    /** The AllButton keypad address the panel polls. */
    public static final int KEYPAD_ADDRESS = 0x08;

    private static final int CMD_PROBE = 0x00;
    private static final int CMD_ACK = 0x01;
    private static final int CMD_STATUS = 0x02;
    private static final int CMD_MSG = 0x03;

    private final Rs485Link link;
    private final JandyFrameCodec codec = new JandyFrameCodec();
    private final FrameReader reader;
    private final List<Integer> echoedKeys = new CopyOnWriteArrayList<>();
    private final List<String> displayLoop;
    private int displayIndex = 0;
    private boolean pumpOn;

    /**
     * @param controllerSideLink the panel-master end of the loopback pair (i.e. {@code pair[1]})
     * @param displayLoop the display lines the panel cycles through on its MSG frames
     */
    public SimulatedAllButtonPanel(Rs485Link controllerSideLink, List<String> displayLoop) {
        this.link = controllerSideLink;
        this.reader = new FrameReader(controllerSideLink);
        this.displayLoop = new ArrayList<>(displayLoop);
    }

    /**
     * Runs {@code cycles} poll cycles. Each cycle sends a PROBE, a MSG (display line) and a STATUS frame, reading the
     * emulated keypad's ack after each.
     *
     * @param cycles the number of poll cycles to run
     * @throws IOException on a link error
     */
    public void pump(int cycles) throws IOException {
        for (int i = 0; i < cycles && link.isOpen(); i++) {
            sendAndReadAck(CMD_PROBE, new byte[0]);
            sendAndReadAck(CMD_MSG, nextMessagePayload());
            sendAndReadAck(CMD_STATUS, new byte[] { 0, (byte) (pumpOn ? 0x10 : 0), 0, 0, 0 });
        }
    }

    private byte[] nextMessagePayload() {
        String line = displayLoop.isEmpty() ? "" : displayLoop.get(displayIndex % displayLoop.size());
        displayIndex++;
        // payload = [segment index 0][16 ASCII chars], as decoded by KeypadInterface.
        byte[] text = line.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[1 + 16];
        Arrays.fill(payload, (byte) ' ');
        payload[0] = 0;
        for (int i = 0; i < 16 && i < text.length; i++) {
            payload[1 + i] = text[i];
        }
        return payload;
    }

    private void sendAndReadAck(int command, byte[] payload) throws IOException {
        byte[] frame = codec.encode(BusFrame.jandy(KEYPAD_ADDRESS, command, payload));
        link.write(frame, 0, frame.length);
        readAck();
    }

    /**
     * Reads one ack frame from the keypad and records the echoed key code. Tolerates a couple of idle reads in case the
     * reader thread has not written yet.
     */
    private void readAck() throws IOException {
        for (int attempts = 0; attempts < 50 && link.isOpen(); attempts++) {
            FrameRead read = reader.next();
            if (read instanceof FrameRead.Decoded decoded) {
                BusFrame frame = decoded.frame();
                if (frame.command() == CMD_ACK && frame.payloadLength() >= 2) {
                    // payload = [ackType, echoedKey]
                    echoedKeys.add(frame.byteAt(1));
                    if (frame.byteAt(1) == KeypadKeys.PUMP) {
                        pumpOn = !pumpOn;
                    }
                }
                return;
            }
            // Idle/Malformed: try again briefly.
        }
    }

    /**
     * @return the key codes echoed back in acks, in order (the {@code NO_KEY} 0x00 padding is included).
     */
    public List<Integer> echoedKeys() {
        return List.copyOf(echoedKeys);
    }

    /**
     * @return the non-zero key codes echoed back, i.e. real keypresses observed by the panel.
     */
    public List<Integer> pressedKeys() {
        return echoedKeys.stream().filter(k -> k != 0).toList();
    }
}
