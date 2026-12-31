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

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.transport.LinkSettings;

/**
 * Tests that {@link TcpLink} honours the configured {@link LinkSettings#frameDelay()} before a write, and that the
 * default (zero) delay does not add latency.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class TcpLinkTest {

    @Test
    @Timeout(10)
    void appliesConfiguredFrameDelayBeforeWrite() throws Exception {
        Duration delay = Duration.ofMillis(120);
        long elapsed = measureWriteLatency(delay);
        // Allow generous slack for scheduling jitter, but require clearly more than the no-delay baseline.
        assertTrue(elapsed >= 80,
                "expected the write to be delayed by ~" + delay.toMillis() + "ms but took " + elapsed + "ms");
    }

    @Test
    @Timeout(10)
    void defaultZeroDelayDoesNotStall() throws Exception {
        long elapsed = measureWriteLatency(Duration.ZERO);
        assertTrue(elapsed < 80, "expected an immediate write with no frame delay but took " + elapsed + "ms");
    }

    private long measureWriteLatency(Duration frameDelay) throws IOException, InterruptedException {
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            LinkSettings settings = new LinkSettings("tcp://127.0.0.1:" + port, 9600, 8, 'N', 1, Duration.ofSeconds(1),
                    frameDelay);
            try (TcpLink link = new TcpLink(settings); Socket accepted = server.accept()) {
                // Drain the accepted socket in the background so the write never blocks on a full buffer.
                Thread drain = new Thread(() -> {
                    try {
                        InputStream in = accepted.getInputStream();
                        byte[] buf = new byte[16];
                        while (in.read(buf) >= 0) {
                            // discard
                        }
                    } catch (IOException ignored) {
                        // socket closed
                    }
                });
                drain.setDaemon(true);
                drain.start();

                byte[] payload = new byte[] { 0x10, 0x02, 0x00, 0x01 };
                long start = System.nanoTime();
                link.write(payload, 0, payload.length);
                long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;
                drain.join(1000);
                return elapsedMillis;
            }
        }
    }
}
