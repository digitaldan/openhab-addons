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
 * The kind of emulated control interface, distinguishing the four panel-side device emulations.
 * <p>
 * These correspond to AqualinkD's emulation types: {@link #KEYPAD} is the AllButton panel ({@code ALLBUTTON}),
 * {@link #THREE_BUTTON} the OneTouch ({@code ONETOUCH}), {@link #TOUCHSCREEN} the AqualinkTouch ({@code IAQTOUCH}) and
 * {@link #HANDHELD} the PDA ({@code AQUAPDA}).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum InterfaceKind {
    /** The AllButton wired keypad (AqualinkD {@code ALLBUTTON}). */
    KEYPAD,
    /** The OneTouch three-button controller (AqualinkD {@code ONETOUCH}). */
    THREE_BUTTON,
    /** The AqualinkTouch touchscreen (AqualinkD {@code IAQTOUCH}). */
    TOUCHSCREEN,
    /** The PDA handheld remote (AqualinkD {@code AQUAPDA}). */
    HANDHELD
}
