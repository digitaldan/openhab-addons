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

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Dictionary;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.tool.ToolAccess;
import org.openhab.core.tool.ToolGroup;
import org.openhab.core.tool.ToolGroupProvider;
import org.openhab.core.tool.internal.ToolGroupRegistryImpl;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

/**
 * Core's registry of the tool groups with a configuration in memory.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class TestToolGroupRegistry extends ToolGroupRegistryImpl {

    private final Dictionary<String, Object> properties;
    /** Called before an access is stored. */
    volatile Consumer<@Nullable ToolAccess> onSetAccess = access -> {
    };

    TestToolGroupRegistry(ToolGroupProvider provider) {
        this(provider, new Hashtable<>());
    }

    private TestToolGroupRegistry(ToolGroupProvider provider, Dictionary<String, Object> properties) {
        super(configurationAdmin(properties), Map.of());
        this.properties = properties;
        addProvider(provider);
    }

    @Override
    public synchronized void setAccess(ToolGroup group, @Nullable ToolAccess access) {
        onSetAccess.accept(access);
        super.setAccess(group, access);
    }

    /**
     * Returns the stored access by the UID of the group.
     */
    Map<String, Object> stored() {
        Map<String, Object> stored = new HashMap<>();
        properties.keys().asIterator().forEachRemaining(key -> stored.put(key, properties.get(key)));
        return stored;
    }

    private static ConfigurationAdmin configurationAdmin(Dictionary<String, Object> properties) {
        Configuration configuration = mock(Configuration.class);
        when(configuration.getProperties()).thenReturn(properties);
        ConfigurationAdmin configurationAdmin = mock(ConfigurationAdmin.class);
        try {
            when(configurationAdmin.getConfiguration(anyString(), isNull())).thenReturn(configuration);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return configurationAdmin;
    }
}
