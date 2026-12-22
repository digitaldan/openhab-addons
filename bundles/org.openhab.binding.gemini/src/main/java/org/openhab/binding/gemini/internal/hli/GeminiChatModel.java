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
package org.openhab.binding.gemini.internal.hli;

import static org.openhab.binding.gemini.internal.GeminiBindingConstants.DEFAULT_MODEL;
import static org.openhab.binding.gemini.internal.GeminiBindingConstants.DEFAULT_THINKING_LEVEL;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.gemini.internal.GeminiConfiguration;
import org.openhab.binding.gemini.internal.api.GeminiApiClient;
import org.openhab.binding.gemini.internal.api.GeminiApiException;
import org.openhab.binding.gemini.internal.api.dto.GeminiContent;
import org.openhab.binding.gemini.internal.api.dto.GeminiFunctionCall;
import org.openhab.binding.gemini.internal.api.dto.GeminiPart;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiFunctionDeclaration;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiFunctionResponse;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiGenerationConfig;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiRequest;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiThinkingConfig;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiThinkingLevel;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiTool;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiCandidate;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiPromptFeedback;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiResponse;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.voice.text.interpreter.llm.ChatModel;
import org.openhab.core.voice.text.interpreter.llm.ChatModelException;
import org.openhab.core.voice.text.interpreter.llm.ModelMessage;
import org.openhab.core.voice.text.interpreter.llm.ModelReply;
import org.openhab.core.voice.text.interpreter.llm.ModelRequest;
import org.openhab.core.voice.text.interpreter.llm.ModelToolCall;
import org.osgi.framework.Bundle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@link GeminiChatModel} sends the requests of the core tool loop to the Gemini <code>generateContent</code> API.
 * <p>
 * The id and the thought signature Gemini gives a function call are kept in the provider data of the call and sent
 * back with it. Calls that did not come from Gemini, e.g. calls confirmed by the user, are sent without an id. As
 * Gemini rejects a request whose current turn has a call without a signature, such calls get the signature Google
 * documents for calls that Gemini did not make.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class GeminiChatModel implements ChatModel {

    static final String SKIP_SIGNATURE = "skip_thought_signature_validator";

    private static final String ROLE_USER = "user";
    private static final String ROLE_MODEL = "model";
    private static final String RESULT = "result";
    private static final String FINISH_MISSING_SIGNATURE = "MISSING_THOUGHT_SIGNATURE";
    private static final Set<String> FINISH_TRUNCATED = Set.of("MAX_TOKENS", "CONTINUATION");
    // Finish reasons after which the content of the reply must not be used
    private static final Map<String, GeminiMessage> FINISH_FAILURES = Map.ofEntries(
            Map.entry("SAFETY", GeminiMessage.BLOCKED), Map.entry("RECITATION", GeminiMessage.BLOCKED),
            Map.entry("BLOCKLIST", GeminiMessage.BLOCKED), Map.entry("PROHIBITED_CONTENT", GeminiMessage.BLOCKED),
            Map.entry("SPII", GeminiMessage.BLOCKED), Map.entry("IMAGE_SAFETY", GeminiMessage.BLOCKED),
            Map.entry("IMAGE_PROHIBITED_CONTENT", GeminiMessage.BLOCKED),
            Map.entry("IMAGE_RECITATION", GeminiMessage.BLOCKED), Map.entry("ESCALATION", GeminiMessage.BLOCKED),
            Map.entry("LANGUAGE", GeminiMessage.LANGUAGE),
            Map.entry("PUP_LIMITED_DISABLED", GeminiMessage.ACCOUNT_LIMITED),
            Map.entry("MALFORMED_FUNCTION_CALL", GeminiMessage.INVALID_TOOL_CALL),
            Map.entry("UNEXPECTED_TOOL_CALL", GeminiMessage.INVALID_TOOL_CALL),
            Map.entry("TOO_MANY_TOOL_CALLS", GeminiMessage.INVALID_TOOL_CALL),
            Map.entry("MALFORMED_RESPONSE", GeminiMessage.REQUEST_FAILED),
            Map.entry(FINISH_MISSING_SIGNATURE, GeminiMessage.REQUEST_FAILED));
    // Fails on unknown properties, so the provider data of other add-ons does not pass for a Gemini call
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private final Logger logger = LoggerFactory.getLogger(GeminiChatModel.class);
    private final GeminiApiClient client;
    private final GeminiConfiguration config;
    private final TranslationProvider i18nProvider;
    private final @Nullable Bundle bundle;

    /**
     * The Gemini data of a function call, stored as its provider data.
     *
     * @param id the id Gemini gave the call, or {@code null} if none
     * @param signature the thought signature of the part holding the call, or {@code null} if none
     */
    @JsonInclude(Include.NON_NULL)
    record CallData(@Nullable String id, @Nullable String signature) {
    }

    private record Turn(String role, List<GeminiPart> parts) {

        Turn(String role, GeminiPart part) {
            this(role, new ArrayList<>(List.of(part)));
        }

        boolean is(String role, Predicate<GeminiPart> allParts) {
            return this.role.equals(role) && parts.stream().allMatch(allParts);
        }
    }

    public GeminiChatModel(GeminiApiClient client, GeminiConfiguration config, TranslationProvider i18nProvider,
            @Nullable Bundle bundle) {
        this.client = client;
        this.config = config;
        this.i18nProvider = i18nProvider;
        this.bundle = bundle;
    }

    @Override
    public ModelReply send(ModelRequest request) throws ChatModelException {
        String model = config.model.isBlank() ? DEFAULT_MODEL : config.model;
        GeminiResponse response;
        try {
            response = client.generateContent(model, toGeminiRequest(request), config.requestTimeout);
        } catch (GeminiApiException e) {
            logger.debug("Request to Gemini failed: {}", e.getMessage());
            throw new ChatModelException(text(errorMessage(e.getReason()), request.locale()), e);
        }
        return toModelReply(response, request.locale());
    }

    private GeminiRequest toGeminiRequest(ModelRequest request) {
        GeminiContent systemInstruction = null;
        if (!request.systemPrompt().isBlank()) {
            systemInstruction = new GeminiContent(null, List.of(textPart(request.systemPrompt())));
        }
        List<GeminiTool> tools = null;
        if (!request.tools().isEmpty()) {
            tools = List.of(new GeminiTool(request.tools().stream()
                    .map(tool -> new GeminiFunctionDeclaration(tool.name(), tool.description(), tool.inputSchema()))
                    .toList()));
        }
        GeminiThinkingLevel thinkingLevel = Objects
                .requireNonNullElse(GeminiThinkingLevel.fromString(config.thinkingLevel), DEFAULT_THINKING_LEVEL);
        GeminiGenerationConfig generationConfig = new GeminiGenerationConfig(config.maxOutputTokens, config.temperature,
                config.topP, new GeminiThinkingConfig(null, null, thinkingLevel));
        return new GeminiRequest(toContents(request.messages()), systemInstruction, generationConfig, tools);
    }

    private List<GeminiContent> toContents(List<ModelMessage> messages) {
        List<Turn> turns = new ArrayList<>();
        Map<String, @Nullable CallData> callData = new HashMap<>();
        int lastUserMessage = -1;
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i) instanceof ModelMessage.User) {
                lastUserMessage = i;
            }
        }

        for (int i = 0; i < messages.size(); i++) {
            switch (messages.get(i)) {
                case ModelMessage.User user -> addPart(turns, ROLE_USER, textPart(user.text()), p -> p.text() != null);
                case ModelMessage.Assistant assistant ->
                    addPart(turns, ROLE_MODEL, textPart(assistant.text()), p -> p.functionCall() == null);
                case ModelMessage.ToolCalls toolCalls ->
                    addCalls(turns, toolCalls.calls(), i > lastUserMessage, callData);
                case ModelMessage.ToolResult result -> {
                    CallData data = callData.get(result.callId());
                    GeminiFunctionResponse response = new GeminiFunctionResponse(result.name(),
                            Map.of(RESULT, result.content()), data != null ? data.id() : null);
                    addPart(turns, ROLE_USER, new GeminiPart(null, null, response, null, null),
                            p -> p.functionResponse() != null);
                }
            }
        }
        return turns.stream().map(turn -> new GeminiContent(turn.role(), turn.parts())).toList();
    }

    private static void addPart(List<Turn> turns, String role, GeminiPart part, Predicate<GeminiPart> sameTurn) {
        Turn last = turns.isEmpty() ? null : turns.getLast();
        if (last != null && last.is(role, sameTurn)) {
            last.parts().add(part);
        } else {
            turns.add(new Turn(role, part));
        }
    }

    private void addCalls(List<Turn> turns, List<ModelToolCall> calls, boolean currentTurn,
            Map<String, @Nullable CallData> callData) {
        if (calls.isEmpty()) {
            return;
        }
        Turn last = turns.isEmpty() ? null : turns.getLast();
        Turn target;
        if (last != null && last.is(ROLE_MODEL, p -> p.functionCall() == null)) {
            target = last;
        } else {
            target = new Turn(ROLE_MODEL, new ArrayList<>());
            turns.add(target);
        }

        for (ModelToolCall call : calls) {
            CallData data = callData(call);
            callData.put(call.id(), data);
            String id = null;
            String signature = currentTurn ? SKIP_SIGNATURE : null;
            if (data != null) {
                id = data.id();
                signature = data.signature();
            }
            GeminiFunctionCall functionCall = new GeminiFunctionCall(call.name(), call.arguments(), id);
            target.parts().add(new GeminiPart(null, functionCall, null, null, signature));
        }
    }

    // Invalid or foreign provider data counts as a call that did not come from Gemini.
    private @Nullable CallData callData(ModelToolCall call) {
        String providerData = call.providerData();
        if (providerData == null) {
            return null;
        }
        try {
            return readCallData(providerData);
        } catch (JacksonException e) {
            logger.debug("Ignoring provider data of call '{}' that is not from Gemini: {}", call.id(), e.getMessage());
            return null;
        }
    }

    private static @Nullable CallData readCallData(String json) {
        return MAPPER.readValue(json, CallData.class);
    }

    private ModelReply toModelReply(GeminiResponse response, Locale locale) throws ChatModelException {
        GeminiPromptFeedback feedback = response.promptFeedback();
        String blockReason = feedback != null ? feedback.blockReason() : null;
        if (blockReason != null) {
            logger.debug("Gemini blocked the prompt: {}", blockReason);
            throw new ChatModelException(text(GeminiMessage.BLOCKED, locale));
        }
        List<GeminiCandidate> candidates = response.candidates();
        if (candidates == null || candidates.isEmpty()) {
            logger.debug("Gemini returned no candidates");
            throw new ChatModelException(text(GeminiMessage.NO_ANSWER, locale));
        }
        GeminiCandidate candidate = candidates.getFirst();
        String finishReason = candidate.finishReason();
        GeminiMessage failure = finishReason != null ? FINISH_FAILURES.get(finishReason) : null;
        if (failure != null) {
            if (FINISH_MISSING_SIGNATURE.equals(finishReason)) {
                logger.warn("Gemini reports a missing thought signature, the request lost the signature of a call");
            } else {
                logger.debug("Gemini stopped without a usable answer: {}", finishReason);
            }
            throw new ChatModelException(text(failure, locale));
        }

        boolean truncated = finishReason != null && FINISH_TRUNCATED.contains(finishReason);
        StringBuilder text = new StringBuilder();
        StringBuilder thinking = new StringBuilder();
        List<ModelToolCall> calls = new ArrayList<>();
        GeminiContent content = candidate.content();
        List<GeminiPart> parts = content != null ? content.parts() : null;
        for (GeminiPart part : Objects.requireNonNullElse(parts, List.<GeminiPart> of())) {
            GeminiFunctionCall functionCall = part.functionCall();
            String partText = part.text();
            if (functionCall != null) {
                String name = functionCall.name();
                if (name == null || name.isBlank()) {
                    logger.debug("Gemini made a function call without a name, finish reason: {}", finishReason);
                    // a call cut off at the token limit is not a model error, so say what to change
                    throw new ChatModelException(
                            text(truncated ? GeminiMessage.TRUNCATED : GeminiMessage.INVALID_TOOL_CALL, locale));
                }
                calls.add(toModelToolCall(name, functionCall, part.thoughtSignature(), locale));
            } else if (partText != null) {
                (Boolean.TRUE.equals(part.thought()) ? thinking : text).append(partText);
            }
        }

        if (calls.isEmpty() && text.toString().isBlank()) {
            logger.debug("Gemini returned no answer, finish reason: {}", finishReason);
            throw new ChatModelException(text(truncated ? GeminiMessage.TRUNCATED : GeminiMessage.NO_ANSWER, locale));
        }
        return new ModelReply(text.isEmpty() ? null : text.toString(), calls,
                thinking.isEmpty() ? null : thinking.toString());
    }

    private ModelToolCall toModelToolCall(String name, GeminiFunctionCall functionCall, @Nullable String signature,
            Locale locale) throws ChatModelException {
        String geminiId = functionCall.id();
        if (geminiId != null && geminiId.isBlank()) {
            geminiId = null;
        }
        String providerData;
        try {
            providerData = MAPPER.writeValueAsString(new CallData(geminiId, signature));
        } catch (JacksonException e) {
            throw new ChatModelException(text(GeminiMessage.REQUEST_FAILED, locale), e);
        }
        Map<String, @Nullable Object> arguments = new LinkedHashMap<>();
        Map<String, @Nullable Object> args = functionCall.args();
        if (args != null) {
            arguments.putAll(args);
        }
        return new ModelToolCall(geminiId != null ? geminiId : UUID.randomUUID().toString(), name, arguments,
                providerData);
    }

    private static GeminiMessage errorMessage(GeminiApiException.Reason reason) {
        return switch (reason) {
            case UNREACHABLE, UNAVAILABLE -> GeminiMessage.UNAVAILABLE;
            case AUTHENTICATION -> GeminiMessage.AUTHENTICATION;
            case RATE_LIMITED -> GeminiMessage.RATE_LIMITED;
            case MODEL_NOT_FOUND -> GeminiMessage.MODEL_NOT_FOUND;
            case THINKING_NOT_SUPPORTED, THINKING_LEVEL_NOT_SUPPORTED -> GeminiMessage.THINKING_LEVEL;
            case INVALID_REQUEST, REJECTED, INVALID_RESPONSE -> GeminiMessage.REQUEST_FAILED;
        };
    }

    private String text(GeminiMessage message, Locale locale) {
        return message.text(i18nProvider, bundle, locale);
    }

    private static GeminiPart textPart(String text) {
        return new GeminiPart(text, null, null, null, null);
    }
}
