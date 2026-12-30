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
package org.openhab.binding.chatgpt.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.voice.text.interpreter.llm.ToolLoop;

/**
 * Unit tests for {@link ChatGPTHandler}.
 *
 * @author Florian Hotze - Initial contribution
 */
public class ChatGPTHandlerTest {

    private static final ThingUID THING_UID = new ThingUID("chatgpt:account:openai");
    private static final ChannelUID CHANNEL_UID = new ChannelUID(THING_UID, "chat");

    private final Thing thing = mock(Thing.class);
    private final HttpClient httpClient = mock(HttpClient.class);
    private final Request request = mock(Request.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Configuration configuration = new Configuration(Map.of("apiKey", "test-api-key"));
    private ChatGPTHandler handler;

    @BeforeEach
    public void setUp() throws Exception {
        Channel channel = mock(Channel.class);
        when(channel.getConfiguration()).thenReturn(new Configuration());
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getConfiguration()).thenReturn(configuration);
        when(thing.getChannel(CHANNEL_UID)).thenReturn(channel);
        // every request fails, as the tests only look at whether one is made
        when(httpClient.newRequest(any(String.class))).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any())).thenReturn(request);
        when(request.send()).thenThrow(new TimeoutException());
        TranslationProvider translationProvider = mock(TranslationProvider.class);
        handler = new ChatGPTHandler(thing, httpClient, translationProvider, mock(ToolLoop.class));
        handler.setCallback(callback);
    }

    @Test
    public void testInitializeCreatesTheClient() {
        handler.initialize();

        assertNotNull(handler.getApiClient());
    }

    @Test
    public void testInvalidConfigurationReleasesTheClient() {
        initializeAndAwaitModelFetch();

        configuration.put("apiKey", "");
        handler.thingUpdated(thing);

        assertNull(handler.getApiClient());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
    }

    @Test
    public void testInvalidTimeoutReleasesTheClient() {
        initializeAndAwaitModelFetch();

        configuration.put("requestTimeout", 0);
        handler.thingUpdated(thing);

        assertNull(handler.getApiClient());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
    }

    @Test
    public void testDisposeReleasesTheClient() {
        handler.initialize();

        handler.dispose();

        assertNull(handler.getApiClient());
    }

    @Test
    public void testCommandSendsNothingAfterTheConfigurationBecameInvalid() {
        handler.initialize();
        configuration.put("apiKey", "");
        handler.thingUpdated(thing);

        handler.handleCommand(CHANNEL_UID, new StringType("Hello"));

        verify(httpClient, never()).newRequest(endsWith("/chat/completions"));
    }

    // The fetch reports its failure from another thread, so the tests wait for it before they look at the status.
    private void initializeAndAwaitModelFetch() {
        handler.initialize();
        verify(callback, timeout(10000)).statusUpdated(any(),
                argThat(status -> status.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
    }

    private ThingStatusInfo lastStatus() {
        ArgumentCaptor<ThingStatusInfo> status = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeastOnce()).statusUpdated(any(), status.capture());
        return status.getValue();
    }

    @Test
    public void testIsTokenRequiredEndpointForDefaultAndKnownCloudEndpoints() {
        assertTrue(handler.isTokenRequiredEndpoint(null));
        assertTrue(handler.isTokenRequiredEndpoint(""));
        assertTrue(handler.isTokenRequiredEndpoint("  "));
        assertTrue(handler.isTokenRequiredEndpoint("https://api.openai.com/v1"));
        assertTrue(handler.isTokenRequiredEndpoint("https://api.openai.com/v1/chat/completions"));
        assertTrue(handler.isTokenRequiredEndpoint("https://openrouter.ai/api/v1"));
        assertTrue(handler.isTokenRequiredEndpoint("https://api.mistral.ai/v1"));
    }

    @Test
    public void testIsTokenRequiredEndpointForLocalEndpoints() {
        assertFalse(handler.isTokenRequiredEndpoint("http://localhost:11434/v1"));
        assertFalse(handler.isTokenRequiredEndpoint("http://localhost:8080/v1"));
        assertFalse(handler.isTokenRequiredEndpoint("http://192.168.1.100:1234/v1"));
        assertFalse(handler.isTokenRequiredEndpoint("http://modelrunner.local/v1"));
    }
}
