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
package org.openhab.binding.aqualinkrs.internal.client.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Boostable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.ColorSelectable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Dimmable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.OutputAdjustable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.SpeedControllable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.TemperatureSettable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Timed;
import org.openhab.binding.aqualinkrs.internal.client.value.ChlorinatorStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.DimmerResolution;
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterFault;
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterUnitType;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Orp;
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;
import org.openhab.binding.aqualinkrs.internal.client.value.Ph;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpProtocol;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpType;
import org.openhab.binding.aqualinkrs.internal.client.value.Rpm;
import org.openhab.binding.aqualinkrs.internal.client.value.Salinity;
import org.openhab.binding.aqualinkrs.internal.client.value.Setpoint;
import org.openhab.binding.aqualinkrs.internal.client.value.SpeedMode;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * Constructs each device type, exercises the copy-on-change ("wither") methods asserting immutability, and verifies the
 * capability interfaces each device is expected to implement.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class DeviceModelTest {

    private static final DeviceId ID = new DeviceId("dev-1");

    private static Setpoint poolSetpoint() {
        return new Setpoint(Temperature.fahrenheit(80), Temperature.fahrenheit(60), Temperature.fahrenheit(104));
    }

    @Test
    public void filterPumpWitherIsImmutableAndTimed() {
        FilterPump pump = FilterPump.initial(ID, "PUMP", "Filter Pump");
        assertEquals(PowerState.OFF, pump.power());
        assertFalse(pump.timerActive());

        FilterPump on = pump.withIndicator(IndicatorState.ON).withRemaining(Duration.ofMinutes(30));
        assertNotSame(pump, on);
        // original unchanged
        assertEquals(IndicatorState.OFF, pump.indicator());
        assertFalse(pump.remaining().isPresent());
        // new instance reflects change
        assertEquals(PowerState.ON, on.power());
        assertTrue(on.timerActive());
        assertEquals(Duration.ofMinutes(30), on.remaining().orElseThrow());

        assertTrue(pump instanceof Circuit);
        assertTrue(pump instanceof Switchable);
        assertTrue(pump instanceof Timed);
        assertEquals(DeviceKind.FILTER_PUMP, pump.kind());
    }

    @Test
    public void simpleCircuits() {
        SpaCircuit spa = SpaCircuit.initial(ID, "SPA", "Spa");
        assertEquals(DeviceKind.SPA, spa.kind());
        assertEquals(PowerState.ON, spa.withIndicator(IndicatorState.ON).power());
        assertEquals(IndicatorState.OFF, spa.indicator());

        AuxiliaryCircuit aux = AuxiliaryCircuit.initial(ID, "AUX1", "Aux 1");
        assertTrue(aux instanceof Timed);
        AuxiliaryCircuit timed = aux.withRemaining(Duration.ofMinutes(10));
        assertTrue(timed.timerActive());
        assertFalse(aux.timerActive());

        VirtualButton button = VirtualButton.initial(ID, "ONETOUCH1", "Scene");
        assertEquals(DeviceKind.VIRTUAL_BUTTON, button.kind());

        SolarHeater solar = SolarHeater.initial(ID, "SOLAR", "Solar");
        assertEquals(DeviceKind.SOLAR_HEATER, solar.kind());
        assertTrue(solar instanceof Circuit);
    }

    @Test
    public void heatersAreTemperatureSettable() {
        PoolHeater pool = PoolHeater.initial(ID, "POOLHT", "Pool Heat", poolSetpoint());
        assertTrue(pool instanceof Heater);
        assertTrue(pool instanceof TemperatureSettable);
        assertEquals(Temperature.fahrenheit(60), pool.minSetpoint());
        assertEquals(Temperature.fahrenheit(104), pool.maxSetpoint());

        Setpoint warmer = new Setpoint(Temperature.fahrenheit(90), Temperature.fahrenheit(60),
                Temperature.fahrenheit(104));
        PoolHeater changed = pool.withSetpoint(warmer);
        assertNotSame(pool, changed);
        assertEquals(Temperature.fahrenheit(80), pool.setpoint().target());
        assertEquals(Temperature.fahrenheit(90), changed.setpoint().target());

        assertEquals(DeviceKind.SPA_HEATER, SpaHeater.initial(ID, "SPAHT", "Spa Heat", poolSetpoint()).kind());
        assertEquals(DeviceKind.CHILLER, ChillerHeater.initial(ID, "CHILL", "Chiller", poolSetpoint()).kind());
    }

    @Test
    public void freezeProtectionCombinesCapabilities() {
        FreezeProtection freeze = FreezeProtection.initial(ID, "FREEZE", "Freeze", poolSetpoint());
        assertTrue(freeze instanceof Circuit);
        assertTrue(freeze instanceof TemperatureSettable);
        assertTrue(freeze instanceof Timed);
        FreezeProtection active = freeze.withIndicator(IndicatorState.ON).withRemaining(Duration.ofHours(1));
        assertFalse(freeze.timerActive());
        assertTrue(active.timerActive());
        assertEquals(PowerState.ON, active.power());
    }

    @Test
    public void variableSpeedPumpReadings() {
        VariableSpeedPump pump = VariableSpeedPump.initial(ID, "VSP", "Pool Pump", PumpType.INTELLIFLO_VS,
                PumpProtocol.PENTAIR, new Rpm(600), new Rpm(3450));
        assertTrue(pump instanceof SpeedControllable);
        assertTrue(pump instanceof Switchable);
        assertTrue(pump instanceof Equipment);
        assertFalse(pump.rpm().isPresent());

        VariableSpeedPump running = pump.withIndicator(IndicatorState.ON).withStatus(PumpStatus.OK)
                .withSpeedMode(SpeedMode.RPM).withRpm(new Rpm(2400)).withLinkedCircuit(new DeviceId("PUMP"));
        assertNotSame(pump, running);
        assertEquals(PumpStatus.OFF, pump.status());
        assertEquals(PumpStatus.OK, running.status());
        assertEquals(2400, running.rpm().orElseThrow().value());
        assertEquals(new DeviceId("PUMP"), running.linkedCircuit().orElseThrow());
        assertEquals(new Rpm(3450), running.maxRpm());
    }

    @Test
    public void chlorinatorOutputAndBoost() {
        Chlorinator chlor = Chlorinator.initial(ID, "CHLOR", "Chlorinator");
        assertTrue(chlor instanceof OutputAdjustable);
        assertTrue(chlor instanceof Boostable);
        assertEquals(Percentage.of(0), chlor.output());
        assertFalse(chlor.boostActive());

        Chlorinator running = chlor.withOutput(Percentage.of(60)).withStatus(ChlorinatorStatus.GENERATING)
                .withSalinity(new Salinity(3200)).withBoostRemaining(Duration.ofHours(24));
        assertEquals(Percentage.of(0), chlor.output());
        assertEquals(Percentage.of(60), running.output());
        assertEquals(3200, running.salinity().ppm());
        assertTrue(running.boostActive());
        assertEquals(Percentage.of(100), running.maxOutput());
    }

    @Test
    public void heaterUnitAndChemistry() {
        JandyHeaterUnit unit = JandyHeaterUnit.initial(ID, "JXI", "Heater", HeaterUnitType.JXI);
        assertEquals(HeaterFault.NONE, unit.fault());
        JandyHeaterUnit faulted = unit.withFault(HeaterFault.FAULT);
        assertEquals(HeaterFault.NONE, unit.fault());
        assertEquals(HeaterFault.FAULT, faulted.fault());

        ChemistryMonitor mon = ChemistryMonitor.initial(ID, "CHEM", "Chemistry");
        assertFalse(mon.ph().isPresent());
        ChemistryMonitor read = mon.withPh(new Ph(7.4)).withOrp(new Orp(720));
        assertFalse(mon.ph().isPresent());
        assertEquals(7.4, read.ph().orElseThrow().value());
        assertEquals(720, read.orp().orElseThrow().millivolts());

        ChemicalFeeder feeder = ChemicalFeeder.initial(ID, "FEED", "Acid Feeder");
        assertTrue(feeder instanceof Switchable);
        assertEquals(PowerState.ON, feeder.withIndicator(IndicatorState.ON).power());
    }

    @Test
    public void colorLightIsColorSelectableAndOptionallyDimmable() {
        ColorLight light = ColorLight.initial(ID, "POOLLT", "Pool Light", LightFamily.JANDY_LED);
        assertTrue(light instanceof ColorSelectable);
        assertTrue(light instanceof Switchable);
        assertFalse(light.currentMode().isPresent());
        assertFalse(light.availableModes().isEmpty());
        // not dimming by default
        assertFalse(light.asDimmer().isPresent());

        LightMode mode = light.availableModes().get(1);
        ColorLight lit = light.withIndicator(IndicatorState.ON).withCurrentMode(mode).withBrightness(Percentage.of(75));
        assertFalse(light.currentMode().isPresent());
        assertEquals(mode, lit.currentMode().orElseThrow());
        Dimmable dim = lit.asDimmer().orElseThrow();
        assertEquals(Percentage.of(75), dim.brightness());
        assertEquals(ID, dim.id());
    }

    @Test
    public void dimmableLight() {
        DimmableLight light = DimmableLight.initial(ID, "DECK", "Deck Light", DimmerResolution.QUARTERS);
        assertTrue(light instanceof Dimmable);
        assertEquals(Percentage.of(0), light.brightness());
        DimmableLight bright = light.withBrightness(Percentage.of(50));
        assertEquals(Percentage.of(0), light.brightness());
        assertEquals(Percentage.of(50), bright.brightness());
        assertEquals(DimmerResolution.QUARTERS, light.resolution());
    }

    @Test
    public void witherPreservesIdentity() {
        FilterPump pump = FilterPump.initial(ID, "PUMP", "Filter Pump");
        FilterPump changed = pump.withIndicator(IndicatorState.ON);
        assertSame(pump.id(), changed.id());
        assertEquals("PUMP", changed.name());
        assertEquals("Filter Pump", changed.label());
    }
}
