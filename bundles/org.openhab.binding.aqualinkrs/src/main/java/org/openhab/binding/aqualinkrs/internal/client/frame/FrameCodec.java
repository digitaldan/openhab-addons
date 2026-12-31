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
 * Encodes a {@link BusFrame} into its on-wire byte sequence and exposes the checksum computation for testing.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface FrameCodec {

    /**
     * @return the protocol this codec handles
     */
    BusProtocol protocol();

    /**
     * Encodes a frame into the exact bytes to write to the link, including delimiters, checksum and (for Jandy)
     * DLE-escaping.
     *
     * @param frame the frame to encode
     * @return the full on-wire byte sequence
     */
    byte[] encode(BusFrame frame);

    /**
     * Computes the protocol checksum over the first {@code length} bytes of {@code frameBytes}.
     * <p>
     * For Jandy the return value is the single checksum byte ({@code 0..255}). For Pentair it is the 16-bit checksum
     * ({@code 0..65535}); the caller splits it into high and low bytes.
     *
     * @param frameBytes the framed bytes (including delimiters)
     * @param length the number of valid bytes in {@code frameBytes}
     * @return the computed checksum
     */
    int checksum(byte[] frameBytes, int length);
}
