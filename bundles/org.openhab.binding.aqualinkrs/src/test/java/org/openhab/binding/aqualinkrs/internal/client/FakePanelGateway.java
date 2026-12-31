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
package org.openhab.binding.aqualinkrs.internal.client;

import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelGateway;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * A controllable test double for {@link PanelGateway}: it records the last dispatched intent and the sink it was
 * started
 * with, and returns a future the test can complete or fail on demand.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class FakePanelGateway implements PanelGateway {

    private @Nullable PanelUpdateSink sink;
    private @Nullable GatewayIntent lastIntent;
    private @Nullable CompletableFuture<@Nullable Void> pending;
    private int dispatchCount;
    private boolean closed;

    @Override
    public void start(PanelUpdateSink sink) {
        this.sink = sink;
    }

    @Override
    public CompletableFuture<@Nullable Void> dispatch(GatewayIntent intent) {
        this.lastIntent = intent;
        this.dispatchCount++;
        CompletableFuture<@Nullable Void> future = new CompletableFuture<>();
        this.pending = future;
        return future;
    }

    @Override
    public void close() {
        this.closed = true;
    }

    /**
     * @return the sink the controller registered, which the test drives to feed decoded updates.
     */
    public PanelUpdateSink sink() {
        PanelUpdateSink s = sink;
        if (s == null) {
            throw new IllegalStateException("Gateway not started");
        }
        return s;
    }

    /**
     * @return the most recently dispatched intent, or {@code null} if none.
     */
    public @Nullable GatewayIntent lastIntent() {
        return lastIntent;
    }

    /**
     * @return the number of dispatch calls received.
     */
    public int dispatchCount() {
        return dispatchCount;
    }

    /**
     * @return whether {@link #close()} has been called.
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Completes the pending dispatch future successfully.
     */
    public void completePending() {
        CompletableFuture<@Nullable Void> p = pending;
        if (p != null) {
            p.complete(null);
        }
    }

    /**
     * Fails the pending dispatch future.
     *
     * @param error the failure to propagate
     */
    public void failPending(Throwable error) {
        CompletableFuture<@Nullable Void> p = pending;
        if (p != null) {
            p.completeExceptionally(error);
        }
    }
}
