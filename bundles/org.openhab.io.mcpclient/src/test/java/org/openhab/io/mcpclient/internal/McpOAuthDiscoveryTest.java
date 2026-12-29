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

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.io.mcpclient.internal.McpOAuthDiscovery.Challenge;

/**
 * Tests for the parts of {@link McpOAuthDiscovery} that need no server.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpOAuthDiscoveryTest {

    @Test
    public void readsTheChallenge() {
        Challenge challenge = Challenge.parse("Bearer resource_metadata=\"https://mcp.example.com/.well-known/"
                + "oauth-protected-resource/mcp\", scope=\"files:read files:write\", error=insufficient_scope");

        assertEquals("https://mcp.example.com/.well-known/oauth-protected-resource/mcp", challenge.resourceMetadata());
        assertEquals("files:read files:write", challenge.scope());
        assertEquals("insufficient_scope", challenge.error());
    }

    @Test
    public void readsEscapedQuotesAndIgnoresUnknownParameters() {
        Challenge challenge = Challenge.parse("Bearer realm=\"a \\\"quoted\\\" realm\", scope=\"read\"");

        assertEquals("read", challenge.scope());
        assertNull(challenge.resourceMetadata());
        assertNull(challenge.error());
    }

    @Test
    public void readsNoChallenge() {
        assertEquals(Challenge.NONE, Challenge.parse(null));
        assertEquals(Challenge.NONE, Challenge.parse("Bearer"));
        assertNull(Challenge.parse("Bearer scope=\"\"").scope());
    }

    @Test
    public void makesTheServerUrlCanonical() {
        assertEquals("https://mcp.example.com/mcp",
                McpOAuthDiscovery.canonical(URI.create("HTTPS://MCP.Example.com:443/mcp?key=secret#part")));
        assertEquals("http://127.0.0.1:3000/mcp", McpOAuthDiscovery.canonical(URI.create("http://127.0.0.1:3000/mcp")));
        assertEquals("https://mcp.example.com", McpOAuthDiscovery.canonical(URI.create("https://mcp.example.com")));
    }

    @Test
    public void knowsLoopbackHosts() {
        assertTrue(McpOAuthDiscovery.isLoopback(URI.create("http://localhost:8080/cb")));
        assertTrue(McpOAuthDiscovery.isLoopback(URI.create("http://127.0.0.1/cb")));
        assertTrue(McpOAuthDiscovery.isLoopback(URI.create("http://[::1]/cb")));
        assertFalse(McpOAuthDiscovery.isLoopback(URI.create("http://192.168.1.10:8080/cb")));
    }
}
