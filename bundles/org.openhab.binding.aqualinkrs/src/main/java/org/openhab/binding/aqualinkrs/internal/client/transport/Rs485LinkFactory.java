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
package org.openhab.binding.aqualinkrs.internal.client.transport;

import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Factory that opens {@link Rs485Link}s from {@link LinkSettings}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface Rs485LinkFactory {

    /**
     * Opens a new link with the given settings.
     *
     * @param settings the link settings
     * @return an open {@link Rs485Link}
     * @throws IOException if the link cannot be opened
     */
    Rs485Link open(LinkSettings settings) throws IOException;
}
