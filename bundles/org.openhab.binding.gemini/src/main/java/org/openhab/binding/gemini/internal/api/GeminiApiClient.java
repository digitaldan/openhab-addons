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

import static org.openhab.binding.gemini.internal.GeminiBindingConstants.DEFAULT_REQUEST_TIMEOUT;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.MimeTypes;
import org.openhab.binding.gemini.internal.api.GeminiApiException.Reason;
import org.openhab.binding.gemini.internal.api.dto.GeminiContent;
import org.openhab.binding.gemini.internal.api.dto.GeminiPart;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiGenerationConfig;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiRequest;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiThinkingConfig;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiThinkingLevel;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiErrorResponse;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiModel;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiModelsResponse;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiResponse;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiUsageMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@link GeminiApiClient} class encapsulates all HTTP/REST API communications with the Google Gemini API.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Send prepared requests, read error responses and bound the retries
 */
@NonNullByDefault
public class GeminiApiClient {
    private static final String GEMINI_API_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    private static final String HEADER_API_KEY = "x-goog-api-key";
    private static final String ROLE_USER = "user";
    private static final int MAX_RETRIES = 2;
    private static final long RETRY_DELAY_MILLIS = 1000;
    private static final String STATUS_INVALID_ARGUMENT = "INVALID_ARGUMENT";
    private static final String STATUS_RESOURCE_EXHAUSTED = "RESOURCE_EXHAUSTED";
    private static final String REASON_API_KEY_INVALID = "API_KEY_INVALID";
    private static final String MESSAGE_THINKING_NOT_SUPPORTED = "thinking level is not supported for this model";
    private static final String MESSAGE_THINKING_LEVEL_NOT_SUPPORTED = "retry with other thinking level";

    private final Logger logger = LoggerFactory.getLogger(GeminiApiClient.class);

    private final HttpClient httpClient;
    private final String apiKey;
    private final long retryDelayMillis;
    private final ObjectMapper objectMapper;
    private final Set<String> modelsNotSupportingThinkingLevel = ConcurrentHashMap.newKeySet();

    public GeminiApiClient(HttpClient httpClient, String apiKey) {
        this(httpClient, apiKey, RETRY_DELAY_MILLIS);
    }

    GeminiApiClient(HttpClient httpClient, String apiKey, long retryDelayMillis) {
        this.httpClient = httpClient;
        this.apiKey = apiKey;
        this.retryDelayMillis = retryDelayMillis;
        this.objectMapper = JsonMapper.builder().configureForJackson2()
                .changeDefaultPropertyInclusion(incl -> JsonInclude.Value.construct(Include.NON_NULL, Include.ALWAYS))
                .build();
    }

    /**
     * Sends a single prompt to the Gemini API and returns the response DTO.
     *
     * @param model the Gemini model to use
     * @param prompt the prompt text
     * @param systemMessage the system instruction text
     * @param temperature the temperature config parameter
     * @param topP the topP config parameter
     * @param maxOutputTokens the maxOutputTokens config parameter
     * @param thinkingLevel the thinking level config parameter
     * @param timeoutSeconds request timeout in seconds
     * @return the deserialized GeminiResponse
     * @throws GeminiApiException if a communication error, timeout, or parsing error occurs
     */
    public GeminiResponse sendPrompt(String model, String prompt, @Nullable String systemMessage,
            @Nullable Double temperature, @Nullable Double topP, @Nullable Integer maxOutputTokens,
            @Nullable GeminiThinkingLevel thinkingLevel, @Nullable Integer timeoutSeconds) throws GeminiApiException {
        GeminiContent systemInstruction = null;
        if (systemMessage != null && !systemMessage.isBlank()) {
            systemInstruction = new GeminiContent(null, List.of(new GeminiPart(systemMessage, null, null, null, null)));
        }
        GeminiContent userContent = new GeminiContent(ROLE_USER,
                List.of(new GeminiPart(prompt, null, null, null, null)));
        GeminiThinkingConfig thinkingConfig = thinkingLevel != null
                ? new GeminiThinkingConfig(null, null, thinkingLevel)
                : null;
        GeminiGenerationConfig genConfig = new GeminiGenerationConfig(maxOutputTokens, temperature, topP,
                thinkingConfig);

        return generateContent(model, new GeminiRequest(List.of(userContent), systemInstruction, genConfig, null),
                timeoutSeconds);
    }

