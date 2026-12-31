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
package org.openhab.binding.aqualinkrs.internal.client;

import java.time.Duration;
import java.util.EnumSet;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.equipment.DeviceReadFlag;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Immutable configuration for a {@link ClientFacade}: which control interface to emulate on the bus, which passive
 * equipment decoders to enable, the temperature-unit hint used when programming setpoints, the inter-frame write delay,
 * and the reader-thread reconnect backoff.
 * <p>
 * This is the single knob bag the {@link ClientFacade} reads to assemble the active
 * {@link org.openhab.binding.aqualinkrs.internal.client.iface.ControlInterface}, the
 * {@link org.openhab.binding.aqualinkrs.internal.client.equipment.EquipmentDecoderRegistry} and the
 * {@link BusEngine}.
 *
 * @param activeInterface the control interface this client emulates on the bus
 * @param readDevices the set of passive equipment decoders to enable
 * @param temperatureUnit the temperature-unit hint used to render setpoint values when programming the panel
 * @param frameDelay the delay applied before each outbound write (a quiet gap the panel master expects between frames)
 * @param reconnectBackoff the wait between reader-thread reconnect attempts after a link error
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record ClientSettings(InterfaceKind activeInterface, EnumSet<DeviceReadFlag> readDevices,
        TemperatureUnit temperatureUnit, Duration frameDelay, Duration reconnectBackoff, int emulatedAddress,
        boolean enableIaqualink) {

    /** The default inter-frame write delay (the panel master expects a short quiet gap before a reply). */
    public static final Duration DEFAULT_FRAME_DELAY = Duration.ofMillis(0);

    /** The default reconnect backoff used by the reader thread after a link error. */
    public static final Duration DEFAULT_RECONNECT_BACKOFF = Duration.ofSeconds(5);

    /**
     * Sentinel {@link #emulatedAddress()} meaning "emulate the whole address range of the active interface". Use a
     * specific address instead when a real device already occupies one of the range's slots (e.g. a physical
     * AqualinkTouch at 0x33), so the client only answers an unused slot.
     */
    public static final int AUTO_ADDRESS = -1;

    /**
     * Defensively copies the read-flag set so callers cannot mutate it after construction.
     *
     * @param activeInterface the control interface this client emulates
     * @param readDevices the passive equipment decoders to enable
     * @param temperatureUnit the temperature-unit hint
     * @param frameDelay the inter-frame write delay
     * @param reconnectBackoff the reconnect backoff
     * @param emulatedAddress the single bus address to emulate, or {@link #AUTO_ADDRESS} for the whole range
     * @param enableIaqualink register an iAqualink device and actively request the binary status (for panels with no
     *            gateway); {@code false} = passive eavesdrop only (never claims the 0xa0-0xa3 range)
     */
    public ClientSettings {
        readDevices = EnumSet.copyOf(readDevices);
    }

    /**
     * Default settings for the given interface: every passive decoder enabled, Fahrenheit, no frame delay, and the
     * default reconnect backoff.
     *
     * @param activeInterface the control interface to emulate
     * @return default {@link ClientSettings}
     */
    public static ClientSettings defaults(InterfaceKind activeInterface) {
        return new ClientSettings(activeInterface, EnumSet.allOf(DeviceReadFlag.class), TemperatureUnit.FAHRENHEIT,
                DEFAULT_FRAME_DELAY, DEFAULT_RECONNECT_BACKOFF, AUTO_ADDRESS, false);
    }

    /**
     * Default settings for the given interface restricted to a chosen set of passive decoders.
     *
     * @param activeInterface the control interface to emulate
     * @param readDevices the passive equipment decoders to enable
     * @return default {@link ClientSettings} with the given read flags
     */
    public static ClientSettings defaults(InterfaceKind activeInterface, EnumSet<DeviceReadFlag> readDevices) {
        return new ClientSettings(activeInterface, readDevices, TemperatureUnit.FAHRENHEIT, DEFAULT_FRAME_DELAY,
                DEFAULT_RECONNECT_BACKOFF, AUTO_ADDRESS, false);
    }

    /**
     * Default settings for the given interface, decoders and a specific emulated address.
     *
     * @param activeInterface the control interface to emulate
     * @param readDevices the passive equipment decoders to enable
     * @param emulatedAddress the single bus address to emulate, or {@link #AUTO_ADDRESS} for the whole range
     * @return default {@link ClientSettings} with the given read flags and emulated address
     */
    public static ClientSettings defaults(InterfaceKind activeInterface, EnumSet<DeviceReadFlag> readDevices,
            int emulatedAddress) {
        return new ClientSettings(activeInterface, readDevices, TemperatureUnit.FAHRENHEIT, DEFAULT_FRAME_DELAY,
                DEFAULT_RECONNECT_BACKOFF, emulatedAddress, false);
    }
}
