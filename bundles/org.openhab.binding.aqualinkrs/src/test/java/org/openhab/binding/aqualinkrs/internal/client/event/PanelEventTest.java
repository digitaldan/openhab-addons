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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.command.CommandId;
import org.openhab.binding.aqualinkrs.internal.client.command.CommandOutcome;
import org.openhab.binding.aqualinkrs.internal.client.device.FilterPump;
import org.openhab.binding.aqualinkrs.internal.client.sensor.SystemStatus;
import org.openhab.binding.aqualinkrs.internal.client.sensor.Thermal;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Construction tests for the event records and their dispatch through a {@link PanelEventListener}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class PanelEventTest {

    private static final Instant NOW = Instant.parse("2026-06-22T12:00:00Z");

    @Test
    public void deviceStateChangedCarriesSnapshotAndFields() {
        DeviceId id = new DeviceId("PUMP");
        FilterPump snapshot = FilterPump.initial(id, "PUMP", "Filter Pump").withIndicator(IndicatorState.ON);
        DeviceStateChanged event = new DeviceStateChanged(NOW, id, snapshot,
                EnumSet.of(StateField.POWER, StateField.INDICATOR));

        assertEquals(NOW, event.timestamp());
        assertEquals(id, event.deviceId());
        assertSnapshot(event);
        assertTrue(event.changedFields().contains(StateField.POWER));
        assertInstanceOf(PanelEvent.class, event);
    }

    private void assertSnapshot(DeviceStateChanged event) {
        assertEquals(IndicatorState.ON, ((FilterPump) event.snapshot()).indicator());
    }

    @Test
    public void thermalAndSystemStatusEvents() {
        Thermal thermal = new Thermal(Temperature.fahrenheit(82), Temperature.fahrenheit(100),
                Temperature.fahrenheit(70), Temperature.fahrenheit(38), TemperatureUnit.FAHRENHEIT);
        ThermalChanged tc = new ThermalChanged(NOW, thermal);
        assertEquals(thermal, tc.thermal());

        SystemStatus status = new SystemStatus(false, false, "READY", Optional.of(NOW), "RS-8");
        SystemStatusChanged sc = new SystemStatusChanged(NOW, status);
        assertEquals("RS-8", sc.status().panelModel());
        assertEquals(Optional.of(NOW), sc.status().panelTime());
    }

    @Test
    public void connectionMessageAndCommandEvents() {
        ConnectionStateChanged conn = new ConnectionStateChanged(NOW, true);
        assertTrue(conn.online());

        PanelMessage msg = new PanelMessage(NOW, "POOL HEAT ON", false);
        assertEquals("POOL HEAT ON", msg.text());

        CommandId cmd = CommandId.random();
        CommandCompleted done = new CommandCompleted(NOW, cmd, CommandOutcome.SUCCESS);
        assertEquals(cmd, done.id());
        assertEquals(CommandOutcome.SUCCESS, done.outcome());
    }

    @Test
    public void listenerReceivesEvent() {
        PanelEvent[] received = new PanelEvent[1];
        PanelEventListener listener = event -> received[0] = event;
        ConnectionStateChanged event = new ConnectionStateChanged(NOW, false);
        listener.onEvent(event);
        assertEquals(event, received[0]);
    }
}
