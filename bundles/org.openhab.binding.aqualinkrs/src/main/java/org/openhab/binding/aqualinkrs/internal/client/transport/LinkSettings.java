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
package org.openhab.binding.aqualinkrs.internal.client.transport;

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Serial-line settings for opening an {@link Rs485Link}.
 *
 * @param uri the link URI (e.g. a serial device path or {@code tcp://host:port})
 * @param baud the baud rate
 * @param dataBits the number of data bits
 * @param parity the parity ('N', 'E', or 'O')
 * @param stopBits the number of stop bits
 * @param readTimeout the read (quiet-bus) timeout
 * @param frameDelay the inter-frame delay applied before writes
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record LinkSettings(String uri, int baud, int dataBits, char parity, int stopBits, Duration readTimeout,
        Duration frameDelay) {

    /**
     * @param uri the link URI
     * @return default settings for the panel bus: 9600 8N1, 1s read timeout, no frame delay.
     */
    public static LinkSettings defaults(String uri) {
        return new LinkSettings(uri, 9600, 8, 'N', 1, Duration.ofSeconds(1), Duration.ZERO);
    }
}
