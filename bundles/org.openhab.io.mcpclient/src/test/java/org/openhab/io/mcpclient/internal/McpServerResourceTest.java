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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.URI;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.tool.ToolAccess;
import org.openhab.io.mcpclient.internal.McpClientService.ServerInfo;
import org.openhab.io.mcpclient.internal.McpClientService.ServerUpdate;
import org.openhab.io.mcpclient.internal.dto.McpServerDTO;
import org.openhab.io.mcpclient.internal.dto.McpServerUpdateDTO;

import jakarta.ws.rs.core.Response;

/**
 * Tests for {@link McpServerResource}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpServerResourceTest {

    private static final String URL = "http://localhost/mcp";

    private final McpClientService service = mock(McpClientService.class);
    private final McpServerResource resource = new McpServerResource(service);

    @BeforeEach
    public void setUp() {
        when(service.putServer(anyString(), any())).thenAnswer(invocation -> {
            ToolAccess access = invocation.getArgument(1, ServerUpdate.class).access();
            return new ServerInfo(new McpServerConfig("search", URI.create(URL), true, false, null, null, null),
                    access == null ? ToolAccess.ADMINISTRATORS : access, McpServerStatus.CONNECTING, null, 0, false);
        });
    }

    @ParameterizedTest
    @EnumSource(ToolAccess.class)
    public void setsTheAccess(ToolAccess access) {
        Response response = put(access.name());

        assertEquals(200, response.getStatus());
        verify(service).putServer("search", new ServerUpdate(URL, true, access, false, null, null, null));
        assertEquals(access.name(), ((McpServerDTO) response.getEntity()).access);
    }

    @Test
    public void theAccessMayBeMissing() {
        Response response = put(null);

        assertEquals(200, response.getStatus());
        verify(service).putServer("search", new ServerUpdate(URL, true, null, false, null, null, null));
        assertEquals("ADMINISTRATORS", ((McpServerDTO) response.getEntity()).access);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "FULL", "everyone", "true" })
    public void refusesAnUnknownAccess(String access) {
        assertEquals(400, put(access).getStatus());
        verifyNoInteractions(service);
    }

    private Response put(@Nullable String access) {
        McpServerUpdateDTO update = new McpServerUpdateDTO();
        update.url = URL;
        update.enabled = true;
        update.access = access;
        return resource.putServer("search", update);
    }
}
