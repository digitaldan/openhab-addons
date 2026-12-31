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

import java.io.IOException;
import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A bidirectional, byte-oriented RS485 link to the panel.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface Rs485Link extends AutoCloseable {

    /**
     * Reads up to {@code len} bytes into {@code dst}, blocking up to the configured read timeout.
     *
     * @param dst the destination buffer
     * @param off the offset into {@code dst}
     * @param len the maximum number of bytes to read
     * @return the number of bytes read, {@code 0} on a quiet-bus timeout, or {@code -1} at end of stream
     * @throws IOException on a link error
     */
    int read(byte[] dst, int off, int len) throws IOException;

    /**
     * Writes {@code len} bytes from {@code src} to the link.
     *
     * @param src the source buffer
     * @param off the offset into {@code src}
     * @param len the number of bytes to write
     * @throws IOException on a link error
     */
    void write(byte[] src, int off, int len) throws IOException;

    /**
     * Sets the maximum time a {@link #read(byte[], int, int)} call will block before returning a quiet-bus timeout.
     *
     * @param timeout the read timeout
     */
    void setReadTimeout(Duration timeout);

    /**
     * @return {@code true} while the link is open.
     */
    boolean isOpen();

    @Override
    void close();
}
