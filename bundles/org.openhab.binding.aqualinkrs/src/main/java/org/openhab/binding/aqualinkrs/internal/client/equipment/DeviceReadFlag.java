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
package org.openhab.binding.aqualinkrs.internal.client.equipment;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * One flag per passive equipment decoder. A flag gates whether the corresponding decoder is allowed to observe and emit
 * updates for traffic on the bus.
 * <p>
 * This is the clean Java rename of the AqualinkD {@code read_RS485_devmask} bits (the {@code READ_RSDEV_*} macros
 * driving
 * {@code processJandyPacket} in {@code devices_jandy.c} and the Pentair branch in {@code devices_pentair.c}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum DeviceReadFlag {
    /** Salt-water (chlorine) generator, AqualinkD {@code READ_RSDEV_SWG}. */
    CHLORINATOR,
    /** Jandy ePump, AqualinkD {@code READ_RSDEV_ePUMP}. */
    JANDY_PUMP,
    /** Pentair IntelliFlo variable-speed pump, AqualinkD Pentair branch. */
    PENTAIR_PUMP,
    /** Jandy JXi heater, AqualinkD {@code READ_RSDEV_JXI}. */
    JXI_HEATER,
    /** Jandy LX/LRZ heater, AqualinkD {@code READ_RSDEV_LX}. */
    LX_HEATER,
    /** Jandy chemical feeder, AqualinkD {@code READ_RSDEV_CHEM_FEDR}. */
    CHEM_FEEDER,
    /** Jandy chemistry analyzer (TruSense pH+ORP), AqualinkD {@code READ_RSDEV_CHEM_ANLZ}. */
    CHEM_ANALYZER,
    /** Jandy heat pump / chiller, AqualinkD {@code READ_RSDEV_HPUMP}. */
    HEAT_PUMP,
    /** Jandy infinite (watercolor) light, AqualinkD {@code READ_RSDEV_JLIGHT}. */
    INFINITE_LIGHT
}
