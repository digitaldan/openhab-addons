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
package org.openhab.binding.aqualinkrs.internal.client.spi;

import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The seam between the protocol/wire layer and the domain layer: a gateway that streams decoded panel updates into a
 * {@link PanelUpdateSink} and accepts {@link GatewayIntent}s to dispatch.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface PanelGateway extends AutoCloseable {

    /**
     * Starts the gateway, delivering updates to the given sink.
     *
     * @param sink the sink to receive updates
     */
    void start(PanelUpdateSink sink);

    /**
     * Dispatches a command intent to the panel.
     *
     * @param intent the intent to perform
     * @return a future completing when the intent has been accepted/applied
     */
    CompletableFuture<Void> dispatch(GatewayIntent intent);

    @Override
    void close();
}
