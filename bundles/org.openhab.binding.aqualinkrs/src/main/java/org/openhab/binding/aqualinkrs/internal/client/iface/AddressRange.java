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
package org.openhab.binding.aqualinkrs.internal.client.iface;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * An inclusive range of RS485 device addresses that an emulated control interface may answer to.
 * <p>
 * The four-address ranges follow AqualinkD's {@code rs_devices.h}: AllButton {@code 0x08-0x0B}, AqualinkTouch
 * {@code 0x30-0x33}, OneTouch {@code 0x40-0x43}, RS Serial Adapter {@code 0x48-0x49}, PDA {@code 0x60-0x63} and
 * iAqualink {@code 0xA0-0xA3}.
 *
 * @param low the inclusive low address
 * @param high the inclusive high address
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record AddressRange(int low, int high) {

    /** The AllButton keypad address range {@code 0x08-0x0B}. */
    public static final AddressRange ALL_BUTTON = new AddressRange(0x08, 0x0B);

    /** The AqualinkTouch touchscreen address range {@code 0x30-0x33}. */
    public static final AddressRange AQUALINK_TOUCH = new AddressRange(0x30, 0x33);

    /** The OneTouch address range {@code 0x40-0x43}. */
    public static final AddressRange ONE_TOUCH = new AddressRange(0x40, 0x43);

    /** The RS Serial Adapter address range {@code 0x48-0x49}. */
    public static final AddressRange RS_SERIAL_ADAPTER = new AddressRange(0x48, 0x49);

    /** The PDA handheld address range {@code 0x60-0x63}. */
    public static final AddressRange PDA = new AddressRange(0x60, 0x63);

    /** The iAqualink address range {@code 0xA0-0xA3}. */
    public static final AddressRange IAQUALINK = new AddressRange(0xA0, 0xA3);

    public AddressRange {
        if (low > high) {
            throw new IllegalArgumentException("low (" + low + ") must not exceed high (" + high + ")");
        }
    }

    /**
     * @param address the address to test
     * @return {@code true} if {@code address} is within this inclusive range
     */
    public boolean contains(int address) {
        return address >= low && address <= high;
    }
}