    /**
     * Sends a request to the <code>generateContent</code> endpoint of a Gemini model.
     * <p>
     * If the model does not support thinking levels, the request is sent again without the thinking config, and the
     * thinking config is left out of later requests to that model. If the service is unavailable (HTTP 503), the
     * request is retried up to two times, after 1 and 2 seconds.
     *
     * @param model the Gemini model to use
     * @param request the request
     * @param timeoutSeconds request timeout in seconds
     * @return the deserialized GeminiResponse
     * @throws GeminiApiException if a communication error, timeout, or parsing error occurs
     */
    public GeminiResponse generateContent(String model, GeminiRequest request, @Nullable Integer timeoutSeconds)
            throws GeminiApiException {
        String url = GEMINI_API_BASE_URL + "/models/" + encodePathSegment(model) + ":generateContent";
        GeminiRequest payload = modelsNotSupportingThinkingLevel.contains(model) ? withoutThinkingConfig(request)
                : request;
        int retries = 0;
        while (true) {
            try {
                return post(url, payload, timeoutSeconds);
            } catch (GeminiApiException e) {
                if (e.getHttpStatus() == HttpStatus.SERVICE_UNAVAILABLE_503 && retries < MAX_RETRIES) {
                    retries++;
                    logger.debug("Gemini is unavailable, retry {} of {}", retries, MAX_RETRIES);
                    sleep(retries * retryDelayMillis);
                } else if (e.getReason() == Reason.THINKING_NOT_SUPPORTED && hasThinkingConfig(payload)) {
                    logger.debug("Model {} does not support thinking levels, retrying without", model);
                    modelsNotSupportingThinkingLevel.add(model);
                    payload = withoutThinkingConfig(payload);
                } else {
                    throw e;
                }
            }
        }
    }

    private GeminiResponse post(String url, GeminiRequest payload, @Nullable Integer timeoutSeconds)
            throws GeminiApiException {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new GeminiApiException(Reason.INVALID_REQUEST, "Failed to serialize Gemini request", e);
        }
        logger.debug("Request to {} (POST): payload size = {} bytes", url,
                json.getBytes(StandardCharsets.UTF_8).length);
        if (logger.isTraceEnabled()) {
            logger.trace("Request payload to {} (POST):\n{}", url, prettyPrint(json));
        }

        Request request = httpClient.newRequest(url).method(HttpMethod.POST)
                .timeout(Objects.requireNonNullElse(timeoutSeconds, DEFAULT_REQUEST_TIMEOUT), TimeUnit.SECONDS)
                .headers(h -> h.put(HEADER_API_KEY, apiKey)).body(new StringRequestContent(
                        MimeTypes.Type.APPLICATION_JSON.asString(), json, StandardCharsets.UTF_8));
        ContentResponse response = send(request);
        String body = response.getContentAsString();
        if (response.getStatus() != HttpStatus.OK_200) {
            throw toException(url, "POST", response, body);
        }

