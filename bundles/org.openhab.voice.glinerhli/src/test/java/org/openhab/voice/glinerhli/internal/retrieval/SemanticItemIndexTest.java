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
package org.openhab.voice.glinerhli.internal.retrieval;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import javax.measure.quantity.Dimensionless;
import javax.measure.quantity.Power;
import javax.measure.quantity.Temperature;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.PlayerItem;
import org.openhab.core.library.items.RollershutterItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.openhab.voice.glinerhli.internal.Intent;

/**
 * Tests for the intent and unit compatibility rules of {@link SemanticItemIndex}. Retrieval itself is covered by the
 * integration tests, as it depends on openHAB's item and semantic tag registries.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class SemanticItemIndexTest {

    @Test
    void checksCompatibilityForStopToggleAndMediaPlayerIntents() {
        PlayerItem player = new PlayerItem("Kitchen_Speaker");
        RollershutterItem shutter = new RollershutterItem("LivingRoom_Blinds");
        SwitchItem light = new SwitchItem("Hallway_Light");

        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.PLAY, player));
        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.PAUSE, player));
        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.NEXT, player));
        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.PREVIOUS, player));
        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.STOP, player));
        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.TOGGLE, player));

        assertFalse(SemanticItemIndex.isIntentCompatible(Intent.PLAY, light));
        assertFalse(SemanticItemIndex.isIntentCompatible(Intent.NEXT, shutter));

        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.STOP, shutter));
        assertFalse(SemanticItemIndex.isIntentCompatible(Intent.TOGGLE, shutter));
        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.TOGGLE, light));
        assertFalse(SemanticItemIndex.isIntentCompatible(Intent.STOP, light));
    }

    @Test
    void allowsSettingOnlyStringItemsOfferingOptions() {
        StringItem description = new StringItem("Weather_Warning_Description");
        StringItem input = new StringItem("Receiver_Input") {
            @Override
            public @Nullable StateDescription getStateDescription() {
                StateDescriptionFragment fragment = StateDescriptionFragmentBuilder.create()
                        .withOption(new StateOption("TV", "TV")).build();
                return fragment.toStateDescription();
            }
        };

        assertFalse(SemanticItemIndex.isIntentCompatible(Intent.SET_VALUE, description));
        assertTrue(SemanticItemIndex.isIntentCompatible(Intent.SET_VALUE, input));
    }

    @Test
    void rejectsItemsThatCannotTakeTheUnitOfTheValue() {
        UnitProvider unitProvider = mock(UnitProvider.class);
        when(unitProvider.getUnit(Temperature.class)).thenReturn(SIUnits.CELSIUS);
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.ONE);
        when(unitProvider.getUnit(Power.class)).thenReturn(Units.WATT);
        NumberItem temperature = new NumberItem("Number:Temperature", "Thermostat", unitProvider);
        NumberItem volume = new NumberItem("Number:Dimensionless", "Volume", unitProvider);
        NumberItem power = new NumberItem("Number:Power", "Power", unitProvider);
        NumberItem plainNumber = new NumberItem("FanSpeed");
        DimmerItem dimmer = new DimmerItem("Brightness");

        QuantityType<?> celsius = QuantityType.valueOf("21 °C");
        QuantityType<?> fahrenheit = QuantityType.valueOf("70 °F");
        QuantityType<?> percent = QuantityType.valueOf("50 %");
        QuantityType<?> kilowatt = QuantityType.valueOf("2 kW");

        assertTrue(SemanticItemIndex.isValueUnitCompatible(celsius, temperature));
        assertTrue(SemanticItemIndex.isValueUnitCompatible(fahrenheit, temperature));
        assertFalse(SemanticItemIndex.isValueUnitCompatible(percent, temperature));
        assertTrue(SemanticItemIndex.isValueUnitCompatible(percent, volume));
        assertFalse(SemanticItemIndex.isValueUnitCompatible(celsius, volume));
        assertTrue(SemanticItemIndex.isValueUnitCompatible(kilowatt, power));
        assertFalse(SemanticItemIndex.isValueUnitCompatible(celsius, power));
        // Plain numbers take any unit, items without a dimension only percentages
        assertTrue(SemanticItemIndex.isValueUnitCompatible(celsius, plainNumber));
        assertTrue(SemanticItemIndex.isValueUnitCompatible(percent, dimmer));
        assertFalse(SemanticItemIndex.isValueUnitCompatible(celsius, dimmer));
        // Values without a unit are not restricted
        assertTrue(SemanticItemIndex.isValueUnitCompatible(null, temperature));
        assertTrue(SemanticItemIndex.isValueUnitCompatible(null, dimmer));
    }
}
