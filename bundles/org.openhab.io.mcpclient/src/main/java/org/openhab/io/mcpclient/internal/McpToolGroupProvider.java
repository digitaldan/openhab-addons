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

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.registry.AbstractProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.tool.ToolAccess;
import org.openhab.core.tool.ToolGroup;
import org.openhab.core.tool.ToolGroupProvider;
import org.osgi.framework.FrameworkUtil;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link McpToolGroupProvider} provides a {@link ToolGroup} for the tools of each MCP server. The
 * {@link McpClientService} adds and removes the groups together with the servers. A group only depends on the id of its
 * server, so it is never updated.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@Component(service = { ToolGroupProvider.class, McpToolGroupProvider.class })
public class McpToolGroupProvider extends AbstractProvider<ToolGroup> implements ToolGroupProvider {

    private static final String UID_PREFIX = "mcp.";

    private final TranslationProvider translationProvider;
    private final Map<String, ToolGroup> groups = new ConcurrentHashMap<>();

    @Activate
    public McpToolGroupProvider(@Reference TranslationProvider translationProvider) {
        this.translationProvider = translationProvider;
    }

    /**
     * Returns the UID of the group of a server.
     *
     * @param serverId the server id
     * @return the UID of the group
     */
    static String uid(String serverId) {
        return UID_PREFIX + serverId;
    }

    @Override
    public Collection<ToolGroup> getAll() {
        return List.copyOf(groups.values());
    }

    /**
     * Creates the group of a server without providing it, so that its access can be set before anybody can use it.
     *
     * @param serverId the server id
     * @return the group
     */
    ToolGroup createGroup(String serverId) {
        return new McpToolGroup(serverId);
    }

    /**
     * Provides the group of a server, unless it is already provided.
     *
     * @param serverId the server id
     */
    void add(String serverId) {
        ToolGroup group = createGroup(serverId);
        if (groups.putIfAbsent(serverId, group) == null) {
            notifyListenersAboutAddedElement(group);
        }
    }

    /**
     * Stops providing the group of a server.
     *
     * @param serverId the server id
     */
    void remove(String serverId) {
        ToolGroup group = groups.remove(serverId);
        if (group != null) {
            notifyListenersAboutRemovedElement(group);
        }
    }

    /**
     * Stops providing all groups.
     */
    void clear() {
        groups.keySet().forEach(this::remove);
    }

    private String text(String key, @Nullable Locale locale, Object... arguments) {
        return Objects.requireNonNullElse(translationProvider
                .getText(FrameworkUtil.getBundle(McpToolGroupProvider.class), key, null, locale, arguments), key);
    }

    private class McpToolGroup implements ToolGroup {
        private final String serverId;

        McpToolGroup(String serverId) {
            this.serverId = serverId;
        }

        @Override
        public String getUID() {
            return uid(serverId);
        }

        @Override
        public String getLabel(@Nullable Locale locale) {
            return text("tool-group.label", locale, serverId);
        }

        @Override
        public String getDescription(@Nullable Locale locale) {
            return text("tool-group.description", locale);
        }

        @Override
        public @Nullable String getSection(@Nullable Locale locale) {
            return text("addon.mcpclient.name", locale);
        }

        // Only an administrator can add the server, and does so to use its tools.
        @Override
        public ToolAccess getDefaultAccess() {
            return ToolAccess.ADMINISTRATORS;
        }
    }
}
