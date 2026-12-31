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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.capability.CapabilityProfileFactory;
import org.openhab.binding.aqualinkrs.internal.client.capability.EquipmentTopology;
import org.openhab.binding.aqualinkrs.internal.client.capability.PanelFeature;
import org.openhab.binding.aqualinkrs.internal.client.capability.PanelSize;
import org.openhab.binding.aqualinkrs.internal.client.command.Commands;
import org.openhab.binding.aqualinkrs.internal.client.command.PanelCommand;
import org.openhab.binding.aqualinkrs.internal.client.command.exception.CapabilityNotPresentException;
import org.openhab.binding.aqualinkrs.internal.client.command.exception.OutOfRangeException;
import org.openhab.binding.aqualinkrs.internal.client.device.AuxiliaryCircuit;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.device.FilterPump;
import org.openhab.binding.aqualinkrs.internal.client.device.PoolHeater;
import org.openhab.binding.aqualinkrs.internal.client.device.SpaHeater;
import org.openhab.binding.aqualinkrs.internal.client.device.VirtualButton;
import org.openhab.binding.aqualinkrs.internal.client.event.ConnectionStateChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.DeviceStateChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelEvent;
import org.openhab.binding.aqualinkrs.internal.client.event.Registration;
import org.openhab.binding.aqualinkrs.internal.client.event.StateField;
import org.openhab.binding.aqualinkrs.internal.client.event.SystemStatusChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.ThermalChanged;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.RunMacroIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetChlorinatorOutputIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetPowerIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetSetpointIntent;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Behavioural tests for {@link DefaultPoolController} driven through a {@link FakePanelGateway}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class DefaultPoolControllerTest {

    private static final DeviceId PUMP_ID = new DeviceId("PUMP");
    private static final DeviceId AUX_ID = new DeviceId("AUX1");
    private static final DeviceId HEATER_ID = new DeviceId("POOLHEAT");
    private static final DeviceId CHLOR_ID = new DeviceId("CHLOR");
    private static final Instant NOW = Instant.parse("2026-06-22T12:00:00Z");

    // Synchronous executor so events are delivered inline and assertions are deterministic.
    private static final Executor INLINE = Runnable::run;

    private final FakePanelGateway gateway = new FakePanelGateway();
    private final List<PanelEvent> events = new CopyOnWriteArrayList<>();

    private @Nullable DefaultPoolController controller;

    @BeforeEach
    public void setUp() {
        DefaultPoolController c = new DefaultPoolController(gateway, new CapabilityProfileFactory(), INLINE,
                Clock.fixed(NOW, ZoneOffset.UTC));
        c.addListener(events::add);
        c.start();
        this.controller = c;
    }

    private DefaultPoolController controller() {
        DefaultPoolController c = controller;
        if (c == null) {
            throw new IllegalStateException("not initialised");
        }
        return c;
    }

    private void discoverRichPanel() {
        // Revision 'T' advertises chlorinator, color lights, VSP, etc.
        gateway.sink().onDescriptorDiscovered(
                new PanelDescriptor(PanelSize.RS8, EquipmentTopology.COMBO, "T.2", "B0029222", false, Set.of()));
    }

    @Test
    public void descriptorBuildsCapabilityProfile() {
        discoverRichPanel();
        assertEquals(PanelSize.RS8, controller().model().size());
        assertTrue(controller().capabilities().supports(PanelFeature.SALT_CHLORINATOR));
        assertTrue(controller().capabilities().canSetVariableSpeed());
    }

    @Test
    public void deviceCreatedAndStateApplied() {
        discoverRichPanel();
        gateway.sink()
                .onDeviceUpdate(DecodedDeviceUpdate
                        .builder(PUMP_ID, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.FILTER_PUMP)
                        .indicator(IndicatorState.ON).label("Filter Pump").build());

        Device device = controller().device(PUMP_ID).orElseThrow();
        assertInstanceOf(FilterPump.class, device);
        assertEquals(IndicatorState.ON, ((FilterPump) device).indicator());
        assertEquals("Filter Pump", device.label());

        DeviceStateChanged event = lastOf(DeviceStateChanged.class);
        assertEquals(PUMP_ID, event.deviceId());
        assertTrue(event.changedFields().contains(StateField.INDICATOR));
        assertTrue(event.changedFields().contains(StateField.POWER));
    }

    @Test
    public void noEventWhenNothingChanges() {
        discoverRichPanel();
        DecodedDeviceUpdate on = DecodedDeviceUpdate
                .builder(PUMP_ID, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.FILTER_PUMP)
                .indicator(IndicatorState.ON).build();
        gateway.sink().onDeviceUpdate(on);
        int afterFirst = countOf(DeviceStateChanged.class);

        // Identical update -> no new event.
        gateway.sink().onDeviceUpdate(on);
        assertEquals(afterFirst, countOf(DeviceStateChanged.class));
    }

    @Test
    public void systemUpdateEmitsThermalAndStatus() {
        discoverRichPanel();
        gateway.sink().onSystemUpdate(DecodedSystemUpdate.builder().poolTemp(Temperature.fahrenheit(82))
                .airTemp(Temperature.fahrenheit(70)).unit(TemperatureUnit.FAHRENHEIT).serviceMode(true).build());

        ThermalChanged thermal = lastOf(ThermalChanged.class);
        assertEquals(82.0, thermal.thermal().poolTemp().value());

        SystemStatusChanged status = lastOf(SystemStatusChanged.class);
        assertTrue(status.status().serviceMode());
        assertTrue(controller().systemStatus().serviceMode());
    }

    @Test
    public void connectionStateChangeEmitsEvent() {
        gateway.sink().onConnectionState(GatewayConnectionState.CONNECTED);
        assertTrue(controller().isOnline());
        assertTrue(lastOf(ConnectionStateChanged.class).online());
    }

    @Test
    public void submitSetpointLowersToIntentAndCompletes() throws Exception {
        discoverRichPanel();
        gateway.sink().onDeviceUpdate(DecodedDeviceUpdate
                .builder(HEATER_ID, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.POOL_HEATER)
                .setpoint(Temperature.fahrenheit(80)).build());

        PoolHeater heater = controller().findDevice(PoolHeater.class, HEATER_ID).orElseThrow();
        Temperature target = Temperature.fahrenheit(90);
        CompletableFuture<Temperature> future = controller().submit(Commands.setpoint(heater, target));

        assertInstanceOf(SetSetpointIntent.class, gateway.lastIntent());
        SetSetpointIntent intent = (SetSetpointIntent) gateway.lastIntent();
        assertEquals(HEATER_ID, intent.target());
        assertEquals(target, intent.value());

        assertFalse(future.isDone());
        gateway.completePending();
        assertEquals(target, future.get(1, TimeUnit.SECONDS));
    }

    @Test
    public void submitPowerCarriesDeviceAndState() throws Exception {
        discoverRichPanel();
        gateway.sink().onDeviceUpdate(DecodedDeviceUpdate
                .builder(AUX_ID, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.AUXILIARY).build());
        AuxiliaryCircuit aux = controller().findDevice(AuxiliaryCircuit.class, AUX_ID).orElseThrow();

        CompletableFuture<Boolean> future = controller().submit(Commands.turnOn(aux));
        assertInstanceOf(SetPowerIntent.class, gateway.lastIntent());
        SetPowerIntent intent = (SetPowerIntent) gateway.lastIntent();
        assertEquals(AUX_ID, intent.target());
        assertTrue(intent.on());

        gateway.completePending();
        assertTrue(future.get(1, TimeUnit.SECONDS));
    }

    @Test
    public void submitPowerOnSceneLowersToRunMacro() throws Exception {
        discoverRichPanel();
        DeviceId sceneId = new DeviceId("Clean Mode");
        gateway.sink().onDeviceUpdate(DecodedDeviceUpdate
                .builder(sceneId, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.VIRTUAL_BUTTON)
                .label("Clean Mode").build());
        VirtualButton scene = controller().findDevice(VirtualButton.class, sceneId).orElseThrow();

        // A scene is switchable, but its power command must lower to a macro run (driven on the OneTouch page), not a
        // plain device on/off.
        controller().submit(Commands.turnOn(scene));
        assertInstanceOf(RunMacroIntent.class, gateway.lastIntent());
        assertEquals(sceneId, ((RunMacroIntent) gateway.lastIntent()).target());
        gateway.completePending();
    }

    @Test
    public void deviceKindChangeReclassifiesAuxAsScene() {
        discoverRichPanel();
        DeviceId id = new DeviceId("Clean Mode");
        // First seen as a plain aux button (Devices continuation page) ...
        gateway.sink()
                .onDeviceUpdate(DecodedDeviceUpdate
                        .builder(id, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.AUXILIARY)
                        .label("Clean Mode").build());
        assertTrue(controller().findDevice(AuxiliaryCircuit.class, id).isPresent());

        // ... then reclassified as a OneTouch scene once the OneTouch page identifies it.
        gateway.sink()
                .onDeviceUpdate(DecodedDeviceUpdate
                        .builder(id, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.VIRTUAL_BUTTON)
                        .label("Clean Mode").build());
        assertTrue(controller().findDevice(VirtualButton.class, id).isPresent());
        assertTrue(controller().findDevice(AuxiliaryCircuit.class, id).isEmpty());
    }

    @Test
    public void submitChlorinateLowersWithPercent() throws Exception {
        discoverRichPanel();
        gateway.sink()
                .onDeviceUpdate(DecodedDeviceUpdate
                        .builder(CHLOR_ID, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.CHLORINATOR)
                        .build());
        Chlorinator chlor = controller().findDevice(Chlorinator.class, CHLOR_ID).orElseThrow();

        CompletableFuture<?> future = controller().submit(Commands.chlorinate(chlor, 60));
        assertInstanceOf(SetChlorinatorOutputIntent.class, gateway.lastIntent());
        assertEquals(60, ((SetChlorinatorOutputIntent) gateway.lastIntent()).percent());
        gateway.completePending();
        assertTrue(future.isDone());
    }

    @Test
    public void submitMissingCapabilityFailsExceptionally() {
        discoverRichPanel();
        // A filter pump is not temperature-settable.
        gateway.sink()
                .onDeviceUpdate(DecodedDeviceUpdate
                        .builder(PUMP_ID, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.FILTER_PUMP)
                        .build());
        FilterPump pump = controller().findDevice(FilterPump.class, PUMP_ID).orElseThrow();

        PanelCommand.SetSetpoint cmd = new PanelCommand.SetSetpoint(pump.id(), Temperature.fahrenheit(90));
        CompletableFuture<Temperature> future = controller().submit(cmd);

        assertTrue(future.isCompletedExceptionally());
        ExecutionException ex = assertThrows(ExecutionException.class, future::get);
        assertInstanceOf(CapabilityNotPresentException.class, ex.getCause());
        assertEquals(0, gateway.dispatchCount());
    }

    @Test
    public void setpointIsUnknownUntilThePanelReportsIt() {
        DeviceId id = new DeviceId("spa-heater");
        gateway.sink().onDeviceUpdate(
                DecodedDeviceUpdate.builder(id, DeviceKind.SPA_HEATER).indicator(IndicatorState.ENABLED).build());
        SpaHeater heater = controller().findDevice(SpaHeater.class, id).orElseThrow();
        assertFalse(heater.setpoint().target().isKnown());
        assertTrue(heater.setpoint().isWithinRange(Temperature.fahrenheit(100)));

        gateway.sink().onDeviceUpdate(
                DecodedDeviceUpdate.builder(id, DeviceKind.SPA_HEATER).setpoint(Temperature.fahrenheit(104)).build());
        heater = controller().findDevice(SpaHeater.class, id).orElseThrow();
        assertEquals(Temperature.fahrenheit(104), heater.setpoint().target());
    }

    @Test
    public void submitOutOfRangeSetpointFails() {
        discoverRichPanel();
        gateway.sink().onDeviceUpdate(DecodedDeviceUpdate
                .builder(HEATER_ID, org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind.POOL_HEATER)
                .setpoint(Temperature.fahrenheit(80)).build());
        PoolHeater heater = controller().findDevice(PoolHeater.class, HEATER_ID).orElseThrow();

        // Default setpoint range is 34..104 F; 200 is out of range.
        CompletableFuture<Temperature> future = controller()
                .submit(Commands.setpoint(heater, Temperature.fahrenheit(200)));
        assertTrue(future.isCompletedExceptionally());
        ExecutionException ex = assertThrows(ExecutionException.class, future::get);
        assertInstanceOf(OutOfRangeException.class, ex.getCause());
    }

    @Test
    public void listenerRemovalStopsDelivery() {
        List<PanelEvent> received = new ArrayList<>();
        Registration registration = controller().addListener(received::add);
        gateway.sink().onConnectionState(GatewayConnectionState.CONNECTED);
        assertEquals(1, received.size());

        registration.close();
        gateway.sink().onConnectionState(GatewayConnectionState.DISCONNECTED);
        assertEquals(1, received.size());
    }

    @Test
    public void listenerReceivesEachEventExactlyOnce() {
        // A single event must reach a registered listener exactly once (no double-delivery), dispatched off the reader
        // thread via the event executor (here INLINE for determinism).
        List<PanelEvent> received = new CopyOnWriteArrayList<>();
        controller().addListener(received::add);

        gateway.sink().onConnectionState(GatewayConnectionState.CONNECTED);

        assertEquals(1, received.size());
        assertInstanceOf(ConnectionStateChanged.class, received.get(0));
    }

    @Test
    public void closeClosesGateway() {
        controller().close();
        assertTrue(gateway.isClosed());
    }

    private <T extends PanelEvent> T lastOf(Class<T> type) {
        @Nullable
        T found = null;
        for (PanelEvent event : events) {
            if (type.isInstance(event)) {
                found = type.cast(event);
            }
        }
        if (found == null) {
            throw new AssertionError("no event of type " + type.getSimpleName());
        }
        return found;
    }

    private int countOf(Class<? extends PanelEvent> type) {
        int count = 0;
        for (PanelEvent event : events) {
            if (type.isInstance(event)) {
                count++;
            }
        }
        return count;
    }
}
