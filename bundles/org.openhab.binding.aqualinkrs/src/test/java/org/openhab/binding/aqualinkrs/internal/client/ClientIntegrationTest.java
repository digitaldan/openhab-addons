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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.command.Commands;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.device.FilterPump;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadKeys;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.transport.LoopbackLink;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * End-to-end integration test wiring the real {@link ClientFacade} + {@link BusEngine} + {@link DefaultPoolController}
 * against a {@link SimulatedAllButtonPanel} on the other end of a {@link LoopbackLink} pair.
 * <p>
 * It asserts the full happy path: the controller comes online from real bus traffic, decoded temperatures populate the
 * domain model (pool temp 80 F from a simulated MSG frame), and a {@code SetPower} command lowers to the expected
 * AllButton keypress bytes observed on the panel side.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class ClientIntegrationTest {

    private static final List<String> DISPLAY_LOOP = List.of("POOL TEMP 80F", "AIR TEMP 75F");
    private static final DeviceId PUMP_ID = new DeviceId("Filter_Pump");

    @Test
    @Timeout(20)
    void controllerComesOnlineAndTemperaturesPopulate() throws Exception {
        Rs485Link[] pair = LoopbackLink.pair();
        ClientFacade facade = new ClientFacade(pair[0], ClientSettings.defaults(InterfaceKind.KEYPAD));
        DefaultPoolController controller = new DefaultPoolController(facade);
        SimulatedAllButtonPanel panel = new SimulatedAllButtonPanel(pair[1], DISPLAY_LOOP);

        Thread panelThread = runPanel(panel, 200);
        try {
            controller.start();
            panelThread.start();

            waitUntil(controller::isOnline);
            assertTrue(controller.isOnline(), "controller should be online after real bus traffic");

            // Pool temp 80F should have been decoded from the simulated MSG frame.
            waitUntil(
                    () -> controller.thermal().poolTemp().isKnown() && controller.thermal().poolTemp().value() == 80.0);
            assertEquals(80.0, controller.thermal().poolTemp().value());
            assertEquals(TemperatureUnit.FAHRENHEIT, controller.thermal().poolTemp().unit());
        } finally {
            stop(panelThread, controller, pair);
        }
    }

    @Test
    @Timeout(20)
    void setPowerCommandIsObservedAsAKeypressOnThePanelSide() throws Exception {
        Rs485Link[] pair = LoopbackLink.pair();
        ClientFacade facade = new ClientFacade(pair[0], ClientSettings.defaults(InterfaceKind.KEYPAD));
        DefaultPoolController controller = new DefaultPoolController(facade);
        SimulatedAllButtonPanel panel = new SimulatedAllButtonPanel(pair[1], DISPLAY_LOOP);

        Thread panelThread = runPanel(panel, 3000);
        try {
            controller.start();
            panelThread.start();
            waitUntil(controller::isOnline);

            // The AllButton bus does not self-describe circuits, so seed the pump device through the controller (which
            // is itself the gateway's PanelUpdateSink), exactly as a decoder/discovery layer would in a real binding.
            controller.onDeviceUpdate(
                    DecodedDeviceUpdate.builder(PUMP_ID, DeviceKind.FILTER_PUMP).indicator(IndicatorState.OFF).build());
            waitUntil(() -> controller.findDevice(FilterPump.class, PUMP_ID).isPresent());
            FilterPump pump = controller.findDevice(FilterPump.class, PUMP_ID).orElseThrow();

            CompletableFuture<Boolean> result = controller.submit(Commands.turnOn(pump));
            assertTrue(result.get(5, TimeUnit.SECONDS), "turnOn should dispatch successfully");

            // The KEY_PUMP press must surface in a STATUS ack the panel reads back.
            waitUntil(() -> panel.pressedKeys().contains(KeypadKeys.PUMP));
            assertTrue(panel.pressedKeys().contains(KeypadKeys.PUMP),
                    "panel should observe KEY_PUMP (0x02); saw " + panel.pressedKeys());
        } finally {
            stop(panelThread, controller, pair);
        }
    }

    private Thread runPanel(SimulatedAllButtonPanel panel, int cycles) {
        Thread thread = new Thread(() -> {
            try {
                for (int i = 0; i < cycles; i++) {
                    panel.pump(1);
                    Thread.sleep(5);
                }
            } catch (Exception e) {
                // Link closed during teardown; ignore.
            }
        }, "simulated-panel");
        thread.setDaemon(true);
        return thread;
    }

    private void stop(Thread panelThread, DefaultPoolController controller, Rs485Link[] pair) throws Exception {
        controller.close();
        pair[1].close();
        panelThread.interrupt();
        panelThread.join(TimeUnit.SECONDS.toMillis(3));
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not met within timeout");
            }
            Thread.sleep(5);
        }
    }
}
