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
package org.openhab.binding.gemini.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.gemini.internal.api.GeminiApiException.Reason;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiThinkingLevel;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests for the requests, retries and error handling of {@link GeminiApiClient}.
 *
 * @author Christian Heldt - Initial contribution
 * @author Dan Cunningham - Test the retries and the error reasons
 */
@NonNullByDefault
public class GeminiApiClientTest {

    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final String PROMPT = "Which lamps in the living room are on?";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String RESPONSE_JSON = """
            {"candidates":[{"content":{"role":"model","parts":[{"text":"Lamp1 is on."}]}}]}""";
    private static final String THINKING_LEVEL_NOT_SUPPORTED_ERROR_JSON = """
            {"error":{"code":400,"message":"Thinking level is not supported for this model.","status":"INVALID_ARGUMENT"}}""";
    private static final String INVALID_THINKING_LEVEL_ERROR_JSON = """
            {"error": {"code": 400,"message": "Thinking level MINIMAL is not supported for this model. Please retry with other thinking level.","status": "INVALID_ARGUMENT"}}""";
    private static final String API_KEY_INVALID_ERROR_JSON = """
            {"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT",
            "details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}""";
    private static final String UNAVAILABLE_ERROR_JSON = """
            {"error":{"code":503,"message":"The model is overloaded. Please try again later.","status":"UNAVAILABLE"}}""";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private @NonNullByDefault({}) HttpClient httpClient;
    private @NonNullByDefault({}) Request request;
    private @NonNullByDefault({}) GeminiApiClient apiClient;

    private static <T> T typedMock(Class<T> clazz) {
        return Objects.requireNonNull(mock(clazz));
    }

