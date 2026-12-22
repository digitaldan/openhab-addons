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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.voice.text.interpreter.llm.ToolLoop;

/**
 * Tests for the status and the lifecycle of {@link GeminiHandler}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class GeminiHandlerTest {

    private static final long TIMEOUT_MILLIS = 10000;

    private @NonNullByDefault({}) Request request;
    private @NonNullByDefault({}) Thing thing;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) GeminiHandler handler;

    private static <T> T typedMock(Class<T> clazz) {
        return Objects.requireNonNull(mock(clazz));
    }

    @BeforeEach
    public void setUp() {
        HttpClient httpClient = typedMock(HttpClient.class);
        request = typedMock(Request.class);
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        HttpClientFactory httpClientFactory = typedMock(HttpClientFactory.class);
        when(httpClientFactory.getCommonHttpClient()).thenReturn(httpClient);

        thing = typedMock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("gemini:account:home"));
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("apiKey", "test-api-key")));
        callback = typedMock(ThingHandlerCallback.class);

        handler = new GeminiHandler(thing, httpClientFactory, typedMock(ToolLoop.class),
                typedMock(TranslationProvider.class));
        handler.setCallback(callback);
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    @Test
    public void listedModelsBringTheThingOnline() throws Exception {
        respond(HttpStatus.OK_200, """
                {"models":[{"name":"models/gemini-3-flash","displayName":"Gemini 3 Flash",\
                "supportedGenerationMethods":["generateContent"]}]}""");

        handler.initialize();

        verify(callback, timeout(TIMEOUT_MILLIS)).statusUpdated(eq(thing),
                eq(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null)));
        assertEquals("models/gemini-3-flash", handler.getModels().getFirst().name());
    }

    @Test
    public void rejectedApiKeyIsConfigurationError() throws Exception {
        respond(HttpStatus.BAD_REQUEST_400, """
                {"error":{"code":400,"status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}""");

        assertStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.api-key-rejected");
    }

    @Test
    public void unavailableServiceIsCommunicationError() throws Exception {
        respond(HttpStatus.SERVICE_UNAVAILABLE_503, "{\"error\":{\"code\":503,\"status\":\"UNAVAILABLE\"}}");

        assertStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.communication-error");
    }

    @Test
    public void connectionFailureIsCommunicationError() throws Exception {
        when(request.send()).thenThrow(new TimeoutException("timed out"));

        assertStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.communication-error");
    }

    @Test
    public void otherFailureIsFailedRequest() throws Exception {
        respond(HttpStatus.TOO_MANY_REQUESTS_429, "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}");

        assertStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.request-failed");
    }

    @Test
    public void disposeReleasesTheClient() throws Exception {
        respond(HttpStatus.OK_200, "{\"models\":[]}");
        handler.initialize();
        assertNotNull(handler.getApiClient());
        assertNotNull(handler.getGeminiConfiguration());

        handler.dispose();

        assertNull(handler.getApiClient());
        assertNull(handler.getGeminiConfiguration());
        assertTrue(handler.getModels().isEmpty());
    }

    private void assertStatus(ThingStatusDetail detail, String description) {
        handler.initialize();

        verify(callback, timeout(TIMEOUT_MILLIS)).statusUpdated(eq(thing),
                eq(new ThingStatusInfo(ThingStatus.OFFLINE, detail, description)));
    }

    private void respond(int status, String body) throws Exception {
        ContentResponse response = typedMock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        when(request.send()).thenReturn(response);
    }
}
