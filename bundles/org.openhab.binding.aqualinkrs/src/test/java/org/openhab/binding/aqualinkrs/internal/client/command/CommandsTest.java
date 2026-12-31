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
package org.openhab.binding.aqualinkrs.internal.client.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.device.ColorLight;
import org.openhab.binding.aqualinkrs.internal.client.device.FilterPump;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * Tests for the {@link Commands} ergonomic factory and the {@link PanelCommand} vocabulary.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class CommandsTest {

    @Test
    public void turnOnTargetsTheDevice() {
        FilterPump pump = FilterPump.initial(new DeviceId("PUMP"), "PUMP", "Filter Pump");
        PanelCommand.SetPower command = Commands.turnOn(pump);
        assertTrue(command.on());
        assertEquals(Optional.of(pump.id()), command.target());
    }

    @Test
    public void chlorinateWrapsPercentage() {
        Chlorinator chlor = Chlorinator.initial(new DeviceId("CHLOR"), "CHLOR", "Chlorinator");
        PanelCommand.SetChlorinatorOutput command = Commands.chlorinate(chlor, 75);
        assertEquals(75, command.output().value());
    }

    @Test
    public void colorResolvesModeByName() {
        ColorLight light = ColorLight.initial(new DeviceId("LIGHT"), "LIGHT", "Pool Light", LightFamily.JANDY_COLOR);
        PanelCommand.SetColorMode command = Commands.color(light, "magenta");
        assertEquals("Magenta", command.mode().displayName());
    }

    @Test
    public void colorAcceptsModeNotInCatalogAsNameOnly() {
        // The light family cannot be detected passively over the touchscreen, where the panel's colour page (not the
        // pre-baked catalog) is the authoritative mode list and selection is by label. So a name absent from the
        // guessed
        // catalog is still accepted, carried as a name-only mode with an unknown index; it fails later only if the
        // panel
        // does not actually serve that mode.
        ColorLight light = ColorLight.initial(new DeviceId("LIGHT"), "LIGHT", "Pool Light", LightFamily.JANDY_COLOR);
        PanelCommand.SetColorMode command = Commands.color(light, "Cal Sunset");
        assertEquals("Cal Sunset", command.mode().displayName());
        assertEquals(LightMode.UNKNOWN_INDEX, command.mode().index());
    }

    @Test
    public void colorResolvesModeAgainstExplicitFamilyNotTheLightsGuessedOne() {
        // The light's own (passively guessed) family is JANDY_COLOR, but the user configured the channel as
        // INTELLIBRITE. Resolving against the explicit family yields the correct catalog index for "Royal" (which
        // JANDY_COLOR does not have), while still working for the touchscreen's name-based selection.
        ColorLight light = ColorLight.initial(new DeviceId("LIGHT"), "LIGHT", "Pool Light", LightFamily.JANDY_COLOR);
        PanelCommand.SetColorMode command = Commands.color(light, LightFamily.INTELLIBRITE, "Royal");
        assertEquals("Royal", command.mode().displayName());
        assertEquals(LightFamily.INTELLIBRITE.modeByName("Royal").orElseThrow().index(), command.mode().index());
    }

    @Test
    public void clockCommandHasNoTarget() {
        PanelCommand.SetClock command = Commands.syncClock(java.time.Instant.now());
        assertFalse(command.target().isPresent());
    }

    @Test
    public void convenienceConstructorGeneratesId() {
        PanelCommand.SetPower a = new PanelCommand.SetPower(new DeviceId("X"), true);
        PanelCommand.SetPower b = new PanelCommand.SetPower(new DeviceId("X"), true);
        assertFalse(a.id().equals(b.id()));
    }
}
