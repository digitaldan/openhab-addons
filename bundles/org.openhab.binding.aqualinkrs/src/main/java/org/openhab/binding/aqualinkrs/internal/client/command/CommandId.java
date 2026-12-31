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
package org.openhab.binding.aqualinkrs.internal.client.command;

import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A unique identifier correlating a submitted command with its eventual outcome.
 *
 * @param value the underlying UUID
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record CommandId(UUID value) {

    /**
     * @return a new, randomly generated command id.
     */
    public static CommandId random() {
        return new CommandId(UUID.randomUUID());
    }
}
