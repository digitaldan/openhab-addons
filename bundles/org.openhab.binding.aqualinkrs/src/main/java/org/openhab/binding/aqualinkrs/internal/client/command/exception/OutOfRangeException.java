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
 * Thrown when a command carries a value outside the range the targeted device accepts (e.g. a setpoint beyond the
 * heater's min/max, or a pump speed outside its rated RPM band).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class OutOfRangeException extends CommandException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the detail message
     */
    public OutOfRangeException(String message) {
        super(message);
    }
}
