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
package org.openhab.binding.aqualinkrs.internal.transport;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@link AqualinkLinkFactory} connection-string transport decision.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class AqualinkLinkFactoryTest {

    @Test
    void tcpSchemeIsTcp() {
        assertTrue(AqualinkLinkFactory.isTcp("tcp://192.168.1.50:5000"));
    }

    @Test
    void socketSchemeIsTcp() {
        assertTrue(AqualinkLinkFactory.isTcp("socket://host:9000"));
    }

    @Test
    void tcpSchemeIsCaseInsensitiveAndTrimmed() {
        assertTrue(AqualinkLinkFactory.isTcp("  TCP://host:1234 "));
    }

    @Test
    void serialDevicePathIsNotTcp() {
        assertFalse(AqualinkLinkFactory.isTcp("/dev/ttyUSB0"));
        assertFalse(AqualinkLinkFactory.isTcp("COM3"));
    }
}
