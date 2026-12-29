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

import java.io.IOException;
import java.io.InputStream;
import java.text.MessageFormat;
import java.util.Objects;
import java.util.Properties;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.tool.ToolAccess;
import org.openhab.core.tool.ToolGroup;

/**
 * Tests for {@link McpToolGroupProvider}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpToolGroupProviderTest {

    @Test
    public void describesTheGroupOfAServer() throws IOException {
        Properties texts = new Properties();
        try (InputStream stream = Objects
                .requireNonNull(McpToolGroupProvider.class.getResourceAsStream("/OH-INF/i18n/mcpclient.properties"))) {
            texts.load(stream);
        }
        TranslationProvider translationProvider = mock(TranslationProvider.class);
        when(translationProvider.getText(any(), anyString(), any(), any(), any(Object[].class)))
                .thenAnswer(invocation -> MessageFormat.format(texts.getProperty(invocation.getArgument(1)),
                        invocation.getArguments().length > 4 ? invocation.getArgument(4) : ""));

        ToolGroup group = new McpToolGroupProvider(translationProvider).createGroup("search");

        assertEquals("mcp.search", group.getUID());
        assertEquals("MCP server: search", group.getLabel(null));
        assertEquals("Use the tools of this MCP server.", group.getDescription(null));
        assertEquals("Model Context Protocol (MCP) Client", group.getSection(null));
        assertEquals(ToolAccess.ADMINISTRATORS, group.getDefaultAccess());
        assertFalse(group.isAdministratorsOnly());
        assertFalse(group.hasToolAccess());
    }
}
