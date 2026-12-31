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
package org.openhab.binding.aqualinkrs.internal.client.tools;

import java.io.IOException;
import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;

import com.fazecast.jSerialComm.SerialPort;

/**
 * A {@link Rs485Link} over a directly attached serial port, backed by jSerialComm (a test-scoped dependency). Used only
 * by the standalone {@link AqualinkCli}; the binding itself opens serial ports through openHAB's serial transport.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class SerialPortLink implements Rs485Link {

    private final SerialPort port;

    public SerialPortLink(String device) throws IOException {
        port = SerialPort.getCommPort(device);
        port.setComPortParameters(9600, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
        port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 1000, 0);
        if (!port.openPort()) {
            throw new IOException("Could not open serial port " + device);
        }
    }

    @Override
    public int read(byte[] dst, int off, int len) throws IOException {
        // jSerialComm reads into the start of a buffer, so read into a slice then copy when off != 0.
        if (off == 0) {
            int n = port.readBytes(dst, len);
            return n < 0 ? -1 : n;
        }
        byte[] tmp = new byte[len];
        int n = port.readBytes(tmp, len);
        if (n < 0) {
            return -1;
        }
        System.arraycopy(tmp, 0, dst, off, n);
        return n;
    }

    @Override
    public void write(byte[] src, int off, int len) throws IOException {
        byte[] buf = src;
        if (off != 0 || len != src.length) {
            buf = new byte[len];
            System.arraycopy(src, off, buf, 0, len);
        }
        int written = port.writeBytes(buf, len);
        if (written < 0) {
            throw new IOException("Serial write failed");
        }
    }

    @Override
    public void setReadTimeout(Duration timeout) {
        port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, (int) Math.max(1, timeout.toMillis()), 0);
    }

    @Override
    public boolean isOpen() {
        return port.isOpen();
    }

    @Override
    public void close() {
        port.closePort();
    }
}
