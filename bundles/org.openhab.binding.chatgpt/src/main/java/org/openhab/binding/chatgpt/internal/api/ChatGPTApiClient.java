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
package org.openhab.binding.chatgpt.internal.api;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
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
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.http.MimeTypes;
import org.openhab.binding.chatgpt.internal.api.dto.ChatMessage;
import org.openhab.binding.chatgpt.internal.api.dto.ChatRequestBody;
import org.openhab.binding.chatgpt.internal.api.dto.ChatResponse;
import org.openhab.binding.chatgpt.internal.api.dto.ChatTools;
import org.openhab.binding.chatgpt.internal.api.dto.ToolChoice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The {@link ChatGPTApiClient} handles JSON mapping and HTTP REST request logic for OpenAI Chat Completions API.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Parse error responses for the reasoning_effort retry
 */
@NonNullByDefault
public class ChatGPTApiClient {
    private static final String PATH_CHAT_COMPLETIONS = "/chat/completions";
    private static final String PATH_MODELS = "/models";
    private static final String PARAM_REASONING_EFFORT = "reasoning_effort";
    private static final String CODE_UNSUPPORTED_VALUE = "unsupported_value";

    private final Logger logger = LoggerFactory.getLogger(ChatGPTApiClient.class);
    private final HttpClient httpClient;
    private final String apiKey;
    private final String baseUrl;
    private final ObjectMapper objectMapper;
    private final Set<String> modelsNotSupportingReasoningEffort = ConcurrentHashMap.newKeySet();

    public ChatGPTApiClient(HttpClient httpClient, String apiKey, String baseUrl) {
        this.httpClient = httpClient;
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.objectMapper = JsonMapper.builder().configureForJackson2()
                .changeDefaultPropertyInclusion(incl -> JsonInclude.Value.construct(Include.NON_NULL, Include.ALWAYS))
                .build();
    }

    /**
     * Sends a simple message prompt to the ChatGPT completions API.
     *
     * @param model the model name
     * @param prompt the prompt message
     * @param systemMessageStr system prompt
     * @param temperature temperature
     * @param topP top_p
     * @param maxTokens max completion tokens
     * @param reasoningEffort reasoning effort level
     * @param timeoutSeconds request timeout
     * @return deserialized ChatResponse
     * @throws ChatGPTApiException if an error occurs
     */
    public ChatResponse sendPrompt(String model, String prompt, @Nullable String systemMessageStr,
            @Nullable Double temperature, @Nullable Double topP, @Nullable Integer maxTokens, String reasoningEffort,
            @Nullable Integer timeoutSeconds) throws ChatGPTApiException {
        List<ChatMessage> messages = new ArrayList<>();

        if (systemMessageStr != null && !systemMessageStr.isBlank()) {
            ChatMessage systemMessage = new ChatMessage();
            systemMessage.setRole(ChatMessage.Role.SYSTEM.value());
            systemMessage.setContent(systemMessageStr);
            messages.add(systemMessage);
        }

        ChatMessage userMessage = new ChatMessage();
        userMessage.setRole(ChatMessage.Role.USER.value());
        userMessage.setContent(prompt);
        messages.add(userMessage);

        return sendPrompt(model, messages, temperature, topP, maxTokens, null, reasoningEffort, timeoutSeconds);
    }

    /**
     * Sends messages and tools to the ChatGPT completions API.
     *
     * @param model the model name
     * @param messages the messages, including the system message if any
     * @param temperature temperature
     * @param topP top_p
     * @param maxTokens max completion tokens
     * @param tools the tools the model may call, or {@code null} if none
     * @param reasoningEffort reasoning effort level
     * @param timeoutSeconds request timeout
     * @return deserialized ChatResponse
     * @throws ChatGPTApiException if an error occurs
     */
    public ChatResponse sendPrompt(String model, List<ChatMessage> messages, @Nullable Double temperature,
            @Nullable Double topP, @Nullable Integer maxTokens, @Nullable List<ChatTools> tools, String reasoningEffort,
            @Nullable Integer timeoutSeconds) throws ChatGPTApiException {
        ChatRequestBody chatRequestBody = new ChatRequestBody();
        chatRequestBody.setModel(model);
        chatRequestBody.setTemperature(temperature);
        chatRequestBody.setTopP(topP);
        chatRequestBody.setMaxTokens(maxTokens);
        chatRequestBody.setMessages(messages);
        // if we know the model doesn't support reasoning_effort, don't set it on the request
        if (!modelsNotSupportingReasoningEffort.contains(model)) {
            chatRequestBody.setReasoningEffort(reasoningEffort);
        }
        if (tools != null && !tools.isEmpty()) {
            chatRequestBody.setTools(tools);
            chatRequestBody.setToolChoice(ToolChoice.AUTO.value());
        }

        String queryJson;
        try {
            queryJson = objectMapper.writeValueAsString(chatRequestBody);
        } catch (JacksonException e) {
            throw new ChatGPTApiException("Failed to serialize request body: " + e.getMessage(), e);
        }

        return executeCompletionRequest(queryJson, model, timeoutSeconds, chatRequestBody.getReasoningEffort());
    }

