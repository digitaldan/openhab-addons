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
 * Common base for all command-validation failures raised before a command is lowered to a gateway intent. These are
 * unchecked because a correctly-written caller (one that consults the {@code CapabilityProfile} and device capability
 * interfaces) should never trigger them; they signal a programming error or a stale view of the panel.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public abstract class CommandException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the detail message
     */
    protected CommandException(String message) {
        super(message);
    }
}
