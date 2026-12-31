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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Callback sink the gateway pushes decoded updates into. Implemented by the domain layer.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface PanelUpdateSink {

    /**
     * Called when the panel descriptor has been (re)discovered.
     *
     * @param descriptor the discovered descriptor
     */
    void onDescriptorDiscovered(PanelDescriptor descriptor);

    /**
     * Called with a sparse update for a single device.
     *
     * @param update the device update
     */
    void onDeviceUpdate(DecodedDeviceUpdate update);

    /**
     * Called with a sparse system-level update.
     *
     * @param update the system update
     */
    void onSystemUpdate(DecodedSystemUpdate update);

    /**
     * Called when the gateway connection state changes.
     *
     * @param state the new connection state
     */
    void onConnectionState(GatewayConnectionState state);
}
