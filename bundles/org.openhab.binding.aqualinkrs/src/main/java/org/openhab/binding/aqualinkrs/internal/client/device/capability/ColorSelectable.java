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
package org.openhab.binding.aqualinkrs.internal.client.device.capability;

import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * A device that supports selecting one of a catalog of color/show modes.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface ColorSelectable extends Device {

    /**
     * @return the light family that defines the available modes.
     */
    LightFamily family();

    /**
     * @return the currently selected mode, if any.
     */
    Optional<LightMode> currentMode();

    /**
     * @return the ordered catalog of modes that may be selected.
     */
    List<LightMode> availableModes();
}
