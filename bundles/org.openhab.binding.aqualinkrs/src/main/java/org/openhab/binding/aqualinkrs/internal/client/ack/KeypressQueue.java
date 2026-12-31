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

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A thread-safe, bounded FIFO of pending key codes waiting to be sent to the panel in normal (non-programming) mode.
 * <p>
 * This mirrors the {@code _allb_commands} stack and {@code push_allb_cmd}/{@code pop_allb_cmd} logic in AqualinkD's
 * {@code allbutton_aq_programmer.c}. The defining behaviour copied from the blueprint is that a queued key is only ever
 * dequeued in reply to a {@code CMD_STATUS} packet ({@code _allb_stack_place > 0 && last_packet_type == CMD_STATUS}):
 * see {@link #pollOnStatus(boolean)}. The panel will not accept a key on any other packet type, so a non-STATUS frame
 * never consumes from the queue.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypressQueue {

    /**
     * Sentinel returned when there is no key to send. Matches the {@code NUL} (0x00) "no command" value popped by
     * {@code pop_allb_cmd} when the queue is empty or the inbound packet is not a STATUS.
     */
    public static final int NO_KEY = 0x00;

    /** Default capacity, matching AqualinkD's {@code MAX_STACK} of 20. */
    public static final int DEFAULT_CAPACITY = 20;

    private final Logger logger = LoggerFactory.getLogger(KeypressQueue.class);
    private final BlockingQueue<Integer> queue;

    /**
     * Creates a queue with the {@link #DEFAULT_CAPACITY default capacity}.
     */
    public KeypressQueue() {
        this(DEFAULT_CAPACITY);
    }

    /**
     * @param capacity the maximum number of pending keys
     */
    public KeypressQueue(int capacity) {
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    /**
     * Appends a key code to the tail of the queue.
     *
     * @param keyCode the key code to enqueue (in the range {@code 0..255})
     * @return {@code true} if the key was queued, or {@code false} (and a WARN is logged) if the queue is full,
     *         mirroring the "Command queue overflow" error in {@code push_allb_cmd}.
     */
    public boolean offer(int keyCode) {
        boolean added = queue.offer(keyCode & 0xFF);
        if (!added) {
            logger.warn("Keypress queue overflow, too many unsent commands to the RS control panel; dropping 0x{}",
                    Integer.toHexString(keyCode & 0xFF));
        }
        return added;
    }

    /**
     * Returns the next pending key, but only when replying to a STATUS frame.
     * <p>
     * Mirrors {@code pop_allb_cmd}: a key is only consumed when {@code last_packet_type == CMD_STATUS}. On any other
     * frame type the queue is left untouched and {@link #NO_KEY} is returned.
     *
     * @param isStatusFrame {@code true} if the inbound frame being acked is a {@code CMD_STATUS} frame
     * @return the dequeued key code, or {@link #NO_KEY} if not a status frame or the queue is empty
     */
    public int pollOnStatus(boolean isStatusFrame) {
        if (!isStatusFrame) {
            return NO_KEY;
        }
        Integer head = queue.poll();
        return head == null ? NO_KEY : head;
    }

    /**
     * Drops every key that has not been sent yet.
     */
    public void clear() {
        queue.clear();
    }

    /**
     * @return the number of pending keys.
     */
    public int size() {
        return queue.size();
    }
}
