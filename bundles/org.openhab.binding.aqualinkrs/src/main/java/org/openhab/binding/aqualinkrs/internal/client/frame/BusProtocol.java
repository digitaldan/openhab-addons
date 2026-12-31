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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The two wire protocols spoken on the Aqualink RS485 bus.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum BusProtocol {
    /** Jandy DLE/STX/ETX framing with an 8-bit checksum. */
    JANDY,
    /** Pentair {@code FF 00 FF A5} framing with a 16-bit checksum. */
    PENTAIR
}
