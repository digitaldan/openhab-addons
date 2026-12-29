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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link McpServerStatus} enum lists the states of the connection to an MCP server.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum McpServerStatus {
    /** The server is not enabled. */
    DISABLED,
    /** The client is connecting, or listing the tools of the server for the first time. */
    CONNECTING,
    /** The tools of the server have been listed. */
    CONNECTED,
    /** The server needs an OAuth login. The client does not try again until the user logs in. */
    LOGIN_REQUIRED,
    /** The client cannot connect or lost the connection, and tries again later. */
    ERROR
}
