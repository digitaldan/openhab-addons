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
package org.openhab.binding.gemini.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiModel;
import org.openhab.core.config.core.ParameterOption;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link GeminiModelOptionProvider}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class GeminiModelOptionProviderTest {

    private final GeminiModelOptionProvider provider = new GeminiModelOptionProvider();

    @BeforeEach
    public void setUp() {
        Thing thing = Objects.requireNonNull(mock(Thing.class));
        when(thing.getUID()).thenReturn(new ThingUID("gemini:account:home"));
        GeminiHandler handler = Objects.requireNonNull(mock(GeminiHandler.class));
        when(handler.getThing()).thenReturn(thing);
        when(handler.getModels()).thenReturn(List.of(
                new GeminiModel("models/gemini-3-flash", null, "Gemini 3 Flash", null, List.of("generateContent"))));
        provider.setThingHandler(handler);
    }

    @Test
    public void ownThingAndChannelsGetTheModels() {
        assertModels(provider.getParameterOptions(URI.create("thing:gemini:account:home"), "model", null, null));
        assertModels(provider.getParameterOptions(URI.create("channel:gemini:account:home:chat"), "model", null, null));
    }

    @Test
    public void otherThingsAndTypesGetNoOptions() {
        assertNull(provider.getParameterOptions(URI.create("thing:gemini:account:office"), "model", null, null));
        assertNull(provider.getParameterOptions(URI.create("channel:gemini:account:office:chat"), "model", null, null));
        assertNull(provider.getParameterOptions(URI.create("thing-type:gemini:account"), "model", null, null));
        assertNull(provider.getParameterOptions(URI.create("channel-type:gemini:chat"), "model", null, null));
        assertNull(provider.getParameterOptions(URI.create("channel:invalid"), "model", null, null));
    }

    @Test
    public void otherParametersGetNoOptions() {
        assertNull(provider.getParameterOptions(URI.create("thing:gemini:account:home"), "temperature", null, null));
    }

    private static void assertModels(@Nullable Collection<ParameterOption> options) {
        List<ParameterOption> list = List.copyOf(Objects.requireNonNull(options));
        assertEquals(1, list.size());
        assertEquals("gemini-3-flash", list.getFirst().getValue());
        assertEquals("Gemini 3 Flash", list.getFirst().getLabel());
    }
}
