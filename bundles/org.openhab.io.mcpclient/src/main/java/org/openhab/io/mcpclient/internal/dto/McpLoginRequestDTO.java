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
 * The {@link McpLoginRequestDTO} starts an OAuth login to an MCP server.
 *
 * @author Dan Cunningham - Initial contribution
 */
@Schema(name = "McpLoginRequest")
public class McpLoginRequestDTO {
    @Schema(description = "the address of the Main UI page that finishes the login, on the address the user is using")
    public String callbackUrl;
}
