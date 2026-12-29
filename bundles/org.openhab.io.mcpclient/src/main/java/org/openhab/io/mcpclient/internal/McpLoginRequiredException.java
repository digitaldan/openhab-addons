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
package org.openhab.io.mcpclient.internal;

import java.io.Serial;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link McpLoginRequiredException} is thrown when there is no valid access token for an MCP server, so the user
 * has to log in again.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class McpLoginRequiredException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    McpLoginRequiredException() {
        super("The server needs a new login.");
    }
}
