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
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A pair of cross-connected {@link Rs485Link}s for full round-trip tests: bytes written to one end can be read from the
 * other. Backed by thread-safe blocking queues.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class LoopbackLink implements Rs485Link {

    private final BlockingQueue<Byte> inbox;
    private final BlockingQueue<Byte> outbox;
    private volatile boolean open = true;
    private volatile Duration readTimeout = Duration.ofSeconds(1);

    private LoopbackLink(BlockingQueue<Byte> inbox, BlockingQueue<Byte> outbox) {
        this.inbox = inbox;
        this.outbox = outbox;
    }

    /**
     * @return a two-element array of cross-connected links; {@code [0]} reads what {@code [1]} writes and vice versa.
     */
    public static Rs485Link[] pair() {
        BlockingQueue<Byte> a = new LinkedBlockingQueue<>();
        BlockingQueue<Byte> b = new LinkedBlockingQueue<>();
        return new Rs485Link[] { new LoopbackLink(a, b), new LoopbackLink(b, a) };
    }

    @Override
    public int read(byte[] dst, int off, int len) {
        if (!open) {
            return -1;
        }
        try {
            Byte first = inbox.poll(readTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (first == null) {
                return 0; // quiet bus
            }
            int n = 0;
            dst[off + n++] = first;
            while (n < len) {
                Byte next = inbox.poll();
                if (next == null) {
                    break;
                }
                dst[off + n++] = next;
            }
            return n;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    @Override
    public void write(byte[] src, int off, int len) {
        for (int i = 0; i < len; i++) {
            outbox.add(src[off + i]);
        }
    }

    @Override
    public void setReadTimeout(Duration timeout) {
        this.readTimeout = timeout;
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public void close() {
        open = false;
    }
}
