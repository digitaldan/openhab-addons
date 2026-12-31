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
package org.openhab.binding.aqualinkrs.internal.client.value.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link LightFamily} catalog ordering, lookups, show-mode flags, and dimmer classification.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class LightFamilyTest {

    @Test
    public void colorFamiliesStartWithOff() {
        assertEquals("Off", LightFamily.JANDY_COLOR.modes().get(0).displayName());
        assertEquals(0, LightFamily.JANDY_COLOR.modes().get(0).index());
        assertEquals("Off", LightFamily.COLOR_LOGIC.modes().get(0).displayName());
    }

    @Test
    public void jandyColorCatalog() {
        assertEquals(12, LightFamily.JANDY_COLOR.modes().size());
        assertEquals("Alpine White", LightFamily.JANDY_COLOR.modeByIndex(1).orElseThrow().displayName());
        assertEquals("Color Splash", LightFamily.JANDY_COLOR.modeByIndex(11).orElseThrow().displayName());
    }

    @Test
    public void modeByIndexAndName() {
        Optional<LightMode> blue = LightFamily.JANDY_COLOR.modeByName("sky blue");
        assertTrue(blue.isPresent());
        assertEquals(2, blue.get().index());
        assertEquals("Sky Blue", LightFamily.JANDY_COLOR.modeByIndex(2).orElseThrow().displayName());
        assertTrue(LightFamily.JANDY_COLOR.modeByIndex(999).isEmpty());
        assertTrue(LightFamily.JANDY_COLOR.modeByName("Nonexistent").isEmpty());
    }

    @Test
    public void showModeFlag() {
        assertTrue(LightFamily.JANDY_COLOR.modeByName("Color Splash").orElseThrow().isShow());
        assertFalse(LightFamily.JANDY_COLOR.modeByName("Alpine White").orElseThrow().isShow());
        assertTrue(LightFamily.INTELLIBRITE.modeByName("Party").orElseThrow().isShow());
        assertTrue(LightFamily.COLOR_LOGIC.modeByName("USA").orElseThrow().isShow());
    }

    @Test
    public void dimmerQuarters() {
        assertTrue(LightFamily.DIMMER_QUARTERS.isDimmer());
        assertEquals("25%", LightFamily.DIMMER_QUARTERS.modeByIndex(1).orElseThrow().displayName());
        assertEquals("100%", LightFamily.DIMMER_QUARTERS.modeByIndex(4).orElseThrow().displayName());
    }

    @Test
    public void programmableIsEmptyAndNotDimmer() {
        assertTrue(LightFamily.PROGRAMMABLE.modes().isEmpty());
        assertFalse(LightFamily.PROGRAMMABLE.isDimmer());
        assertTrue(LightFamily.DIMMER_CONTINUOUS.isDimmer());
    }

    @Test
    public void modesAreUnmodifiable() {
        assertThrows(UnsupportedOperationException.class,
                () -> LightFamily.JANDY_COLOR.modes().add(new LightMode(99, "X", false)));
    }

    @Test
    public void fromConfigNameResolvesConstantNamesCaseInsensitively() {
        assertEquals(LightFamily.INTELLIBRITE, LightFamily.fromConfigName("INTELLIBRITE").orElseThrow());
        assertEquals(LightFamily.JANDY_COLOR, LightFamily.fromConfigName("jandy_color").orElseThrow());
        assertEquals(LightFamily.HAYWARD_UNIVERSAL, LightFamily.fromConfigName(" HAYWARD_UNIVERSAL ").orElseThrow());
    }

    @Test
    public void fromConfigNameRejectsBlankAndUnknown() {
        assertTrue(LightFamily.fromConfigName(null).isEmpty());
        assertTrue(LightFamily.fromConfigName("").isEmpty());
        assertTrue(LightFamily.fromConfigName("   ").isEmpty());
        assertTrue(LightFamily.fromConfigName("Not A Family").isEmpty());
    }
}
