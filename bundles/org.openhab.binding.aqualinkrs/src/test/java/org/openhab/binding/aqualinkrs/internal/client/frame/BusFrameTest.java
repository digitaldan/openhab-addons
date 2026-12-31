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
package org.openhab.binding.aqualinkrs.internal.client.frame;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests value semantics of {@link BusFrame}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class BusFrameTest {

    @Test
    void valueBasedEqualityAcrossDistinctArrays() {
        BusFrame a = BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B });
        BusFrame b = BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B });
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    void differingPayloadIsNotEqual() {
        BusFrame a = BusFrame.jandy(0x50, 0x11, new byte[] { 0x4B });
        BusFrame b = BusFrame.jandy(0x50, 0x11, new byte[] { 0x4C });
        assertNotEquals(a, b);
    }

    @Test
    void jandyHasNoSource() {
        BusFrame a = BusFrame.jandy(0x50, 0x11, new byte[0]);
        assertEquals(BusFrame.NO_SOURCE, a.source());
        assertEquals(BusFrame.NO_SUBTYPE, a.subType());
        assertEquals(BusProtocol.JANDY, a.protocol());
    }

    @Test
    void pentairCarriesAllFourHeaderBytes() {
        // pentair(subType, to, from, cmd, payload) following the wire header order.
        BusFrame a = BusFrame.pentair(0x07, 0x60, 0x10, 0x08, new byte[0]);
        assertEquals(0x07, a.subType());
        assertEquals(0x60, a.destination());
        assertEquals(0x10, a.source());
        assertEquals(0x08, a.command());
        assertEquals(BusProtocol.PENTAIR, a.protocol());
    }

    @Test
    void pentairFramesDifferingOnlyInSubTypeAreNotEqual() {
        BusFrame a = BusFrame.pentair(0x07, 0x60, 0x10, 0x08, new byte[0]);
        BusFrame b = BusFrame.pentair(0x09, 0x60, 0x10, 0x08, new byte[0]);
        assertNotEquals(a, b);
    }

    @Test
    void byteAtIsUnsigned() {
        BusFrame a = BusFrame.jandy(0x00, 0x00, new byte[] { (byte) 0xFF, 0x00 });
        assertEquals(255, a.byteAt(0));
        assertEquals(0, a.byteAt(1));
        assertEquals(2, a.payloadLength());
    }
}
