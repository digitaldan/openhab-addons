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

import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A single, fully framed message exchanged on the RS485 bus, with delimiters, escaping and checksum already removed.
 * <p>
 * The {@code payload} holds the bytes that follow the command byte and precede the checksum, already DLE-unescaped for
 * the Jandy protocol. For the Jandy protocol there is no source address, so {@link #source()} is {@code -1}; for the
 * Pentair protocol it carries the {@code from} address.
 * <p>
 * The Pentair on-wire frame carries four header bytes between the {@code A5} marker and the length byte. AqualinkD's
 * {@code aq_serial.h} labels them (in wire order) {@code type to from type} and indexes them as: index 4 the
 * sub-type/version, index 5 the destination ({@code PEN_PKT_DEST}), index 6 the source ({@code PEN_PKT_FROM}) and index
 * 7 the command ({@code PEN_PKT_CMD}). They are surfaced as {@link #subType()}, {@link #destination()},
 * {@link #source()} and {@link #command()} respectively. For Jandy frames there is no sub-type, so {@link #subType()}
 * is
 * {@link #NO_SUBTYPE}.
 *
 * @param protocol the wire protocol this frame was framed with
 * @param destination the destination ("to") device address
 * @param command the command byte
 * @param payload the unescaped payload bytes after the command and before the checksum
 * @param source the Pentair source ("from") address, or {@code -1} for Jandy
 * @param subType the Pentair sub-type/version header byte (index 4), or {@code -1} for Jandy
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record BusFrame(BusProtocol protocol, int destination, int command, byte[] payload, int source, int subType) {

    /** Sentinel {@link #source()} value indicating no source address (Jandy). */
    public static final int NO_SOURCE = -1;

    /** Sentinel {@link #subType()} value indicating no sub-type byte (Jandy). */
    public static final int NO_SUBTYPE = -1;

    /**
     * Creates a Jandy frame (no source address).
     *
     * @param dest the destination device address
     * @param cmd the command byte
     * @param payload the unescaped payload bytes
     * @return a Jandy {@link BusFrame}
     */
    public static BusFrame jandy(int dest, int cmd, byte[] payload) {
        return new BusFrame(BusProtocol.JANDY, dest, cmd, payload, NO_SOURCE, NO_SUBTYPE);
    }

    /**
     * Creates a Pentair frame.
     * <p>
     * The argument order follows the on-wire header order {@code subType to from cmd}.
     *
     * @param subType the sub-type/version header byte (wire index 4)
     * @param to the destination device address ({@code PEN_PKT_DEST}, wire index 5)
     * @param from the source device address ({@code PEN_PKT_FROM}, wire index 6)
     * @param cmd the command byte ({@code PEN_PKT_CMD}, wire index 7)
     * @param payload the data bytes
     * @return a Pentair {@link BusFrame}
     */
    public static BusFrame pentair(int subType, int to, int from, int cmd, byte[] payload) {
        return new BusFrame(BusProtocol.PENTAIR, to, cmd, payload, from, subType);
    }

    /**
     * @return the number of payload bytes
     */
    public int payloadLength() {
        return payload.length;
    }

    /**
     * Returns one payload byte as an unsigned value.
     *
     * @param payloadIndex the index into the payload
     * @return the byte at {@code payloadIndex} in the range {@code 0..255}
     */
    public int byteAt(int payloadIndex) {
        return payload[payloadIndex] & 0xFF;
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof BusFrame other)) {
            return false;
        }
        return protocol == other.protocol && destination == other.destination && command == other.command
                && source == other.source && subType == other.subType && Arrays.equals(payload, other.payload);
    }

    @Override
    public int hashCode() {
        int result = protocol.hashCode();
        result = 31 * result + destination;
        result = 31 * result + command;
        result = 31 * result + source;
        result = 31 * result + subType;
        result = 31 * result + Arrays.hashCode(payload);
        return result;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("BusFrame[").append(protocol);
        if (subType != NO_SUBTYPE) {
            sb.append(", subType=0x").append(String.format("%02x", subType & 0xFF));
        }
        if (source != NO_SOURCE) {
            sb.append(", from=0x").append(String.format("%02x", source & 0xFF));
        }
        sb.append(", to=0x").append(String.format("%02x", destination & 0xFF));
        sb.append(", cmd=0x").append(String.format("%02x", command & 0xFF));
        sb.append(", payload=");
        for (int i = 0; i < payload.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(String.format("%02x", payload[i] & 0xFF));
        }
        sb.append(']');
        return sb.toString();
    }
}
