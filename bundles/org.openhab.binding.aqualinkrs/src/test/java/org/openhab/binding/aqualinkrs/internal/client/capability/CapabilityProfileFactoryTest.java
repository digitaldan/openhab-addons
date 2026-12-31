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
package org.openhab.binding.aqualinkrs.internal.client.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;

/**
 * Tests for {@link CapabilityProfileFactory}: the revision-letter to feature mapping, panel-string parsing, light-mode
 * filtering and auxiliary-circuit derivation.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class CapabilityProfileFactoryTest {

    private final CapabilityProfileFactory factory = new CapabilityProfileFactory();

    @Test
    public void revisionBelowIHasNoFeatures() {
        assertEquals(EnumSet.noneOf(PanelFeature.class), factory.detectFeatures("H.0", false));
    }

    @Test
    public void revisionIAddsBaselineFeatures() {
        Set<PanelFeature> f = factory.detectFeatures("I", false);
        assertEquals(EnumSet.of(PanelFeature.ONE_TOUCH, PanelFeature.SERIAL_ADAPTER, PanelFeature.SALT_CHLORINATOR,
                PanelFeature.DIMMER_LIGHTS), f);
    }

    @Test
    public void revisionLAddsColorLightsAndPcDock() {
        Set<PanelFeature> f = factory.detectFeatures("L", false);
        assertTrue(f.contains(PanelFeature.COLOR_LIGHTS));
        assertTrue(f.contains(PanelFeature.PC_DOCK));
        assertFalse(f.contains(PanelFeature.HEAT_PUMP_CHILLER));
    }

    @Test
    public void revisionNAddsChiller() {
        assertTrue(factory.detectFeatures("N", false).contains(PanelFeature.HEAT_PUMP_CHILLER));
        assertFalse(factory.detectFeatures("N", false).contains(PanelFeature.VARIABLE_SPEED_PUMP));
    }

    @Test
    public void revisionOAddsVariableSpeed() {
        assertTrue(factory.detectFeatures("O.2", false).contains(PanelFeature.VARIABLE_SPEED_PUMP));
    }

    @Test
    public void revisionPAddsChemicalFeeder() {
        assertTrue(factory.detectFeatures("P", false).contains(PanelFeature.CHEMICAL_FEEDER));
    }

    @Test
    public void revisionQAddsAqualinkTouch() {
        assertTrue(factory.detectFeatures("Q", false).contains(PanelFeature.AQUALINK_TOUCH));
    }

    @Test
    public void revisionRAddsIaqualinkWifi() {
        assertTrue(factory.detectFeatures("R", false).contains(PanelFeature.IAQUALINK_WIFI));
        assertFalse(factory.detectFeatures("R", false).contains(PanelFeature.IAQUALINK_WIFI_V3));
    }

    @Test
    public void revisionTAddsColorOverAdapter() {
        Set<PanelFeature> f = factory.detectFeatures("T.2", false);
        assertTrue(f.contains(PanelFeature.COLOR_LIGHTS_OVER_ADAPTER));
        assertTrue(f.contains(PanelFeature.COLOR_LIGHTS));
        assertFalse(f.contains(PanelFeature.PUMP_BY_LABEL));
    }

    @Test
    public void revisionWAddsPumpByLabelAndWifiV3() {
        Set<PanelFeature> f = factory.detectFeatures("W", false);
        assertTrue(f.contains(PanelFeature.PUMP_BY_LABEL));
        assertTrue(f.contains(PanelFeature.IAQUALINK_WIFI_V3));
    }

    @Test
    public void revisionYWithoutGDoesNotAddVirtualButtons() {
        // Plain "Y" is below the "Yg" gate: per the blueprint, virtual buttons and the chemistry analyzer require Yg.
        Set<PanelFeature> f = factory.detectFeatures("Y", false);
        assertFalse(f.contains(PanelFeature.VIRTUAL_BUTTONS));
        assertFalse(f.contains(PanelFeature.CHEMISTRY_ANALYZER));
        // Everything up to W is still present, and PC_DOCK is still present (only removed at Yg).
        assertTrue(f.contains(PanelFeature.PUMP_BY_LABEL));
        assertTrue(f.contains(PanelFeature.PC_DOCK));
    }

    @Test
    public void revisionYgAddsVirtualButtonsAndChemistryAndRemovesPcDock() {
        Set<PanelFeature> f = factory.detectFeatures("Yg", false);
        assertTrue(f.contains(PanelFeature.VIRTUAL_BUTTONS));
        assertTrue(f.contains(PanelFeature.CHEMISTRY_ANALYZER));
        assertFalse(f.contains(PanelFeature.PC_DOCK));
        // Cumulative lower features remain.
        assertTrue(f.contains(PanelFeature.IAQUALINK_WIFI_V3));
        assertTrue(f.contains(PanelFeature.VARIABLE_SPEED_PUMP));
        assertTrue(f.contains(PanelFeature.COLOR_LIGHTS_OVER_ADAPTER));
    }

    @Test
    public void pdaRevisionMapping() {
        assertEquals(EnumSet.noneOf(PanelFeature.class), factory.detectFeatures("1.2", true));
        assertTrue(factory.detectFeatures("3.0", true).contains(PanelFeature.HEAT_PUMP_CHILLER));
        Set<PanelFeature> r4 = factory.detectFeatures("4.0", true);
        assertTrue(r4.contains(PanelFeature.VARIABLE_SPEED_PUMP));
        assertTrue(r4.contains(PanelFeature.HEAT_PUMP_CHILLER));
        assertTrue(factory.detectFeatures("5.0", true).contains(PanelFeature.CHEMICAL_FEEDER));
        Set<PanelFeature> r7 = factory.detectFeatures("7.1.0", true);
        assertTrue(r7.contains(PanelFeature.AQUALINK_TOUCH));
        // PDA panels never gain RS-only features such as color lights or serial adapter.
        assertFalse(r7.contains(PanelFeature.COLOR_LIGHTS));
        assertFalse(r7.contains(PanelFeature.SERIAL_ADAPTER));
    }

    @Test
    public void parseModelRsComboRevT() {
        PanelModel m = factory.parseModel("B0029222 RS-8 Combo REV T.2");
        assertEquals(PanelSize.RS8, m.size());
        assertEquals(EquipmentTopology.COMBO, m.topology());
        assertEquals("T.2", m.revision());
        assertEquals("B0029222", m.cpuRevision());
        assertFalse(m.pdaPanel());
    }

    @Test
    public void parseModelRsOnly() {
        PanelModel m = factory.parseModel("RS-16 Only REV Yg");
        assertEquals(PanelSize.RS16, m.size());
        assertEquals(EquipmentTopology.SINGLE, m.topology());
        assertEquals("Yg", m.revision());
    }

    @Test
    public void parseModelDualEquipment() {
        PanelModel m = factory.parseModel("RS-2/14 Dual REV W");
        assertEquals(PanelSize.RS14, m.size());
        assertEquals(EquipmentTopology.DUAL_EQUIPMENT, m.topology());
        assertEquals("W", m.revision());
    }

    @Test
    public void parseModelPda() {
        PanelModel m = factory.parseModel("PDA-PS4 Combo  PDA: 7.1.0");
        assertEquals(PanelSize.RS4, m.size());
        assertEquals(EquipmentTopology.COMBO, m.topology());
        assertEquals("7.1.0", m.revision());
        assertTrue(m.pdaPanel());
    }

    @Test
    public void fromDescriptorTrustsPopulatedFeatures() {
        PanelDescriptor d = new PanelDescriptor(PanelSize.RS8, EquipmentTopology.COMBO, "T.2", "B0029222", false,
                EnumSet.of(PanelFeature.COLOR_LIGHTS));
        CapabilityProfile p = factory.fromDescriptor(d);
        assertEquals(Set.of(PanelFeature.COLOR_LIGHTS), p.features());
        assertTrue(p.canSelectLightColor());
    }

    @Test
    public void fromDescriptorDerivesWhenFeaturesEmpty() {
        PanelDescriptor d = new PanelDescriptor(PanelSize.RS8, EquipmentTopology.COMBO, "O.2", "B0029222", false,
                EnumSet.noneOf(PanelFeature.class));
        CapabilityProfile p = factory.fromDescriptor(d);
        assertTrue(p.canSetVariableSpeed());
        assertTrue(p.supports(PanelFeature.SALT_CHLORINATOR));
    }

    @Test
    public void conveniencePredicates() {
        // REV N: has salt chlorinator (>= I) and chiller (>= N), but not variable speed (>= O).
        CapabilityProfile p = factory.fromDescriptor(new PanelDescriptor(PanelSize.RS8, EquipmentTopology.COMBO, "N",
                "", false, EnumSet.noneOf(PanelFeature.class)));
        assertTrue(p.canControlChlorinator());
        assertFalse(p.canSetVariableSpeed());
        assertTrue(p.canSetChillerSetpoint());
        // REV N is >= L so color lights are present; REV H is below all gates so no color.
        assertTrue(p.canSelectLightColor());
        CapabilityProfile preColor = factory.fromDescriptor(new PanelDescriptor(PanelSize.RS8, EquipmentTopology.COMBO,
                "H", "", false, EnumSet.noneOf(PanelFeature.class)));
        assertFalse(preColor.canSelectLightColor());
    }

    @Test
    public void effectiveModesReturnsFullCatalog() {
        CapabilityProfile p = factory.fromDescriptor(new PanelDescriptor(PanelSize.RS8, EquipmentTopology.COMBO, "T.2",
                "", false, EnumSet.noneOf(PanelFeature.class)));
        // No gating is applied yet (see DefaultCapabilityProfile TODO), so the full catalog is returned unchanged.
        assertEquals(LightFamily.COLOR_LOGIC.modes(), p.effectiveModes(LightFamily.COLOR_LOGIC));
        assertEquals(LightFamily.JANDY_LED.modes(), p.effectiveModes(LightFamily.JANDY_LED));
    }

    @Test
    public void auxiliaryCircuitCountCombo() {
        assertEquals(3, model(PanelSize.RS4, EquipmentTopology.COMBO).auxiliaryCircuitCount());
        assertEquals(7, model(PanelSize.RS8, EquipmentTopology.COMBO).auxiliaryCircuitCount());
        assertEquals(11, model(PanelSize.RS12, EquipmentTopology.COMBO).auxiliaryCircuitCount());
        assertEquals(15, model(PanelSize.RS16, EquipmentTopology.COMBO).auxiliaryCircuitCount());
    }

    @Test
    public void auxiliaryCircuitCountSingle() {
        // Single-equipment panels expose the same AUX load circuits; only fixed (spa) buttons differ.
        assertEquals(3, model(PanelSize.RS4, EquipmentTopology.SINGLE).auxiliaryCircuitCount());
        assertEquals(7, model(PanelSize.RS8, EquipmentTopology.SINGLE).auxiliaryCircuitCount());
        assertEquals(11, model(PanelSize.RS12, EquipmentTopology.SINGLE).auxiliaryCircuitCount());
        assertEquals(15, model(PanelSize.RS16, EquipmentTopology.SINGLE).auxiliaryCircuitCount());
    }

    @Test
    public void auxiliaryCircuitCountDualDropsOneSlot() {
        // 2/14 dual drops AUX7, per initPanelButtons; 2/6 keeps all.
        assertEquals(5, model(PanelSize.RS6, EquipmentTopology.DUAL_EQUIPMENT).auxiliaryCircuitCount());
        assertEquals(14, model(PanelSize.RS14, EquipmentTopology.DUAL_EQUIPMENT).auxiliaryCircuitCount());
    }

    private PanelModel model(PanelSize size, EquipmentTopology topology) {
        return new PanelModel(size, topology, "T.2", "", false);
    }
}
