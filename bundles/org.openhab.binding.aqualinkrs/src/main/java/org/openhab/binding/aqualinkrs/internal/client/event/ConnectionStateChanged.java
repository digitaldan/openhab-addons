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

import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Emitted when the client's connection to the panel changes phase (connecting, connected, error, disconnected).
 *
 * @param timestamp the instant of the change
 * @param phase the new connection phase
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record ConnectionStateChanged(Instant timestamp, ConnectionPhase phase) implements PanelEvent {

    /**
     * Convenience constructor for the common online/offline case: {@code true} maps to
     * {@link ConnectionPhase#CONNECTED}, {@code false} to {@link ConnectionPhase#DISCONNECTED}.
     *
     * @param timestamp the instant of the change
     * @param online {@code true} if now connected
     */
    public ConnectionStateChanged(Instant timestamp, boolean online) {
        this(timestamp, online ? ConnectionPhase.CONNECTED : ConnectionPhase.DISCONNECTED);
    }

    /**
     * @return {@code true} when the connection is established ({@link ConnectionPhase#CONNECTED}).
     */
    public boolean online() {
        return phase == ConnectionPhase.CONNECTED;
    }
}
