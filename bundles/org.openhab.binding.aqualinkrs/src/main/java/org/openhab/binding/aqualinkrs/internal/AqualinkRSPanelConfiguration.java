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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link AqualinkRSPanelConfiguration} class contains fields mapping the panel bridge configuration parameters
 * declared in {@code OH-INF/thing/thing-types.xml}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class AqualinkRSPanelConfiguration {

    /** Serial device path (e.g. {@code /dev/ttyUSB0}) or a serial-over-tcp URL (e.g. {@code tcp://host:port}). */
    public String connection = "";
    /**
     * Control interface to emulate: {@code auto}, {@code allbutton}, {@code onetouch}, {@code iaqtouch} or {@code pda}.
     */
    public String controlInterface = "auto";
    /** Temperature unit reported by the panel: {@code C} or {@code F}. */
    public String tempUnit = "F";
    /** Optional hex override for the emulated device id on the RS bus. */
    public String deviceId = "";
    /** Read salt-water generator (chlorinator) data. */
    public boolean readChlorinator = true;
    /** Read variable-speed pump data. */
    public boolean readPumps = true;
    /** Read heater data. */
    public boolean readHeaters = true;
    /** Read chemistry (pH/ORP) data. */
    public boolean readChemistry = true;
    /** Read light data. */
    public boolean readLights = true;
    /** Delay in milliseconds before replying to a poll on the RS bus. */
    public int frameDelay = 0;
    /**
     * Register an iAqualink device on the bus and actively request the binary status (0x70/0x71/0x72) ourselves, for
     * panels that have NO iAqualink/web-connect gateway to elicit it. Default {@code false}: we passively eavesdrop the
     * status a gateway already requests. Enable ONLY when no gateway is present - the iAqualink protocol uses the
     * 0xa0-0xa3 address range, so registering while a real gateway is online collides with it and knocks it offline.
     * When enabled the binding requests faithfully (after the touchscreen startup handshake, paced like AqualinkD).
     */
    public boolean enableIaqualink = false;
}
