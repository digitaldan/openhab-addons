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
package org.openhab.binding.aqualinkrs.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests how auxiliary circuits and pumps map to channel groups.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class AqualinkRSPanelHandlerTest {

    private static final DeviceId AUX4 = new DeviceId("Aux4");

    @Test
    void keypadAuxKeepsItsOwnNumber() {
        assertEquals("aux4", AqualinkRSPanelHandler.auxGroupFromOrder(List.of(AUX4), AUX4));
    }

    @Test
    void namedAuxTakesTheFirstFreeSlots() {
        DeviceId aux1 = new DeviceId("Aux1");
        DeviceId feeder = new DeviceId("Chem Feed");
        DeviceId light = new DeviceId("Pool Light");
        List<DeviceId> ordered = List.of(aux1, feeder, light);
        assertEquals("aux1", AqualinkRSPanelHandler.auxGroupFromOrder(ordered, aux1));
        assertEquals("aux2", AqualinkRSPanelHandler.auxGroupFromOrder(ordered, feeder));
        assertEquals("aux3", AqualinkRSPanelHandler.auxGroupFromOrder(ordered, light));
    }

    @Test
    void busPumpKeepsItsOwnNumber() {
        DeviceId booster = new DeviceId("Booster Pump");
        DeviceId pump1 = new DeviceId("pump1");
        DeviceId pump2 = new DeviceId("pump2");
        assertEquals("pump2", AqualinkRSPanelHandler.pumpGroupFromOrder(List.of(pump2), pump2));

        List<DeviceId> ordered = List.of(booster, pump1, pump2);
        assertEquals("pump1", AqualinkRSPanelHandler.pumpGroupFromOrder(ordered, pump1));
        assertEquals("pump2", AqualinkRSPanelHandler.pumpGroupFromOrder(ordered, pump2));
        assertEquals("pump3", AqualinkRSPanelHandler.pumpGroupFromOrder(ordered, booster));
    }

    @Test
    void pumpBeyondTheLastSlotHasNoGroup() {
        List<DeviceId> ordered = List.of(new DeviceId("A Pump"), new DeviceId("pump1"), new DeviceId("pump2"),
                new DeviceId("pump3"), new DeviceId("pump4"));
        assertEquals("", AqualinkRSPanelHandler.pumpGroupFromOrder(ordered, ordered.get(0)));
    }

    @Test
    void laterScenesDoNotMoveEarlierOnes() {
        DeviceId pool = new DeviceId("Pool Mode");
        DeviceId clean = new DeviceId("Clean Mode");
        assertEquals("scene1",
                AqualinkRSPanelHandler.groupFromOrder(DeviceKind.VIRTUAL_BUTTON, List.of(pool, clean), pool));
        assertEquals("scene2",
                AqualinkRSPanelHandler.groupFromOrder(DeviceKind.VIRTUAL_BUTTON, List.of(pool, clean), clean));
    }

    @Test
    @Timeout(20)
    void retriesWhenTheFirstConnectFails() throws IOException {
        int port;
        try (ServerSocket unused = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = unused.getLocalPort();
        }
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        AqualinkRSPanelHandler handler = handler(port, callback);
        handler.initialize();
        try {
            verify(callback, timeout(5000).atLeastOnce()).statusUpdated(any(),
                    argThat(status -> status.getStatus() == ThingStatus.OFFLINE));
            try (ServerSocket server = new ServerSocket()) {
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
                server.setSoTimeout(5000);
                server.accept().close();
            }
        } finally {
            handler.dispose();
        }
    }

    @Test
    @Timeout(20)
    void disposeWhileConnectingLeavesNoConnection() throws Exception {
        for (int i = 0; i < 20; i++) {
            try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                AqualinkRSPanelHandler handler = handler(server.getLocalPort(), mock(ThingHandlerCallback.class));
                handler.initialize();
                Thread.sleep(i % 5);
                handler.dispose();
                server.setSoTimeout(200);
                try (Socket accepted = server.accept()) {
                    accepted.setSoTimeout(3000);
                    assertEquals(-1, accepted.getInputStream().read());
                } catch (java.net.SocketTimeoutException e) {
                    // Disposed before it connected. A read timeout must still fail the test.
                    assertEquals("Accept timed out", e.getMessage());
                }
            }
        }
    }

    private static AqualinkRSPanelHandler handler(int port, ThingHandlerCallback callback) {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID("aqualinkrs", "panel", "test"));
        when(bridge.getProperties()).thenReturn(Map.of());
        when(bridge.getConfiguration()).thenReturn(new Configuration(Map.of("connection", "tcp://127.0.0.1:" + port)));
        AqualinkRSPanelHandler handler = new AqualinkRSPanelHandler(bridge, mock(SerialPortManager.class),
                Duration.ofMillis(200));
        handler.setCallback(callback);
        return handler;
    }
}
