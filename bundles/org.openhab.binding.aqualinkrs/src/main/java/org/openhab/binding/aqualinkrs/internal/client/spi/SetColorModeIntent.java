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
package org.openhab.binding.aqualinkrs.internal.client.spi;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * Intent to set the color mode of a color light.
 *
 * @param target the light to control
 * @param modeIndex the light mode index within the light's family catalog (kept for keypad/AllButton lowering, which
 *            selects a mode by repeated index ticks)
 * @param modeName the mode's display name, matched against the colour page's button labels by the touchscreen lowering
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record SetColorModeIntent(DeviceId target, int modeIndex, String modeName) implements GatewayIntent {
}
