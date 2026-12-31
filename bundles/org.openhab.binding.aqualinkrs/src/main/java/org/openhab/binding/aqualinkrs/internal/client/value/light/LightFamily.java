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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A family of light (color or dimmer) together with its ordered catalog of selectable {@link LightMode}s.
 * <p>
 * The catalogs and "show" (animated) mode classifications are translated from the AqualinkD behavioural blueprint
 * (color_lights.c / color_lights.h). For color families, index 0 is always "Off".
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum LightFamily {

    JANDY_COLOR("Jandy Color",
            color("Off", "Alpine White", "Sky Blue", "Cobalt Blue", "Caribbean Blu", "Spring Green", "Emerald Green",
                    "Emerald Rose", "Magenta", "Garnet Red", "Violet", "Color Splash")),

    JANDY_LED("Jandy LED",
            color("Off", "Alpine White", "Sky Blue", "Cobalt Blue", "Caribbean Blu", "Spring Green", "Emerald Green",
                    "Emerald Rose", "Magenta", "Violet", "Slow Splash", "Fast Splash", "USA", "Fat Tuesday",
                    "Disco Tech")),

    SAM_SAL("SAm/SAL", color("Off", "White", "Light Green", "Green", "Cyan", "Blue", "Lavender", "Magenta")),

    COLOR_LOGIC("Color Logic",
            color("Off", "Voodoo Lounge", "Deep Blue Sea", "Afternoon Skies", "Emerald", "Sangria", "Cloud White",
                    "Twilight", "Tranquility", "Gemstone", "USA", "Mardi Gras", "Cool Cabaret")),

    INTELLIBRITE("Intelibrite",
            color("Off", "SAm", "Party", "Romance", "Caribbean", "American", "Cal Sunset", "Royal", "Blue", "Green",
                    "Red", "White", "Magenta")),

    HAYWARD_UNIVERSAL("Haywood Universal",
            color("Off", "Voodoo Lounge", "Deep Blue Sea", "Royal Blue", "Afternoon Skies", "Aqua Green", "Emerald",
                    "Cloud White", "Warm Red", "Flamingo", "Vivid Violet", "Sangria", "Twilight", "Tranquility",
                    "Gemstone", "USA", "Mardi Gras", "Cool Cabaret")),

    JANDY_INFINITE("Jandy Infinite",
            color("Off", "Alpine White", "Sky Blue", "Cobalt Blue", "Caribbean Blue", "Spring Green", "Emerald Green",
                    "Emerald Rose", "Ruby Red", "Magenta", "Violet", "Slow Splash", "Fast Splash",
                    "America The Beautiful", "Fat Tuesday", "Disco Tech")),

    DIMMER_QUARTERS("Dimmer", dimmerQuarters()),

    DIMMER_CONTINUOUS("Dimmer (full range)", List.<LightMode> of()),

    PROGRAMMABLE("AqualinkD Programmable", List.<LightMode> of());

    /**
     * Holder for the show-mode name set. Nested in its own class so it is initialised on first use rather than as part
     * of
     * the enclosing enum's static initialiser, which runs after the enum constants (that reference it) are constructed.
     */
    private static final class ShowModes {
        /** Display names of all animated "show" modes, per isShowMode() in the blueprint. */
        private static final Set<String> NAMES = Set.of("Color Splash", "Slow Splash", "Fast Splash", "Fat Tuesday",
                "Disco Tech", "Voodoo Lounge", "Twilight", "Tranquility", "Gemstone", "USA", "Mardi Gras",
                "Cool Cabaret", "SAm", "Party", "Romance", "Caribbean", "American", "Cal Sunset");

        private ShowModes() {
        }
    }

    private final String displayName;
    private final List<LightMode> modes;

    LightFamily(String displayName, List<LightMode> modes) {
        this.displayName = displayName;
        this.modes = Collections.unmodifiableList(modes);
    }

    /**
     * @return the human-readable family name.
     */
    public String displayName() {
        return displayName;
    }

    /**
     * @return the ordered, unmodifiable catalog of modes for this family (empty for runtime/programmable families).
     */
    public List<LightMode> modes() {
        return modes;
    }

    /**
     * @param index the mode index
     * @return the mode at the given index, if present.
     */
    public Optional<LightMode> modeByIndex(int index) {
        return modes.stream().filter(m -> m.index() == index).findFirst();
    }

    /**
     * @param name the display name (case-insensitive)
     * @return the mode with the given display name, if present.
     */
    public Optional<LightMode> modeByName(String name) {
        return modes.stream().filter(m -> m.displayName().equalsIgnoreCase(name)).findFirst();
    }

    /**
     * Resolves a configuration value (an enum constant name such as {@code "INTELLIBRITE"}) to a family. Used by the
     * binding to map a light channel's configured family to its mode catalog. Matching is case-insensitive and tolerant
     * of blank/unknown values.
     *
     * @param configName the configured family name, or {@code null}
     * @return the matching family, if the name is a known constant.
     */
    public static Optional<LightFamily> fromConfigName(@org.eclipse.jdt.annotation.Nullable String configName) {
        if (configName == null || configName.isBlank()) {
            return Optional.empty();
        }
        String wanted = configName.trim();
        for (LightFamily family : values()) {
            if (family.name().equalsIgnoreCase(wanted)) {
                return Optional.of(family);
            }
        }
        return Optional.empty();
    }

    /**
     * @return {@code true} for the dimmer families.
     */
    public boolean isDimmer() {
        return this == DIMMER_QUARTERS || this == DIMMER_CONTINUOUS;
    }

    /**
     * Builds an ordered color catalog where index 0 is "Off" and each subsequent name takes its ordinal index, marking
     * known animated names as shows.
     */
    private static List<LightMode> color(String... names) {
        List<LightMode> list = new ArrayList<>(names.length);
        for (int i = 0; i < names.length; i++) {
            list.add(new LightMode(i, names[i], ShowModes.NAMES.contains(names[i])));
        }
        return list;
    }

    /**
     * Builds the discrete-quarters dimmer catalog (25/50/75/100), with index 0 reserved as "Off".
     */
    private static List<LightMode> dimmerQuarters() {
        return List.of(new LightMode(0, "Off", false), new LightMode(1, "25%", false), new LightMode(2, "50%", false),
                new LightMode(3, "75%", false), new LightMode(4, "100%", false));
    }
}
