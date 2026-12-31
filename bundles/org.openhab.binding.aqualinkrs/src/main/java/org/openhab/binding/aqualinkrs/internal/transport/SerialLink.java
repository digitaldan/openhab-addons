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
import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.transport.LinkSettings;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;
import org.openhab.core.io.transport.serial.PortInUseException;
import org.openhab.core.io.transport.serial.SerialPort;
import org.openhab.core.io.transport.serial.SerialPortIdentifier;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.io.transport.serial.UnsupportedCommOperationException;

/**
 * A {@link Rs485Link} backed by an openHAB serial port, configured for the panel bus (9600 8N1 by default). The read
 * timeout is realised by {@link SerialPort#enableReceiveTimeout(int)}; a read that returns no bytes within the timeout
 * is
 * translated into a quiet-bus {@code 0} return as required by {@link Rs485Link#read(byte[], int, int)}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class SerialLink implements Rs485Link {

    private final SerialPort serialPort;
    private final InputStream inputStream;
    private final OutputStream outputStream;
    private final long frameDelayNanos;
    private volatile boolean open = true;

    /**
     * Opens and configures the serial port described by {@code settings}.
     *
     * @param manager the openHAB serial port manager
     * @param owner an owner identifier (typically the thing UID) used when claiming the port
     * @param settings the link settings (device path in {@link LinkSettings#uri()}, line params and read timeout)
     * @throws IOException if the port is unknown, in use, or cannot be configured
     */
    public SerialLink(SerialPortManager manager, String owner, LinkSettings settings) throws IOException {
        SerialPortIdentifier portId = manager.getIdentifier(settings.uri());
        if (portId == null) {
            throw new IOException("Serial port '" + settings.uri() + "' is not known");
        }
        SerialPort port;
        try {
            port = portId.open(owner, 2000);
        } catch (PortInUseException e) {
            throw new IOException("Serial port '" + settings.uri() + "' is in use", e);
        }
        try {
            port.setSerialPortParams(settings.baud(), dataBits(settings.dataBits()), stopBits(settings.stopBits()),
                    parity(settings.parity()));
            port.enableReceiveTimeout((int) Math.max(1, settings.readTimeout().toMillis()));
            @Nullable
            InputStream in = port.getInputStream();
            @Nullable
            OutputStream out = port.getOutputStream();
            if (in == null || out == null) {
                port.close();
                throw new IOException("Serial port '" + settings.uri() + "' has no I/O streams");
            }
            this.serialPort = port;
            this.inputStream = in;
            this.outputStream = out;
            this.frameDelayNanos = Math.max(0, settings.frameDelay().toNanos());
        } catch (UnsupportedCommOperationException e) {
            port.close();
            throw new IOException("Unsupported serial parameters for '" + settings.uri() + "': " + e.getMessage(), e);
        }
    }

    @Override
    public int read(byte[] dst, int off, int len) throws IOException {
        // With a receive timeout configured, the underlying stream returns 0 (no bytes) on a quiet bus, which already
        // matches the Rs485Link quiet-bus contract.
        return inputStream.read(dst, off, len);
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
            serialPort.enableReceiveTimeout((int) Math.max(1, timeout.toMillis()));
        } catch (UnsupportedCommOperationException | IllegalArgumentException e) {
            // ignore: keep the previously configured timeout
        }
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public void close() {
        open = false;
        serialPort.close();
    }

    private static int dataBits(int bits) {
        return switch (bits) {
            case 5 -> SerialPort.DATABITS_5;
            case 6 -> SerialPort.DATABITS_6;
            case 7 -> SerialPort.DATABITS_7;
            default -> SerialPort.DATABITS_8;
        };
    }

    private static int stopBits(int bits) {
        return bits == 2 ? SerialPort.STOPBITS_2 : SerialPort.STOPBITS_1;
    }

    private static int parity(char p) {
        return switch (Character.toUpperCase(p)) {
            case 'E' -> SerialPort.PARITY_EVEN;
            case 'O' -> SerialPort.PARITY_ODD;
            case 'M' -> SerialPort.PARITY_MARK;
            case 'S' -> SerialPort.PARITY_SPACE;
            default -> SerialPort.PARITY_NONE;
        };
    }
}
