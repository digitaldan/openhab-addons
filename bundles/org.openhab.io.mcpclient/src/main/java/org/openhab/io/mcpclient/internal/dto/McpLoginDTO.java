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
 * The {@link McpLoginDTO} holds the URL to open in the browser to log in to an MCP server.
 *
 * @author Dan Cunningham - Initial contribution
 */
@Schema(name = "McpLogin")
public class McpLoginDTO {
    public String loginUrl;

    public McpLoginDTO() {
    }

    public McpLoginDTO(String loginUrl) {
        this.loginUrl = loginUrl;
    }
}
