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

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.capability.CapabilityProfileFactory;
import org.openhab.binding.aqualinkrs.internal.client.command.Commands;
import org.openhab.binding.aqualinkrs.internal.client.device.ChemistryMonitor;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.equipment.DeviceReadFlag;
import org.openhab.binding.aqualinkrs.internal.client.equipment.EquipmentDecoderRegistry;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.iface.KeypadInterface;
import org.openhab.binding.aqualinkrs.internal.client.spi.RunMacroIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetChlorinatorOutputIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetPowerIntent;
import org.openhab.binding.aqualinkrs.internal.client.transport.LinkSettings;
import org.openhab.binding.aqualinkrs.internal.client.transport.RecordedLink;
import org.openhab.binding.aqualinkrs.internal.client.value.ChlorinatorStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;
import org.openhab.binding.aqualinkrs.internal.transport.TcpLink;

/**
 * Tests decoders, controller and gateway together, where each part works alone but the result can still get lost.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class PanelDecodeRegressionTest {

    private final FakePanelGateway gateway = new FakePanelGateway();
    private final DefaultPoolController controller = new DefaultPoolController(gateway, new CapabilityProfileFactory(),
            Runnable::run, Clock.systemUTC());
    private final EquipmentDecoderRegistry registry = EquipmentDecoderRegistry
            .withAll(EnumSet.allOf(DeviceReadFlag.class), TemperatureUnit.CELSIUS);

    @BeforeEach
    void start() {
        controller.start();
    }

    private void exchange(int address, int command, int[] poll, int replyCommand, int[] reply) {
        registry.onFrame(BusFrame.jandy(address, command, bytes(poll)), controller);
        registry.onFrame(BusFrame.jandy(0x00, replyCommand, bytes(reply)), controller);
    }

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    @Test
    void chlorinatorStatusReachesTheDeviceAndCommandsAreAccepted() {
        exchange(0x50, 0x11, new int[] { 50 }, 0x16, new int[] { 32, 0x02 });
        Chlorinator swg = controller.chlorinator().orElseThrow();
        assertEquals(ChlorinatorStatus.LOW_SALT, swg.status());
        assertEquals(50, swg.output().value());

        controller.submit(Commands.chlorinate(swg, 60));
        assertInstanceOf(SetChlorinatorOutputIntent.class, gateway.lastIntent());
    }

    @Test
    void feederReadingsReachTheChemistryDevice() {
        exchange(0x80, 0x01, new int[0], 0x21, new int[] { 0, 0, 0, 0, 0, 0, 74, 65 });
        ChemistryMonitor chem = controller.devicesOfType(ChemistryMonitor.class).iterator().next();
        assertEquals(7.4, chem.ph().orElseThrow().value(), 0.001);
        assertEquals(650, chem.orp().orElseThrow().millivolts());
    }

    @Test
    void heaterPingUsesThePanelUnit() {
        exchange(0x68, 0x0C, new int[] { 0x11, 28, 38, 26 }, 0x0D, new int[] { 0, 0, 0 });
        assertEquals(Temperature.celsius(28), controller.poolHeater().orElseThrow().setpoint().target());
        assertEquals(Temperature.celsius(26), controller.thermal().poolTemp());
    }

    @Test
    void namedCircuitsAreOnlyReportedWhenAsked() {
        // One record: status, three type bytes, label length, label.
        BusFrame aux = BusFrame.jandy(0x33, 0x72, bytes(0, 1, 0, 0, 0, 4, 'J', 'e', 't', 's'));
        IaqTouchInterface.eavesdropOnly(false, TemperatureUnit.FAHRENHEIT).onInboundFrame(aux, controller);
        assertTrue(controller.devices().isEmpty());
        IaqTouchInterface.eavesdropOnly(true, TemperatureUnit.FAHRENHEIT).onInboundFrame(aux, controller);
        assertEquals(1, controller.auxiliaryCircuits().size());
    }

    @Test
    void unsupportedCommandsPressNothing() {
        ClientFacade keypad = new ClientFacade(new RecordedLink(new byte[0]),
                ClientSettings.defaults(InterfaceKind.KEYPAD));
        ClientFacade oneTouch = new ClientFacade(new RecordedLink(new byte[0]),
                ClientSettings.defaults(InterfaceKind.THREE_BUTTON));
        try {
            // "Spa" is also the name of a keypad key.
            assertFails(keypad.dispatch(new RunMacroIntent(new DeviceId("Spa"))));
            assertFails(oneTouch.dispatch(new SetPowerIntent(new DeviceId("Aux1"), true)));
        } finally {
            keypad.close();
            oneTouch.close();
        }
    }

    private static void assertFails(CompletableFuture<?> future) {
        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
    }

    @Test
    @Timeout(10)
    void cleanTcpCloseTriggersReconnect() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                TcpLink link = new TcpLink(LinkSettings.defaults("tcp://127.0.0.1:" + server.getLocalPort()));
                Socket peer = server.accept()) {
            CountDownLatch reopened = new CountDownLatch(1);
            BusEngine engine = new BusEngine(link, new KeypadInterface(0x0a), registry, controller, () -> {
                reopened.countDown();
                throw new IOException("still down");
            }, Duration.ofMillis(10));
            engine.start();
            try {
                peer.close();
                assertTrue(reopened.await(5, TimeUnit.SECONDS));
            } finally {
                engine.stop();
            }
        }
    }
}
