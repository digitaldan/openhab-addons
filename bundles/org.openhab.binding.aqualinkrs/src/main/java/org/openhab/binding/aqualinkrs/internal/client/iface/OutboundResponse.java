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
package org.openhab.binding.aqualinkrs.internal.client.iface;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The response a {@link ControlInterface} computes for an inbound frame.
 * <p>
 * Most interfaces reply with an {@link Ack} (an ack-type byte plus a command/key to echo); a {@link FullCommand}
 * carries
 * pre-encoded frame bytes for the cases AqualinkD answers with {@code send_jandy_command} rather than an extended ack
 * (e.g. RS Serial Adapter and some control-ready replies); {@link Silent} means send nothing.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public sealed interface OutboundResponse
        permits OutboundResponse.Ack, OutboundResponse.FullCommand, OutboundResponse.Silent {

    /**
     * An extended ack carrying an ack-type byte and a command/key to echo, mirroring {@code send_extended_ack}.
     *
     * @param ackTypeByte the ack-type byte
     * @param command the command/key code to echo
     */
    record Ack(int ackTypeByte, int command) implements OutboundResponse {
    }

    /**
     * A fully pre-encoded frame to write verbatim, mirroring {@code send_jandy_command}.
     *
     * @param frameBytes the on-wire frame bytes
     */
    record FullCommand(byte[] frameBytes) implements OutboundResponse {
    }

    /**
     * No reply should be sent for this frame.
     */
    record Silent() implements OutboundResponse {
    }
}
