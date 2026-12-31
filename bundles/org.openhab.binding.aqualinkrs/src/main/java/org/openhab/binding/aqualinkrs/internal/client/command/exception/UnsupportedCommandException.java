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
package org.openhab.binding.aqualinkrs.internal.client.command.exception;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Thrown when a command cannot be performed because the discovered panel does not advertise the required
 * {@code PanelFeature} (e.g. setting a variable-speed on a panel revision that predates VSP support), or when the
 * targeted device does not exist.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class UnsupportedCommandException extends CommandException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the detail message
     */
    public UnsupportedCommandException(String message) {
        super(message);
    }
}
