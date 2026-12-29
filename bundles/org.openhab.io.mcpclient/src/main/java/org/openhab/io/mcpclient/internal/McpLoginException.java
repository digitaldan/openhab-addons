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
import org.eclipse.jdt.annotation.Nullable;

/**
 * The {@link McpLoginException} is thrown when an OAuth login to an MCP server cannot be started or finished. Its
 * message is shown to the user.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpLoginException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    public McpLoginException(String message) {
        super(message);
    }

    public McpLoginException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
