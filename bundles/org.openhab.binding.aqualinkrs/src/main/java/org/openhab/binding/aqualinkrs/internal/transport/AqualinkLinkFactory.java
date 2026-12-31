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

import java.io.IOException;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.transport.LinkSettings;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485LinkFactory;
import org.openhab.core.io.transport.serial.SerialPortManager;

/**
 * A {@link Rs485LinkFactory} that chooses a transport from the connection URI: a {@code tcp://} or {@code socket://}
 * URI
 * yields a {@link TcpLink}, anything else is treated as a serial device path and yields a {@link SerialLink} opened
 * through the injected {@link SerialPortManager}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class AqualinkLinkFactory implements Rs485LinkFactory {

    private final SerialPortManager serialPortManager;
    private final String owner;

    /**
     * @param serialPortManager the manager used to open serial links
     * @param owner an owner identifier (typically the thing UID) used when claiming a serial port
     */
    public AqualinkLinkFactory(SerialPortManager serialPortManager, String owner) {
        this.serialPortManager = serialPortManager;
        this.owner = owner;
    }

    /**
     * @param connection the connection string
     * @return {@code true} if the connection string designates a TCP (serial-over-tcp) endpoint.
     */
    public static boolean isTcp(String connection) {
        String lower = connection.toLowerCase(Locale.ROOT).trim();
        return lower.startsWith("tcp://") || lower.startsWith("socket://");
    }

    @Override
    public Rs485Link open(LinkSettings settings) throws IOException {
        if (isTcp(settings.uri())) {
            return new TcpLink(settings);
        }
        return new SerialLink(serialPortManager, owner, settings);
    }
}
