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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link KeypressQueue}: pop only on STATUS, FIFO ordering, and overflow behaviour, against the
 * {@code pop_allb_cmd}/{@code push_allb_cmd} blueprint in {@code allbutton_aq_programmer.c}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class KeypressQueueTest {

    @Test
    void popsOnlyOnStatus() {
        KeypressQueue queue = new KeypressQueue();
        assertTrue(queue.offer(0x09));
        assertEquals(1, queue.size());

        // Non-status frame: nothing is consumed.
        assertEquals(KeypressQueue.NO_KEY, queue.pollOnStatus(false));
        assertEquals(1, queue.size());

        // Status frame: the key is consumed.
        assertEquals(0x09, queue.pollOnStatus(true));
        assertEquals(0, queue.size());

        // Empty queue on status yields the no-key sentinel.
        assertEquals(KeypressQueue.NO_KEY, queue.pollOnStatus(true));
    }

    @Test
    void preservesFifoOrder() {
        KeypressQueue queue = new KeypressQueue();
        queue.offer(0x01);
        queue.offer(0x02);
        queue.offer(0x03);
        assertEquals(0x01, queue.pollOnStatus(true));
        assertEquals(0x02, queue.pollOnStatus(true));
        assertEquals(0x03, queue.pollOnStatus(true));
    }

    @Test
    void overflowReturnsFalse() {
        KeypressQueue queue = new KeypressQueue(2);
        assertTrue(queue.offer(0x01));
        assertTrue(queue.offer(0x02));
        assertFalse(queue.offer(0x03));
        assertEquals(2, queue.size());
    }

    @Test
    void masksKeyToByte() {
        KeypressQueue queue = new KeypressQueue();
        queue.offer(0x109);
        assertEquals(0x09, queue.pollOnStatus(true));
    }
}
