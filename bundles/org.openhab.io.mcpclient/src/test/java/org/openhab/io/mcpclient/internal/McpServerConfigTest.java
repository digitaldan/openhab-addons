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

import com.google.gson.Gson;

/**
 * Tests for {@link McpServerConfig}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpServerConfigTest {

    @Test
    public void toStringHidesTheSecrets() {
        String text = new McpServerConfig("search", URI.create("http://localhost/mcp"), true, false, "token-secret",
                "client", "client-secret").toString();

        assertFalse(text.contains("secret"), text);
        assertTrue(text.contains("search"));
        assertTrue(text.contains("client"));
    }

    @Test
    public void loadsAStoredServerWithTheOldSharedField() {
        McpServerConfig config = new Gson().fromJson("""
                {"id":"search","url":"http://localhost/mcp","enabled":true,"shared":true,"alwaysConfirm":true}""",
                McpServerConfig.class);

        assertEquals(new McpServerConfig("search", URI.create("http://localhost/mcp"), true, true, null, null, null),
                config);
    }
}
