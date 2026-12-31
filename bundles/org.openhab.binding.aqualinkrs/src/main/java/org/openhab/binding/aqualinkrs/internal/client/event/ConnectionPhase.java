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
package org.openhab.binding.aqualinkrs.internal.client.event;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The lifecycle phase of the client's connection to the panel, reported on every {@link ConnectionStateChanged} event.
 * <p>
 * This is the domain-facing projection of the gateway's internal connection state: a consumer (e.g. the openHAB bridge
 * handler) maps it to a user-visible status without depending on the protocol/SPI layer.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum ConnectionPhase {

    /** Opening or re-opening the link and waiting for the first decoded panel frame. */
    CONNECTING,

    /** A panel frame has been decoded; the client is online and exchanging traffic. */
    CONNECTED,

    /** A link error occurred; the client is offline and (if reconnect is enabled) backing off to retry. */
    ERROR,

    /** The link is closed and no reconnect will be attempted; the client is offline. */
    DISCONNECTED
}