        @Nullable
        GeminiResponse geminiResponse;
        try {
            geminiResponse = readNullableValue(body, GeminiResponse.class);
        } catch (JacksonException e) {
            throw new GeminiApiException(Reason.INVALID_RESPONSE, "Failed to parse Gemini response", e);
        }
        if (geminiResponse == null) {
            throw new GeminiApiException(Reason.INVALID_RESPONSE, "Failed to parse Gemini response: response was null");
        }
        GeminiUsageMetadata usage = geminiResponse.usageMetadata();
        if (usage != null) {
            logger.debug(
                    "Response from {} (POST): payload size = {} bytes, prompt tokens = {}, completion tokens = {}, total tokens = {}",
                    url, body.getBytes(StandardCharsets.UTF_8).length, usage.promptTokenCount(),
                    usage.candidatesTokenCount(), usage.totalTokenCount());
        } else {
            logger.debug("Response from {} (POST): payload size = {} bytes", url,
                    body.getBytes(StandardCharsets.UTF_8).length);
        }
        if (logger.isTraceEnabled()) {
            logger.trace("Response payload from {} (POST):\n{}", url, prettyPrint(body));
        }
        return geminiResponse;
    }

    /**
     * Fetches the list of models supported by the Gemini API key.
     *
     * @param timeoutSeconds request timeout in seconds
     * @return a list of GeminiModel objects
     * @throws GeminiApiException if a communication error, timeout, or parsing error occurs
     */
    public List<GeminiModel> fetchModels(@Nullable Integer timeoutSeconds) throws GeminiApiException {
        String modelsUrl = GEMINI_API_BASE_URL + "/models";
        Request request = httpClient.newRequest(modelsUrl)
                .timeout(Objects.requireNonNullElse(timeoutSeconds, DEFAULT_REQUEST_TIMEOUT), TimeUnit.SECONDS)
                .method(HttpMethod.GET).headers(h -> h.put(HEADER_API_KEY, apiKey));
        logger.debug("Request to {} (GET)", modelsUrl);

        ContentResponse response = send(request);
        String body = response.getContentAsString();
        if (response.getStatus() != HttpStatus.OK_200) {
            throw toException(modelsUrl, "GET", response, body);
        }
        logger.debug("Response from {} (GET): payload size = {} bytes", modelsUrl,
                body.getBytes(StandardCharsets.UTF_8).length);
        if (logger.isTraceEnabled()) {
            logger.trace("Response payload from {} (GET):\n{}", modelsUrl, body);
        }
        @Nullable
        GeminiModelsResponse modelsResponse;
        try {
            modelsResponse = readNullableValue(body, GeminiModelsResponse.class);
        } catch (JacksonException e) {
            throw new GeminiApiException(Reason.INVALID_RESPONSE, "Failed to parse models response DTO", e);
        }
        if (modelsResponse == null) {
            throw new GeminiApiException(Reason.INVALID_RESPONSE,
                    "Failed to parse models response DTO: response was null");
        }
        List<GeminiModel> models = modelsResponse.models();
        return models != null ? models : new ArrayList<>();
    }

    private ContentResponse send(Request request) throws GeminiApiException {
        try {
            return request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeminiApiException(Reason.UNREACHABLE, "Interrupted while waiting for the Gemini API", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new GeminiApiException(Reason.UNREACHABLE, "Could not connect to Gemini API: " + e.getMessage(), e);
        }
    }

    private void sleep(long millis) throws GeminiApiException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeminiApiException(Reason.UNREACHABLE, "Interrupted while waiting to retry the Gemini API", e);
        }
    }

    private GeminiApiException toException(String url, String method, ContentResponse response, String body) {
        int status = response.getStatus();
        logger.debug("Error response from {} ({}): HTTP {} {}, payload size = {} bytes", url, method, status,
                response.getReason(), body.getBytes(StandardCharsets.UTF_8).length);
        if (logger.isTraceEnabled()) {
            logger.trace("Error response payload from {} ({}):\n{}", url, method, prettyPrint(body));
        }

        GeminiErrorResponse.Error error = readError(body);
        Reason reason;
        if (error != null && STATUS_RESOURCE_EXHAUSTED.equals(error.status())) {
            reason = Reason.RATE_LIMITED;
        } else {
            reason = switch (status) {
                case HttpStatus.BAD_REQUEST_400 -> badRequestReason(error);
                case HttpStatus.UNAUTHORIZED_401, HttpStatus.FORBIDDEN_403 -> Reason.AUTHENTICATION;
                case HttpStatus.PAYMENT_REQUIRED_402, HttpStatus.TOO_MANY_REQUESTS_429 -> Reason.RATE_LIMITED;
                case HttpStatus.NOT_FOUND_404 -> Reason.MODEL_NOT_FOUND;
                default -> status >= HttpStatus.INTERNAL_SERVER_ERROR_500 ? Reason.UNAVAILABLE : Reason.REJECTED;
            };
        }
        String message = error != null ? Objects.requireNonNullElse(error.message(), "") : "";
        return new GeminiApiException(reason, status,
                "Gemini API request failed with HTTP " + status + " " + response.getReason() + ": " + message);
    }

    private Reason badRequestReason(GeminiErrorResponse.@Nullable Error error) {
        if (error == null) {
            return Reason.REJECTED;
        }
        List<GeminiErrorResponse.Detail> details = error.details();
        if (details != null && details.stream().anyMatch(d -> REASON_API_KEY_INVALID.equals(d.reason()))) {
            return Reason.AUTHENTICATION;
        }
        String message = Objects.requireNonNullElse(error.message(), "").toLowerCase(Locale.ROOT);
        // Gemini has no error code for an unsupported thinking level, only the message tells it apart. Other wording
        // is rejected, so the configured level is never dropped by mistake.
        if (STATUS_INVALID_ARGUMENT.equals(error.status())) {
            if (message.contains(MESSAGE_THINKING_LEVEL_NOT_SUPPORTED)) {
                return Reason.THINKING_LEVEL_NOT_SUPPORTED;
            }
            if (message.contains(MESSAGE_THINKING_NOT_SUPPORTED)) {
                return Reason.THINKING_NOT_SUPPORTED;
            }
        }
        return Reason.REJECTED;
    }

    private GeminiErrorResponse.@Nullable Error readError(String body) {
        try {
            @Nullable
            GeminiErrorResponse errorResponse = readNullableValue(body, GeminiErrorResponse.class);
            return errorResponse != null ? errorResponse.error() : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    private static boolean hasThinkingConfig(GeminiRequest request) {
        GeminiGenerationConfig config = request.generationConfig();
        return config != null && config.thinkingConfig() != null;
    }

    private static GeminiRequest withoutThinkingConfig(GeminiRequest request) {
        GeminiGenerationConfig config = request.generationConfig();
        if (config == null || config.thinkingConfig() == null) {
            return request;
        }
        GeminiGenerationConfig newConfig = new GeminiGenerationConfig(config.maxOutputTokens(), config.temperature(),
                config.topP(), null);
        return new GeminiRequest(request.contents(), request.systemInstruction(), newConfig, request.tools());
    }

    private static String encodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String prettyPrint(String json) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(objectMapper.readTree(json));
        } catch (JacksonException e) {
            return json;
        }
    }

    private <T> @Nullable T readNullableValue(String content, Class<T> valueType) {
        return objectMapper.readValue(content, valueType);
    }
}
