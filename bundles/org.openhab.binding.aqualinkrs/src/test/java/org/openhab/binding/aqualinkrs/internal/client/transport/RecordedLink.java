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

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A test {@link Rs485Link} that serves a fixed sequence of inbound bytes on {@link #read} and captures every outbound
 * byte from {@link #write}.
 * <p>
 * Once the supplied inbound bytes are exhausted, {@link #read} returns {@code 0} to simulate a quiet bus.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class RecordedLink implements Rs485Link {

    private final byte[] inbound;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private int readPos = 0;
    private boolean open = true;
    private Duration readTimeout = Duration.ofSeconds(1);

    /**
     * @param inbound the inbound bytes to serve on read
     */
    public RecordedLink(byte[] inbound) {
        this.inbound = inbound.clone();
    }

    /**
     * @param frames a list of inbound frames; concatenated in order
     */
    public RecordedLink(List<byte[]> frames) {
        this(concat(frames));
    }

    private static byte[] concat(List<byte[]> frames) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] f : new ArrayList<>(frames)) {
            b.write(f, 0, f.length);
        }
        return b.toByteArray();
    }

    @Override
    public int read(byte[] dst, int off, int len) {
        if (!open) {
            return -1;
        }
        int available = inbound.length - readPos;
        if (available <= 0) {
            return 0; // quiet bus
        }
        int n = Math.min(len, available);
        System.arraycopy(inbound, readPos, dst, off, n);
        readPos += n;
        return n;
    }

    @Override
    public void write(byte[] src, int off, int len) {
        out.write(src, off, len);
    }

    @Override
    public void setReadTimeout(Duration timeout) {
        this.readTimeout = timeout;
    }

    /**
     * @return the configured read timeout.
     */
    public Duration readTimeout() {
        return readTimeout;
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public void close() {
        open = false;
    }

    /**
     * @return a copy of all bytes written to this link so far.
     */
    public byte[] written() {
        return out.toByteArray();
    }
}
