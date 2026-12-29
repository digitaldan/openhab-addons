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
 * The {@link McpServerDTO} describes an MCP server and the state of its connection. Secrets are never returned, only
 * whether they are set.
 *
 * @author Dan Cunningham - Initial contribution
 */
@Schema(name = "McpServer")
public class McpServerDTO {
    public String id;
    public String url;
    public boolean enabled;
    @Schema(allowableValues = { "OFF", "EVERYONE", "USERS",
            "ADMINISTRATORS" }, description = "who can use the tools of the server")
    public String access;
    public boolean alwaysConfirm;
    public String clientId;
    public boolean tokenSet;
    public boolean clientSecretSet;
    public boolean loggedIn;
    @Schema(allowableValues = { "DISABLED", "CONNECTING", "CONNECTED", "LOGIN_REQUIRED", "ERROR" })
    public String status;
    public String statusMessage;
    public int toolCount;
}
