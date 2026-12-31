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
package org.openhab.binding.aqualinkrs.internal.client.equipment;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * Test {@link PanelUpdateSink} that records every device update it receives.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class CollectingSink implements PanelUpdateSink {

    final List<DecodedDeviceUpdate> deviceUpdates = new ArrayList<>();
    final List<DecodedSystemUpdate> systemUpdates = new ArrayList<>();

    @Override
    public void onDescriptorDiscovered(PanelDescriptor descriptor) {
    }

    @Override
    public void onDeviceUpdate(DecodedDeviceUpdate update) {
        deviceUpdates.add(update);
    }

    @Override
    public void onSystemUpdate(DecodedSystemUpdate update) {
        systemUpdates.add(update);
    }

    @Override
    public void onConnectionState(GatewayConnectionState state) {
    }

    DecodedDeviceUpdate last() {
        return deviceUpdates.get(deviceUpdates.size() - 1);
    }
}
