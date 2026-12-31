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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The kind of device on the panel.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum DeviceKind {
    FILTER_PUMP,
    SPA,
    AUXILIARY,
    POOL_HEATER,
    SPA_HEATER,
    SOLAR_HEATER,
    CHILLER,
    FREEZE_PROTECTION,
    VARIABLE_SPEED_PUMP,
    CHLORINATOR,
    HEATER_UNIT,
    CHEMISTRY_MONITOR,
    CHEMICAL_FEEDER,
    COLOR_LIGHT,
    DIMMABLE_LIGHT,
    VIRTUAL_BUTTON
}
