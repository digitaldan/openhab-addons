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
package org.openhab.binding.aqualinkrs.internal;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link AqualinkRSBindingConstants} class defines common constants, which are
 * used across the whole binding. The channel-group and channel ids mirror the ids declared in
 * {@code OH-INF/thing/thing-types.xml}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class AqualinkRSBindingConstants {

    public static final String BINDING_ID = "aqualinkrs";

    // List of all Thing Type UIDs
    public static final ThingTypeUID THING_TYPE_PANEL = new ThingTypeUID(BINDING_ID, "panel");

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_PANEL);

    // Channel groups
    public static final String GROUP_POOL = "pool";
    public static final String GROUP_SPA = "spa";
    public static final String GROUP_HEATERS = "heaters";
    public static final String GROUP_SWG = "swg";
    public static final String GROUP_CHEM = "chem";
    public static final String GROUP_TEMPS = "temps";
    public static final String GROUP_SYSTEM = "system";
    // Indexed groups: aux1..aux7, auxB1..auxB8, pump1..pump4, light1..light4, scene1..scene6
    public static final String GROUP_AUX_PREFIX = "aux";
    public static final String GROUP_AUXB_PREFIX = "auxB";
    public static final String GROUP_PUMP_PREFIX = "pump";
    public static final String GROUP_LIGHT_PREFIX = "light";
    public static final String GROUP_SCENE_PREFIX = "scene";

    public static final int AUX_COUNT = 7;
    public static final int AUXB_COUNT = 8;
    public static final int PUMP_COUNT = 4;
    public static final int LIGHT_COUNT = 4;
    public static final int SCENE_COUNT = 6;

    // Common channel ids
    public static final String CHANNEL_POWER = "power";
    public static final String CHANNEL_TEMPERATURE = "temperature";
    public static final String CHANNEL_SETPOINT = "setpoint";
    public static final String CHANNEL_STATUS = "status";

    // heaters group
    public static final String CHANNEL_POOL_HEATER = "poolHeater";
    public static final String CHANNEL_SPA_HEATER = "spaHeater";
    public static final String CHANNEL_SOLAR_HEATER = "solarHeater";
    public static final String CHANNEL_ERROR = "error";

    // swg group
    public static final String CHANNEL_ENABLED = "enabled";
    public static final String CHANNEL_PERCENT = "percent";
    public static final String CHANNEL_SALT = "salt";
    public static final String CHANNEL_BOOST = "boost";

    // pump group
    public static final String CHANNEL_RPM = "rpm";
    public static final String CHANNEL_GPM = "gpm";
    public static final String CHANNEL_WATTS = "watts";

    // light group
    public static final String CHANNEL_MODE = "mode";
    /** Config parameter on a light {@code mode} channel selecting the light's family (color/show mode catalog). */
    public static final String CONFIG_LIGHT_FAMILY = "lightFamily";

    // chem group
    public static final String CHANNEL_PH = "ph";
    public static final String CHANNEL_ORP = "orp";

    // temps group
    public static final String CHANNEL_AIR = "air";
    public static final String CHANNEL_FREEZE_SETPOINT = "freezeSetpoint";

    // system group
    public static final String CHANNEL_CONNECTION = "connection";
    public static final String CHANNEL_PANEL_MODEL = "panelModel";
    public static final String CHANNEL_SERVICE_MODE = "serviceMode";
    public static final String CHANNEL_LAST_MESSAGE = "lastMessage";
    public static final String CHANNEL_BATTERY = "battery";
    public static final String CHANNEL_SYNC_TIME = "syncTime";
}
