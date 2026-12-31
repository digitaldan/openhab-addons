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

/**
 * The programming-mode single pending-key slot plus the resend watchdog that drives a menu-navigation sequence.
 * <p>
 * This is the Java model of the programming-mode half of {@code pop_allb_cmd} in AqualinkD's
 * {@code allbutton_aq_programmer.c}, together with the {@code _allb_pgm_command}, {@code _allb_last_sent_command} and
 * {@code _expectNextMessage} state.
 * <p>
 * <b>Single slot.</b> In programming mode the keypress FIFO is not used; instead exactly one navigation key is held in
 * {@code _allb_pgm_command} and is sent on the next {@code CMD_STATUS} ({@link #takeOnStatus(boolean)}), then cleared.
 * <p>
 * <b>Resend watchdog.</b> When a navigation key that expects a screen change is sent ({@code KEY_ENTER},
 * {@code KEY_RIGHT}, {@code KEY_LEFT} or {@code KEY_MENU} in the C), {@code _expectNextMessage} is primed to {@code 1}.
 * Thereafter {@code pop_allb_cmd} runs each inbound packet:
 * <ul>
 * <li>if a message packet ({@code CMD_MSG}/{@code CMD_MSG_LONG}/{@code CMD_MSG_LOOP_ST}) arrives, the expected reply
 * has
 * been seen and the counter is reset to {@code 0} ({@link #noteExpectedReply()});</li>
 * <li>else if the counter is {@code > 3}, the last navigation key is re-sent and the counter is reset to
 * {@code 0};</li>
 * <li>else if the counter is {@code > 0}, it is incremented.</li>
 * </ul>
 * Concretely, the counter takes the values {@code 1, 2, 3, 4} on four successive non-reply packets, and on the cycle it
 * reads {@code 4} (the {@code > 3} test) the key is re-sent. So <b>four</b> consecutive non-reply packets after the
 * send trigger a resend ({@link #STALL_THRESHOLD}). Receiving any message packet in the meantime cancels the watchdog.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class PendingNavigationCommand {

    /**
     * The number of consecutive non-reply packets after a navigation send that triggers a resend. Matches the
     * {@code _expectNextMessage > 3} test in {@code pop_allb_cmd}, which fires once the counter reaches {@code 4}.
     */
    public static final int STALL_THRESHOLD = 4;

    private int pendingKey = KeypressQueue.NO_KEY;
    private int lastNavigationKey = KeypressQueue.NO_KEY;
    private int expectReplyCounter = 0;

    /**
     * Arms the single pending navigation key, replacing any previously armed (un-sent) key.
     *
     * @param keyCode the key code to send on the next STATUS (in the range {@code 0..255})
     */
    public synchronized void arm(int keyCode) {
        pendingKey = keyCode & 0xFF;
    }

    /**
     * Drops an unsent key and any pending resend.
     */
    public synchronized void clear() {
        pendingKey = KeypressQueue.NO_KEY;
        expectReplyCounter = 0;
    }

    /**
     * @return {@code true} if a key is armed and waiting to be sent.
     */
    public synchronized boolean isArmed() {
        return pendingKey != KeypressQueue.NO_KEY;
    }

    /**
     * Emits the armed key once, on a STATUS frame, then clears the slot. If the emitted key is a navigation key that
     * expects a screen change, the resend watchdog is primed.
     * <p>
     * Mirrors the programming branch of {@code pop_allb_cmd}: {@code if (_allb_pgm_command != NUL && last_packet_type
     * == CMD_STATUS) { cmd = _allb_pgm_command; _allb_pgm_command = NUL; }}.
     *
     * @param isStatusFrame {@code true} if the inbound frame being acked is a {@code CMD_STATUS} frame
     * @return the key code to send, or {@link KeypressQueue#NO_KEY} if nothing is armed or the frame is not a STATUS
     */
    public synchronized int takeOnStatus(boolean isStatusFrame) {
        if (!isStatusFrame || pendingKey == KeypressQueue.NO_KEY) {
            return KeypressQueue.NO_KEY;
        }
        int cmd = pendingKey;
        pendingKey = KeypressQueue.NO_KEY;
        if (expectsReply(cmd)) {
            lastNavigationKey = cmd;
            expectReplyCounter = 1;
        }
        return cmd;
    }

    /**
     * Advances the resend watchdog by one inbound-packet cycle and, if the expected reply has been overdue for
     * {@link #STALL_THRESHOLD} cycles, returns the last navigation key to be re-sent.
     * <p>
     * Mirrors the head of {@code pop_allb_cmd}: when {@code _expectNextMessage > 3} the last command is re-sent and the
     * counter reset; otherwise (when {@code > 0}) the counter is incremented. Call once per inbound packet, before
     * {@link #takeOnStatus(boolean)}.
     *
     * @return the key code to re-send, or {@link KeypressQueue#NO_KEY} if no resend is due
     */
    public synchronized int resendIfStalled() {
        if (expectReplyCounter <= 0) {
            return KeypressQueue.NO_KEY;
        }
        if (expectReplyCounter >= STALL_THRESHOLD) {
            expectReplyCounter = 0;
            return lastNavigationKey;
        }
        expectReplyCounter++;
        return KeypressQueue.NO_KEY;
    }

    /**
     * Notes that the message packet expected after a navigation key has arrived, cancelling the resend watchdog.
     * <p>
     * Mirrors the first branch of {@code pop_allb_cmd}, which resets {@code _expectNextMessage} to {@code 0} on
     * {@code CMD_MSG}/{@code CMD_MSG_LONG}/{@code CMD_MSG_LOOP_ST}.
     */
    public synchronized void noteExpectedReply() {
        expectReplyCounter = 0;
    }

    /**
     * @return {@code true} if the resend watchdog is currently armed (a navigation reply is awaited).
     */
    public synchronized boolean isAwaitingReply() {
        return expectReplyCounter > 0;
    }

    private static boolean expectsReply(int keyCode) {
        // KEY_ENTER 0x1d, KEY_RIGHT 0x18, KEY_LEFT 0x13, KEY_MENU 0x09 (aq_serial.h).
        return keyCode == 0x1d || keyCode == 0x18 || keyCode == 0x13 || keyCode == 0x09;
    }
}
