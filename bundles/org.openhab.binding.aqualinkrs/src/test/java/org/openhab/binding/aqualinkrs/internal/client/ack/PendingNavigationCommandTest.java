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
 * Tests {@link PendingNavigationCommand}: arm/emit-once-on-STATUS, the resend-after-stall watchdog, and reply reset,
 * against the programming branch of {@code pop_allb_cmd} in {@code allbutton_aq_programmer.c}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class PendingNavigationCommandTest {

    private static final int KEY_MENU = 0x09;

    @Test
    void armsAndEmitsOnceOnStatus() {
        PendingNavigationCommand pending = new PendingNavigationCommand();
        assertFalse(pending.isArmed());

        pending.arm(KEY_MENU);
        assertTrue(pending.isArmed());

        // Not a status frame: nothing emitted, still armed.
        assertEquals(KeypressQueue.NO_KEY, pending.takeOnStatus(false));
        assertTrue(pending.isArmed());

        // Status frame: emitted once, then cleared.
        assertEquals(KEY_MENU, pending.takeOnStatus(true));
        assertFalse(pending.isArmed());
        assertEquals(KeypressQueue.NO_KEY, pending.takeOnStatus(true));
    }

    @Test
    void resendsAfterStallThreshold() {
        PendingNavigationCommand pending = new PendingNavigationCommand();
        pending.arm(KEY_MENU);

        // Sending a navigation key on STATUS primes the watchdog (counter = 1).
        assertEquals(KEY_MENU, pending.takeOnStatus(true));
        assertTrue(pending.isAwaitingReply());

        // Counter advances 1 -> 2 -> 3 with no resend yet ...
        assertEquals(KeypressQueue.NO_KEY, pending.resendIfStalled());
        assertEquals(KeypressQueue.NO_KEY, pending.resendIfStalled());
        assertEquals(KeypressQueue.NO_KEY, pending.resendIfStalled());

        // ... and on the cycle the counter reads STALL_THRESHOLD (4 == > 3) the key is re-sent.
        assertEquals(KEY_MENU, pending.resendIfStalled());
        assertFalse(pending.isAwaitingReply());
    }

    @Test
    void expectedReplyCancelsWatchdog() {
        PendingNavigationCommand pending = new PendingNavigationCommand();
        pending.arm(KEY_MENU);
        assertEquals(KEY_MENU, pending.takeOnStatus(true));
        assertTrue(pending.isAwaitingReply());

        // A couple of non-reply cycles, then the expected message arrives.
        assertEquals(KeypressQueue.NO_KEY, pending.resendIfStalled());
        pending.noteExpectedReply();
        assertFalse(pending.isAwaitingReply());

        // No resend after the reply was seen.
        assertEquals(KeypressQueue.NO_KEY, pending.resendIfStalled());
    }

    @Test
    void nonNavigationKeyDoesNotArmWatchdog() {
        PendingNavigationCommand pending = new PendingNavigationCommand();
        // KEY_PUMP 0x02 is not one of ENTER/RIGHT/LEFT/MENU, so no reply is expected.
        pending.arm(0x02);
        assertEquals(0x02, pending.takeOnStatus(true));
        assertFalse(pending.isAwaitingReply());
        assertEquals(KeypressQueue.NO_KEY, pending.resendIfStalled());
    }
}
