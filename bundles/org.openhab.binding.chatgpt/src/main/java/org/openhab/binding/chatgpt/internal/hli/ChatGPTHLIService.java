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

import static org.openhab.binding.chatgpt.internal.ChatGPTBindingConstants.DEFAULT_MAX_MODEL_TURNS;
import static org.openhab.binding.chatgpt.internal.ChatGPTBindingConstants.DEFAULT_SYSTEM_MESSAGE;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.chatgpt.internal.ChatGPTConfiguration;
import org.openhab.binding.chatgpt.internal.ChatGPTHandler;
import org.openhab.binding.chatgpt.internal.api.ChatGPTApiClient;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.voice.text.HumanLanguageInterpreter;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.InterpreterContext;
import org.openhab.core.voice.text.InterpreterReply;
import org.openhab.core.voice.text.interpreter.llm.ChatModelException;
import org.openhab.core.voice.text.interpreter.llm.ModelMessage;
import org.openhab.core.voice.text.interpreter.llm.ModelReply;
import org.openhab.core.voice.text.interpreter.llm.ModelRequest;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ChatGPTHLIService} is responsible for handling the human language interpretation using ChatGPT.
 *
 * @author Artur Fedjukevits - Initial contribution
 * @author Florian Hotze - Simplified using ChatGPTApiClient & added localized messages
 * @author Dan Cunningham - Use core's tool loop
 */
@Component(scope = ServiceScope.PROTOTYPE, service = ChatGPTHLIService.class)
@NonNullByDefault
public class ChatGPTHLIService implements ThingHandlerService, HumanLanguageInterpreter {
    private static final String HLI_SERVICE_ID = "chatgpt";
    private static final String HLI_SERVICE_LABEL = "ChatGPT Interpreter";

    private final Logger logger = LoggerFactory.getLogger(ChatGPTHLIService.class);

    private @Nullable ChatGPTHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        if (handler instanceof ChatGPTHandler chatGPTHandler) {
            this.handler = chatGPTHandler;
        } else {
            this.handler = null;
        }
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    @Override
    public String getId() {
        ChatGPTHandler chatGPTHandler = this.handler;
        if (chatGPTHandler != null) {
            return HLI_SERVICE_ID + ":" + chatGPTHandler.getThing().getUID().getId();
        }
        return HLI_SERVICE_ID;
    }

    @Override
    public String getLabel(@Nullable Locale locale) {
        ChatGPTHandler chatGPTHandler = this.handler;
        if (chatGPTHandler != null) {
            String label = chatGPTHandler.getThing().getLabel();
            return HLI_SERVICE_LABEL + " ("
                    + Objects.requireNonNullElseGet(label, () -> chatGPTHandler.getThing().getUID().getId()) + ")";
        }
        return HLI_SERVICE_LABEL;
    }

    @Override
    public Set<Locale> getSupportedLocales() {
        return Set.of();
    }

    @Override
    public Set<String> getSupportedGrammarFormats() {
        return Set.of();
    }

    @Override
    public @Nullable String getGrammar(Locale locale, String format) {
        return null;
    }

    @Override
    public String interpret(Locale locale, String text) throws InterpretationException {
        ChatGPTHandler handler = this.handler;
        ChatGPTApiClient client = handler != null ? handler.getApiClient() : null;
        ChatGPTConfiguration config = handler != null ? handler.getConfigAs() : null;
        if (handler == null || client == null || config == null) {
            throw missingConfiguration(handler, locale);
        }
        ChatGPTChatModel model = new ChatGPTChatModel(client, handler::getApiClient, config,
                handler.getTranslationProvider());
        try {
            ModelReply reply = model.send(
                    new ModelRequest(DEFAULT_SYSTEM_MESSAGE, List.of(new ModelMessage.User(text)), List.of(), locale));
            return Objects.requireNonNullElse(reply.text(), "");
        } catch (ChatModelException e) {
            throw new InterpretationException(Objects.requireNonNull(e.getMessage()), e);
        }
    }

    @Override
    public InterpreterReply interpret(Locale locale, InterpreterContext interpreterContext)
            throws InterpretationException {
        ChatGPTHandler handler = this.handler;
        ChatGPTApiClient client = handler != null ? handler.getApiClient() : null;
        ChatGPTConfiguration config = handler != null ? handler.getConfigAs() : null;
        if (handler == null || client == null || config == null) {
            throw missingConfiguration(handler, locale);
        }
        ChatGPTChatModel model = new ChatGPTChatModel(client, handler::getApiClient, config,
                handler.getTranslationProvider());
        int maxRounds = config.maxModelTurns > 0 ? config.maxModelTurns : DEFAULT_MAX_MODEL_TURNS;
        return handler.getToolLoop().run(model, interpreterContext, locale, maxRounds);
    }

    private InterpretationException missingConfiguration(@Nullable ChatGPTHandler handler, Locale locale) {
        logger.debug("Cannot interpret, as the Thing is not initialized");
        return new InterpretationException(handler == null ? ChatGPTChatModel.DEFAULT_ERROR_MISSING_CONFIG
                : ChatGPTChatModel.localized(handler.getTranslationProvider(),
                        ChatGPTChatModel.ERROR_KEY_MISSING_CONFIG, ChatGPTChatModel.DEFAULT_ERROR_MISSING_CONFIG,
                        locale));
    }
}
