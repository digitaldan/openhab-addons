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
 * The {@link McpLoginCallbackDTO} holds the parameters that the authorization server sent to the callback page.
 *
 * @author Dan Cunningham - Initial contribution
 */
@Schema(name = "McpLoginCallback")
public class McpLoginCallbackDTO {
    public String code;
    public String state;
    public String iss;
    public String error;
    @Schema(description = "the error_description parameter")
    public String errorDescription;
}