    @BeforeEach
    public void setUp() throws Exception {
        httpClient = typedMock(HttpClient.class);
        request = typedMock(Request.class);

        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any(Request.Content.class))).thenReturn(request);
        ContentResponse ok = response(HttpStatus.OK_200, RESPONSE_JSON);
        when(request.send()).thenReturn(ok);

        apiClient = new GeminiApiClient(httpClient, "test-api-key", 0);
    }

    @Test
    public void thinkingLevelNotSupportedRetriesWithoutThinkingConfigAndCaches() throws Exception {
        ContentResponse errorResponse = response(HttpStatus.BAD_REQUEST_400, THINKING_LEVEL_NOT_SUPPORTED_ERROR_JSON);
        ContentResponse successResponse = response(HttpStatus.OK_200, RESPONSE_JSON);

        // the model rejects the thinking level, so the request is sent again without it
        when(request.send()).thenReturn(errorResponse).thenReturn(successResponse);
        apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, GeminiThinkingLevel.LOW, null);

        // the model is remembered, so the thinking level is left out right away
        apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, GeminiThinkingLevel.LOW, null);

        // other models still get the thinking level
        apiClient.sendPrompt(MODEL + "-v2", PROMPT, null, null, null, null, GeminiThinkingLevel.MEDIUM, null);

        List<JsonNode> bodies = requestBodies(4);
        assertTrue(bodies.get(0).get("generationConfig").has("thinkingConfig"));
        assertFalse(bodies.get(1).get("generationConfig").has("thinkingConfig"));
        assertFalse(bodies.get(2).get("generationConfig").has("thinkingConfig"));
        assertTrue(bodies.get(3).get("generationConfig").has("thinkingConfig"));
    }

    @Test
    public void unsupportedThinkingLevelValueFailsWithoutRetry() throws Exception {
        ContentResponse errorResponse = response(HttpStatus.BAD_REQUEST_400, INVALID_THINKING_LEVEL_ERROR_JSON);
        when(request.send()).thenReturn(errorResponse);

        GeminiApiException e = assertThrows(GeminiApiException.class,
                () -> apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, GeminiThinkingLevel.MINIMAL, null));

        assertEquals(Reason.THINKING_LEVEL_NOT_SUPPORTED, e.getReason());
        verify(request, times(1)).send();
    }

    @Test
    public void thinkingLevelErrorWithoutThinkingConfigFailsInsteadOfLooping() throws Exception {
        ContentResponse errorResponse = response(HttpStatus.BAD_REQUEST_400, THINKING_LEVEL_NOT_SUPPORTED_ERROR_JSON);
        when(request.send()).thenReturn(errorResponse);

        // a request without thinking config used to be sent again and again
        GeminiApiException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(GeminiApiException.class,
                () -> apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, null, null)));

        assertEquals(Reason.THINKING_NOT_SUPPORTED, e.getReason());
        verify(request, times(1)).send();
    }

    @Test
    public void thinkingLevelErrorIsNotRetriedTwice() throws Exception {
        ContentResponse errorResponse = response(HttpStatus.BAD_REQUEST_400, THINKING_LEVEL_NOT_SUPPORTED_ERROR_JSON);
        when(request.send()).thenReturn(errorResponse);

        GeminiApiException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(GeminiApiException.class,
                () -> apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, GeminiThinkingLevel.LOW, null)));

        assertEquals(Reason.THINKING_NOT_SUPPORTED, e.getReason());
        verify(request, times(2)).send();
    }

    @Test
    public void serviceUnavailableIsRetriedTwice() throws Exception {
        ContentResponse errorResponse = response(HttpStatus.SERVICE_UNAVAILABLE_503, UNAVAILABLE_ERROR_JSON);
        when(request.send()).thenReturn(errorResponse);

        GeminiApiException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(GeminiApiException.class,
                () -> apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, null, null)));

        assertEquals(Reason.UNAVAILABLE, e.getReason());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE_503, e.getHttpStatus());
        verify(request, times(3)).send();
    }

    @Test
    public void serviceUnavailableRecoversOnRetry() throws Exception {
        ContentResponse errorResponse = response(HttpStatus.SERVICE_UNAVAILABLE_503, UNAVAILABLE_ERROR_JSON);
        ContentResponse successResponse = response(HttpStatus.OK_200, RESPONSE_JSON);
        when(request.send()).thenReturn(errorResponse).thenReturn(successResponse);

        String text = apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, null, null).getFirstText();

        assertEquals("Lamp1 is on.", text);
        verify(request, times(2)).send();
    }

    @Test
    public void errorResponsesGiveTheirReason() throws Exception {
        assertReason(Reason.AUTHENTICATION, HttpStatus.BAD_REQUEST_400, API_KEY_INVALID_ERROR_JSON);
        assertReason(Reason.AUTHENTICATION, HttpStatus.FORBIDDEN_403,
                "{\"error\":{\"code\":403,\"status\":\"PERMISSION_DENIED\"}}");
        assertReason(Reason.MODEL_NOT_FOUND, HttpStatus.NOT_FOUND_404,
                "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\"}}");
        assertReason(Reason.RATE_LIMITED, HttpStatus.TOO_MANY_REQUESTS_429,
                "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}");
        assertReason(Reason.RATE_LIMITED, HttpStatus.PAYMENT_REQUIRED_402, "{\"error\":{\"code\":402}}");
        assertReason(Reason.RATE_LIMITED, HttpStatus.BAD_REQUEST_400,
                "{\"error\":{\"code\":400,\"message\":\"Quota exceeded\",\"status\":\"RESOURCE_EXHAUSTED\"}}");
        assertReason(Reason.UNAVAILABLE, HttpStatus.INTERNAL_SERVER_ERROR_500,
                "{\"error\":{\"code\":500,\"status\":\"INTERNAL\"}}");
        assertReason(Reason.REJECTED, HttpStatus.BAD_REQUEST_400,
                "{\"error\":{\"code\":400,\"message\":\"Invalid JSON payload\",\"status\":\"INVALID_ARGUMENT\"}}");
        assertReason(Reason.REJECTED, HttpStatus.BAD_REQUEST_400, "<html>Bad Request</html>");
    }

    @Test
    public void unknownThinkingLevelErrorKeepsTheLevel() throws Exception {
        ContentResponse errorResponse = response(HttpStatus.BAD_REQUEST_400, """
                {"error":{"code":400,"message":"The thinking level must be set together with the budget.",\
                "status":"INVALID_ARGUMENT"}}""");
        when(request.send()).thenReturn(errorResponse);

        GeminiApiException e = assertThrows(GeminiApiException.class,
                () -> apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, GeminiThinkingLevel.LOW, null));

        assertEquals(Reason.REJECTED, e.getReason());
        verify(request, times(1)).send();
    }

    @Test
    public void connectionFailureIsUnreachable() throws Exception {
        when(request.send()).thenThrow(new TimeoutException("timed out"));

        GeminiApiException e = assertThrows(GeminiApiException.class,
                () -> apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, null, null));

        assertEquals(Reason.UNREACHABLE, e.getReason());
    }

    @Test
    public void modelNameIsEncodedInPath() throws Exception {
        apiClient.sendPrompt("my model/../x?y", PROMPT, null, null, null, null, null, null);

        verify(httpClient).newRequest(
                "https://generativelanguage.googleapis.com/v1beta/models/my%20model%2F..%2Fx%3Fy:generateContent");
    }

    private void assertReason(Reason expected, int status, String body) throws Exception {
        ContentResponse errorResponse = response(status, body);
        when(request.send()).thenReturn(errorResponse);

        GeminiApiException e = assertThrows(GeminiApiException.class,
                () -> apiClient.sendPrompt(MODEL, PROMPT, null, null, null, null, null, null));

        assertEquals(expected, e.getReason(), body);
        assertEquals(status, e.getHttpStatus());
    }

    private static ContentResponse response(int status, String body) {
        ContentResponse response = typedMock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        return response;
    }

    private List<JsonNode> requestBodies(int count) throws IOException {
        ArgumentCaptor<Request.Content> captor = ArgumentCaptor.captor();
        verify(request, times(count)).body(captor.capture());
        List<JsonNode> bodies = new ArrayList<>();
        for (Request.Content content : captor.getAllValues()) {
            bodies.add(objectMapper
                    .readTree(Content.Source.asString(Objects.requireNonNull(content), StandardCharsets.UTF_8)));
        }
        return bodies;
    }
}
