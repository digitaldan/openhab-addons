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

import java.net.URI;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The {@link McpServerConfig} record holds the configuration of an MCP server, as it is stored.
 *
 * @author Dan Cunningham - Initial contribution
 *
 * @param id the server id, used in the UIDs and tags of its tools
 * @param url the URL of the Streamable HTTP endpoint of the server
 * @param enabled whether the client connects to the server
 * @param shared whether every user may use the tools of the server, or only administrators with full access
 * @param alwaysConfirm whether all tools of the server are treated as risky, whatever the server says about them
 * @param token the bearer token sent to the server, or {@code null} to send none or to log in with OAuth
 * @param clientId the OAuth client id to log in with, or {@code null} to find one
 * @param clientSecret the secret of the OAuth client id, or {@code null} if it has none
 */
@NonNullByDefault
record McpServerConfig(String id, URI url, boolean enabled, boolean shared, boolean alwaysConfirm,
        @Nullable String token, @Nullable String clientId, @Nullable String clientSecret) {

    /**
     * Returns a string without the token and the client secret, so that they never end up in a log.
     */
    @Override
    public String toString() {
        return "McpServerConfig[id=" + id + ", url=" + url + ", enabled=" + enabled + ", shared=" + shared
                + ", alwaysConfirm=" + alwaysConfirm + ", clientId=" + clientId + "]";
    }
}