    private ChatResponse executeCompletionRequest(String queryJson, String model, @Nullable Integer timeoutSeconds,
            @Nullable String reasoningEffort) throws ChatGPTApiException {
        Request request = httpClient.newRequest(baseUrl + PATH_CHAT_COMPLETIONS).method(HttpMethod.POST)
                .timeout(timeoutSeconds != null ? timeoutSeconds : 10, TimeUnit.SECONDS)
                .headers(h -> h.add(HttpHeader.CONTENT_TYPE, MimeTypes.Type.APPLICATION_JSON.asString()))
                .body(new StringRequestContent(queryJson, StandardCharsets.UTF_8));
        if (!apiKey.isBlank()) {
            request.headers(h -> h.add(HttpHeader.AUTHORIZATION, "Bearer " + apiKey));
        }

        logger.debug("Request to {} (POST): payload size = {} bytes", baseUrl + PATH_CHAT_COMPLETIONS,
                queryJson.getBytes(StandardCharsets.UTF_8).length);
        if (logger.isTraceEnabled()) {
            try {
                String prettyRequest = objectMapper.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(objectMapper.readTree(queryJson));
                logger.trace("Request payload to {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS, prettyRequest);
            } catch (JacksonException e) {
                logger.trace("Request payload to {} (POST): {}", baseUrl + PATH_CHAT_COMPLETIONS, queryJson);
            }
        }
        try {
            ContentResponse response = request.send();
            if (response.getStatus() == HttpStatus.OK_200) {
                String body = response.getContentAsString();
                ChatResponse chatResponse = objectMapper.readValue(body, ChatResponse.class);
                ChatResponse.Usage usage = chatResponse.getUsage();
                if (usage != null) {
                    logger.debug(
                            "Response from {} (POST): payload size = {} bytes, prompt tokens = {}, completion tokens = {}, total tokens = {}",
                            baseUrl + PATH_CHAT_COMPLETIONS, body.getBytes(StandardCharsets.UTF_8).length,
                            usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
                } else {
                    logger.debug("Response from {} (POST): payload size = {} bytes", baseUrl + PATH_CHAT_COMPLETIONS,
                            body.getBytes(StandardCharsets.UTF_8).length);
                }
                if (logger.isTraceEnabled()) {
                    try {
                        String prettyResponse = objectMapper.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(objectMapper.readTree(body));
                        logger.trace("Response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS,
                                prettyResponse);
                    } catch (JacksonException e) {
                        logger.trace("Response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS, body);
                    }
                }
                return chatResponse;
            } else {
                String errorBody = response.getContentAsString();
                logger.debug("Error response from {} (POST): HTTP {} {}, payload size = {} bytes",
                        baseUrl + PATH_CHAT_COMPLETIONS, response.getStatus(), response.getReason(),
                        errorBody.getBytes(StandardCharsets.UTF_8).length);
                if (logger.isTraceEnabled()) {
                    try {
                        String prettyError = objectMapper.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(objectMapper.readTree(errorBody));
                        logger.trace("Error response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS,
                                prettyError);
                    } catch (JacksonException e) {
                        logger.trace("Error response payload from {} (POST):\n{}", baseUrl + PATH_CHAT_COMPLETIONS,
                                errorBody);
                    }
                }

                if (reasoningEffort != null && response.getStatus() == HttpStatus.BAD_REQUEST_400) {
                    JsonNode error = parseError(errorBody);
                    String param = stringField(error, "param");
                    if (PARAM_REASONING_EFFORT.equals(param)
                            && CODE_UNSUPPORTED_VALUE.equals(stringField(error, "code"))) {
                        logger.warn(
                                "ChatGPT API request failed due to invalid 'reasoningEffort' value, check your Thing/channel configuration: {}",
                                stringField(error, "message"));
                    } else if (param == null || PARAM_REASONING_EFFORT.equals(param)) {
                        // Some servers, e.g. Azure OpenAI, do not name the rejected parameter, so only a successful
                        // retry shows that reasoning_effort was the cause.
                        ChatResponse chatResponse = executeCompletionRequest(withoutReasoningEffort(queryJson), model,
                                timeoutSeconds, null);
                        logger.debug("Model {} doesn't support reasoning_effort, it is no longer sent", model);
                        modelsNotSupportingReasoningEffort.add(model);
                        return chatResponse;
                    }
                }

                throw new ChatGPTApiException("ChatGPT API request failed with HTTP " + response.getStatus() + " "
                        + response.getReason() + formatErrorMessage(errorBody));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatGPTApiException("API request interrupted: " + e.getMessage(), e);
        } catch (TimeoutException | ExecutionException | JacksonException e) {
            throw new ChatGPTApiException("API request failed: " + e.getMessage(), e);
        }
    }

    private String withoutReasoningEffort(String queryJson) {
        ObjectNode query = (ObjectNode) objectMapper.readTree(queryJson);
        query.remove(PARAM_REASONING_EFFORT);
        return objectMapper.writeValueAsString(query);
    }

    /**
     * Returns the error object of an OpenAI-style error response, or the whole response if it has none.
     */
    private JsonNode parseError(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode error = root.get("error");
            return error != null && error.isObject() ? error : root;
        } catch (JacksonException e) {
            return MissingNode.getInstance();
        }
    }

    private static @Nullable String stringField(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value != null && value.isString() ? value.asString() : null;
    }

    /**
     * Fetches the supported models list from OpenAI API models endpoint.
     *
     * @param timeoutSeconds request timeout
     * @return list of model IDs
     * @throws ChatGPTApiException if an error occurs
     */
    public List<String> fetchModels(@Nullable Integer timeoutSeconds) throws ChatGPTApiException {
        Request request = httpClient.newRequest(baseUrl + PATH_MODELS)
                .timeout(timeoutSeconds != null ? timeoutSeconds : 10, TimeUnit.SECONDS).method(HttpMethod.GET);
        if (!apiKey.isBlank()) {
            request.headers(h -> h.add(HttpHeader.AUTHORIZATION, "Bearer " + apiKey));
        }

        logger.debug("Request to {} (GET)", baseUrl + PATH_MODELS);
        try {
            ContentResponse response = request.send();
            if (response.getStatus() == HttpStatus.OK_200) {
                String body = response.getContentAsString();
                logger.debug("Response from {} (GET): payload size = {} bytes", baseUrl + PATH_MODELS,
                        body.getBytes(StandardCharsets.UTF_8).length);
                if (logger.isTraceEnabled()) {
                    logger.trace("Response payload from {} (GET):\n{}", baseUrl + PATH_MODELS, body);
                }
                JsonNode modelsNode = objectMapper.readTree(body);
                JsonNode data = modelsNode.get("data");
                List<String> modelList = new ArrayList<>();
                if (data != null) {
                    data.forEach(model -> {
                        JsonNode id = model.get("id");
                        if (id != null && id.isString()) {
                            modelList.add(id.asString());
                        }
                    });
                }
                return modelList;
            } else {
                throw new ChatGPTApiException("Fetching models failed with HTTP " + response.getStatus() + " "
                        + response.getReason() + formatErrorMessage(response.getContentAsString()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatGPTApiException("Fetching models interrupted: " + e.getMessage(), e);
        } catch (TimeoutException | ExecutionException | JacksonException e) {
            throw new ChatGPTApiException("Fetching models failed: " + e.getMessage(), e);
        }
    }

    /**
     * Extracts the error message from an OpenAI API error response to append it to an exception message.
     *
     * @param errorBody the response body
     * @return the error message with a leading separator, or an empty string if the body does not contain one
     */
    private String formatErrorMessage(@Nullable String errorBody) {
        String message = errorBody != null ? stringField(parseError(errorBody), "message") : null;
        return message != null && !message.isBlank() ? ": " + message.trim() : "";
    }
}
