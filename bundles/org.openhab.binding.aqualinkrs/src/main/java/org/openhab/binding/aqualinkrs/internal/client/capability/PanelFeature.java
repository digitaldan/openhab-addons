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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Optional features that a panel may support.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum PanelFeature {
    ONE_TOUCH,
    AQUALINK_TOUCH,
    IAQUALINK_WIFI,
    IAQUALINK_WIFI_V3,
    SERIAL_ADAPTER,
    VARIABLE_SPEED_PUMP,
    CHEMICAL_FEEDER,
    CHEMISTRY_ANALYZER,
    SALT_CHLORINATOR,
    COLOR_LIGHTS,
    DIMMER_LIGHTS,
    VIRTUAL_BUTTONS,
    PUMP_BY_LABEL,
    HEAT_PUMP_CHILLER,
    PC_DOCK,
    COLOR_LIGHTS_OVER_ADAPTER
}
