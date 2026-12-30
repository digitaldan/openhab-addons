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
package org.openhab.io.mcpclient.internal.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The {@link McpServerUpdateDTO} holds the settings of an MCP server to add or change. For the token and the client
 * secret, an empty string removes the stored value. {@code null} keeps it, unless the scheme, host or port of the URL
 * changes or, for the client secret, the client id.
 *
 * @author Dan Cunningham - Initial contribution
 */
@Schema(name = "McpServerUpdate")
public class McpServerUpdateDTO {
    public String url;
    public boolean enabled;
    @Schema(allowableValues = { "OFF", "EVERYONE", "USERS",
            "ADMINISTRATORS" }, description = "who can use the tools of the server; when missing, a new server gets the default and an existing one keeps its access unless the scheme, host or port of the URL changes")
    public String access;
    public boolean alwaysConfirm;
    public String clientId;
    @Schema(description = "null keeps the stored token unless the scheme, host or port of the URL changes, an empty string removes it")
    public String token;
    @Schema(description = "null keeps the stored client secret unless the scheme, host or port of the URL or the client id changes, an empty string removes it")
    public String clientSecret;
}
