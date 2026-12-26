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
package org.openhab.binding.chatgpt.internal.hli;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.chatgpt.internal.ChatGPTConfiguration;
import org.openhab.binding.chatgpt.internal.api.ChatGPTApiClient;
import org.openhab.binding.chatgpt.internal.api.ChatGPTApiException;
import org.openhab.binding.chatgpt.internal.api.dto.ChatFunction;
import org.openhab.binding.chatgpt.internal.api.dto.ChatFunctionCall;
import org.openhab.binding.chatgpt.internal.api.dto.ChatMessage;
import org.openhab.binding.chatgpt.internal.api.dto.ChatResponse;
import org.openhab.binding.chatgpt.internal.api.dto.ChatToolCalls;
import org.openhab.binding.chatgpt.internal.api.dto.ChatTools;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.voice.text.interpreter.llm.ChatModel;
import org.openhab.core.voice.text.interpreter.llm.ChatModelException;
import org.openhab.core.voice.text.interpreter.llm.ModelMessage;
import org.openhab.core.voice.text.interpreter.llm.ModelReply;
import org.openhab.core.voice.text.interpreter.llm.ModelRequest;
import org.openhab.core.voice.text.interpreter.llm.ModelTool;
import org.openhab.core.voice.text.interpreter.llm.ModelToolCall;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@link ChatGPTChatModel} sends the requests of core's tool loop to the Chat Completions API.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ChatGPTChatModel implements ChatModel {

    static final String ERROR_KEY_MISSING_CONFIG = "hli.error.missing-configuration";
    static final String DEFAULT_ERROR_MISSING_CONFIG = "Cannot interpret due to missing configuration.";
    private static final String ERROR_KEY_TECHNICAL_PROBLEM = "hli.error.technical-problem";
    private static final String DEFAULT_ERROR_TECHNICAL_PROBLEM = "Cannot interpret due to a technical problem.";
    private static final String ERROR_KEY_MAX_TOKENS = "hli.error.max-tokens";
    private static final String DEFAULT_ERROR_MAX_TOKENS = "Cannot answer, as the maximum number of tokens was reached.";
    private static final String ERROR_KEY_CONTENT_FILTER = "hli.error.content-filter";
    private static final String DEFAULT_ERROR_CONTENT_FILTER = "Cannot answer, as the answer was blocked by the content filter.";
    private static final String ERROR_KEY_EMPTY_ANSWER = "hli.error.empty-answer";
    private static final String DEFAULT_ERROR_EMPTY_ANSWER = "Cannot answer, as the AI service returned an empty answer.";

    private static final String TYPE_FUNCTION = "function";
    private static final String FINISH_REASON_LENGTH = "length";
    private static final String FINISH_REASON_CONTENT_FILTER = "content_filter";
    private static final String DEEPSEEK_HOST = "api.deepseek.com";
    private static final ObjectMapper JSON = JsonMapper.builder().configureForJackson2().build();
    private static final TypeReference<Map<String, @Nullable Object>> ARGUMENTS_TYPE = new TypeReference<>() {
    };
    private static final @Nullable Bundle BUNDLE = FrameworkUtil.getBundle(ChatGPTChatModel.class);

    private final Logger logger = LoggerFactory.getLogger(ChatGPTChatModel.class);
    private final ChatGPTApiClient client;
    private final Supplier<@Nullable ChatGPTApiClient> currentClient;
    private final ChatGPTConfiguration config;
    private final TranslationProvider translationProvider;
    private final boolean sendsThinking;

    /**
     * @param client the client to send the requests with
     * @param currentClient returns the client the Thing uses now, or {@code null} if it has none; requests are only
     *            sent while this is still {@code client}
     * @param config the configuration of the Thing
     * @param translationProvider the provider of the localized error texts
     */
    public ChatGPTChatModel(ChatGPTApiClient client, Supplier<@Nullable ChatGPTApiClient> currentClient,
            ChatGPTConfiguration config, TranslationProvider translationProvider) {
        this.client = client;
        this.currentClient = currentClient;
        this.config = config;
        this.translationProvider = translationProvider;
        this.sendsThinking = isDeepSeek(config.baseUrl);
    }

    // DeepSeek's thinking mode rejects requests with tools unless the reasoning of earlier replies is sent back as
    // reasoning_content. Other servers do not know the field, so they never get it.
    private static boolean isDeepSeek(String baseUrl) {
        try {
            return DEEPSEEK_HOST.equalsIgnoreCase(new URI(baseUrl).getHost());
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Returns the text for the key from the add-on's translations.
     */
    static String localized(TranslationProvider translationProvider, String key, String defaultText, Locale locale) {
        String text = translationProvider.getText(BUNDLE, key, defaultText, locale);
        return text != null ? text : defaultText;
    }

    @Override
    public ModelReply send(ModelRequest request) throws ChatModelException {
        // A conversation that is still running must not go on with a client the Thing has given up.
        if (!client.equals(currentClient.get())) {
            logger.debug("The Thing is no longer configured for this conversation");
            throw new ChatModelException(localized(translationProvider, ERROR_KEY_MISSING_CONFIG,
                    DEFAULT_ERROR_MISSING_CONFIG, request.locale()));
        }
        List<ChatTools> tools = request.tools().stream().map(ChatGPTChatModel::toChatTool).toList();
        ChatResponse response;
        try {
            response = client.sendPrompt(config.model, toChatMessages(request), config.temperature, config.topP,
                    config.maxTokens, tools, config.reasoningEffort, config.requestTimeout);
        } catch (ChatGPTApiException e) {
            logger.debug("Request to the API failed: {}", e.getMessage());
            throw new ChatModelException(localized(translationProvider, ERROR_KEY_TECHNICAL_PROBLEM,
                    DEFAULT_ERROR_TECHNICAL_PROBLEM, request.locale()), e);
        }
        return toReply(response, request.locale());
    }

    private List<ChatMessage> toChatMessages(ModelRequest request) {
        List<ChatMessage> messages = new ArrayList<>();
        if (!request.systemPrompt().isEmpty()) {
            messages.add(chatMessage(ChatMessage.Role.SYSTEM, request.systemPrompt()));
        }
        for (ModelMessage message : request.messages()) {
            switch (message) {
                case ModelMessage.User user -> messages.add(chatMessage(ChatMessage.Role.USER, user.text()));
                case ModelMessage.Assistant assistant -> {
                    ChatMessage assistantMessage = chatMessage(ChatMessage.Role.ASSISTANT, assistant.text());
                    addThinking(assistantMessage, assistant.thinking());
                    messages.add(assistantMessage);
                }
                case ModelMessage.ToolCalls calls -> addToolCalls(messages, calls);
                case ModelMessage.ToolResult result -> {
                    ChatMessage toolMessage = chatMessage(ChatMessage.Role.TOOL, result.content());
                    toolMessage.setToolCallId(result.callId());
                    toolMessage.setName(result.name());
                    messages.add(toolMessage);
                }
            }
        }
        return messages;
    }

    // Core sends the text of a reply with tool calls as its own message, the API expects both in one message.
    private void addToolCalls(List<ChatMessage> messages, ModelMessage.ToolCalls calls) {
        List<ChatToolCalls> toolCalls = calls.calls().stream().map(ChatGPTChatModel::toChatToolCall).toList();
        ChatMessage last = messages.isEmpty() ? null : messages.getLast();
        if (last != null && ChatMessage.Role.ASSISTANT.value().equals(last.getRole()) && last.getToolCalls() == null) {
            last.setToolCalls(toolCalls);
            addThinking(last, calls.thinking());
        } else {
            ChatMessage message = new ChatMessage();
            message.setRole(ChatMessage.Role.ASSISTANT.value());
            message.setToolCalls(toolCalls);
            addThinking(message, calls.thinking());
            messages.add(message);
        }
    }

    private void addThinking(ChatMessage message, @Nullable String thinking) {
        if (sendsThinking && thinking != null && !thinking.isBlank()) {
            message.setReasoningContent(thinking);
        }
    }

    private static ChatMessage chatMessage(ChatMessage.Role role, String content) {
        ChatMessage message = new ChatMessage();
        message.setRole(role.value());
        message.setContent(content);
        return message;
    }

    private static ChatToolCalls toChatToolCall(ModelToolCall call) {
        ChatFunctionCall function = new ChatFunctionCall();
        function.setName(call.name());
        function.setArguments(JSON.writeValueAsString(call.arguments()));
        ChatToolCalls toolCall = new ChatToolCalls();
        toolCall.setId(call.id());
        toolCall.setType(TYPE_FUNCTION);
        toolCall.setFunction(function);
        return toolCall;
    }

    private static ChatTools toChatTool(ModelTool tool) {
        ChatFunction function = new ChatFunction();
        function.setName(tool.name());
        function.setDescription(tool.description());
        function.setParameters(tool.inputSchema());
        ChatTools chatTool = new ChatTools();
        chatTool.setType(TYPE_FUNCTION);
        chatTool.setFunction(function);
        return chatTool;
    }

    private ModelReply toReply(ChatResponse response, Locale locale) throws ChatModelException {
        List<ChatResponse.Choice> choices = response.getChoices();
        ChatResponse.Choice choice = choices == null || choices.isEmpty() ? null : choices.getFirst();
        ChatMessage message = choice == null ? null : choice.getChatMessage();
        if (choice == null || message == null) {
            logger.debug("The response contains no message");
            throw new ChatModelException(localized(translationProvider, ERROR_KEY_TECHNICAL_PROBLEM,
                    DEFAULT_ERROR_TECHNICAL_PROBLEM, locale));
        }

        String text = message.getContent();
        String finishReason = choice.getFinishReason();
        // a partial answer could mislead the user and a tool call may be incomplete, so nothing of the reply is used
        if (FINISH_REASON_LENGTH.equals(finishReason)) {
            logger.debug("The answer reached the maximum number of tokens");
            throw new ChatModelException(
                    localized(translationProvider, ERROR_KEY_MAX_TOKENS, DEFAULT_ERROR_MAX_TOKENS, locale));
        } else if (FINISH_REASON_CONTENT_FILTER.equals(finishReason)) {
            logger.debug("The answer was blocked by the content filter");
            throw new ChatModelException(
                    localized(translationProvider, ERROR_KEY_CONTENT_FILTER, DEFAULT_ERROR_CONTENT_FILTER, locale));
        }
        // Some compatible servers end with finish reason "stop" instead of "tool_calls", so calls are taken whenever
        // present.
        List<ModelToolCall> toolCalls = toModelToolCalls(message.getToolCalls(), locale);
        if (toolCalls.isEmpty() && (text == null || text.isBlank())) {
            logger.debug("The response contains no answer, finish reason: {}", finishReason);
            throw new ChatModelException(
                    localized(translationProvider, ERROR_KEY_EMPTY_ANSWER, DEFAULT_ERROR_EMPTY_ANSWER, locale));
        }
        String reasoningContent = message.getReasoningContent();
        return new ModelReply(text, toolCalls, reasoningContent != null ? reasoningContent : message.getReasoning());
    }

    private List<ModelToolCall> toModelToolCalls(@Nullable List<ChatToolCalls> toolCalls, Locale locale)
            throws ChatModelException {
        if (toolCalls == null) {
            return List.of();
        }
        List<ModelToolCall> calls = new ArrayList<>();
        for (ChatToolCalls toolCall : toolCalls) {
            ChatFunctionCall function = toolCall.getFunction();
            String name = function == null ? null : function.getName();
            String type = toolCall.getType();
            if (function == null || name == null || (type != null && !TYPE_FUNCTION.equals(type))) {
                logger.debug("Ignoring the tool call '{}' of type '{}'", name, type);
                continue;
            }
            String id = toolCall.getId();
            calls.add(new ModelToolCall(id == null || id.isBlank() ? newCallId() : id, name,
                    parseArguments(function.getArguments(), locale), null));
        }
        return calls;
    }

    // A call is not made without the arguments the model meant, as that could do the wrong thing.
    private Map<String, @Nullable Object> parseArguments(@Nullable String arguments, Locale locale)
            throws ChatModelException {
        if (arguments == null || arguments.isBlank()) {
            return new HashMap<>();
        }
        try {
            // readValue returns null for the JSON null, although it is not annotated so
            return Objects.requireNonNullElseGet(JSON.readValue(arguments, ARGUMENTS_TYPE), HashMap::new);
        } catch (JacksonException e) {
            logger.debug("The tool call arguments are not a JSON object: {}", e.getMessage());
            throw new ChatModelException(localized(translationProvider, ERROR_KEY_TECHNICAL_PROBLEM,
                    DEFAULT_ERROR_TECHNICAL_PROBLEM, locale), e);
        }
    }

    // Nine letters and digits, the strictest id format a compatible server is known to require (Mistral).
    private static String newCallId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 9);
    }
}
