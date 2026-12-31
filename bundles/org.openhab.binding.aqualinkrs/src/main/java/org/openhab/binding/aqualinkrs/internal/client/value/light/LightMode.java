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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A single selectable mode of a color/dimmable light.
 *
 * @param index the panel mode index (0 == "Off" for color families)
 * @param displayName the human-readable name shown on the panel
 * @param isShow {@code true} if this is an animated "show" mode
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record LightMode(int index, String displayName, boolean isShow) {

    /** Index value for a mode whose catalog position is unknown (e.g. a name resolved live from the panel). */
    public static final int UNKNOWN_INDEX = -1;

    /**
     * Builds a mode known only by name, with an {@link #UNKNOWN_INDEX}. Used when a colour mode is selected by a name
     * the panel actually serves on its colour page but that is not in the light's pre-baked family catalog (the panel
     * page is the source of truth on the touchscreen, where selection is by label rather than index).
     *
     * @param displayName the mode's display name
     * @return a name-only mode
     */
    public static LightMode named(String displayName) {
        return new LightMode(UNKNOWN_INDEX, displayName, false);
    }
}
