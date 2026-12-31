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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.transport.LinkSettings;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;

/**
 * A {@link Rs485Link} backed by a TCP socket to a serial-over-tcp gateway (e.g. {@code tcp://host:port}). A read
 * timeout
 * is realised by {@link Socket#setSoTimeout(int)}: a {@link SocketTimeoutException} is translated into a quiet-bus
 * {@code 0} return.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class TcpLink implements Rs485Link {

    private final Socket socket;
    private final InputStream inputStream;
    private final OutputStream outputStream;
    private final long frameDelayNanos;

    /**
     * Opens a socket to the host/port parsed from the given URI, using the URI, read timeout and frame delay carried by
     * {@code settings}.
     *
     * @param settings the link settings (a {@code tcp://host:port} or {@code socket://host:port} URI, read timeout and
     *            inter-frame write delay)
     * @throws IOException if the socket cannot be opened or the URI is malformed
     */
    public TcpLink(LinkSettings settings) throws IOException {
        String uri = settings.uri();
        URI parsed = URI.create(uri);
        String host = parsed.getHost();
        int port = parsed.getPort();
        if (host == null || port < 0) {
            throw new IOException("Invalid tcp connection URI '" + uri + "', expected tcp://host:port");
        }
        Socket newSocket = new Socket();
        try {
            newSocket.connect(new InetSocketAddress(host, port), 5000);
            newSocket.setTcpNoDelay(true);
            newSocket.setSoTimeout((int) Math.max(1, settings.readTimeout().toMillis()));
            this.inputStream = newSocket.getInputStream();
            this.outputStream = newSocket.getOutputStream();
        } catch (IOException e) {
            newSocket.close();
            throw e;
        }
        this.socket = newSocket;
        this.frameDelayNanos = Math.max(0, settings.frameDelay().toNanos());
    }

    @Override
    public int read(byte[] dst, int off, int len) throws IOException {
        try {
            return inputStream.read(dst, off, len);
        } catch (SocketTimeoutException e) {
            return 0;
        }
    }

    @Override
    public void write(byte[] src, int off, int len) throws IOException {
        // The panel master expects a short quiet gap before our ack/reply. When a frame delay is configured, park
        // briefly before writing; LockSupport.parkNanos keeps the spin off the wait without the overhead/clamping of
        // Thread.sleep, and the default (0) skips the park entirely so ack latency stays tight.
        if (frameDelayNanos > 0) {
            LockSupport.parkNanos(frameDelayNanos);
        }
        outputStream.write(src, off, len);
        outputStream.flush();
    }

    @Override
    public void setReadTimeout(Duration timeout) {
        try {
            socket.setSoTimeout((int) Math.max(1, timeout.toMillis()));
        } catch (IOException e) {
            // ignore: the socket may already be closed
        }
    }

    @Override
    public boolean isOpen() {
        return socket.isConnected() && !socket.isClosed();
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            // ignore
        }
    }
}
