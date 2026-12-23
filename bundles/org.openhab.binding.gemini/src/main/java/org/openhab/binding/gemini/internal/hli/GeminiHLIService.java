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

import static org.openhab.binding.gemini.internal.GeminiBindingConstants.BINDING_ID;
import static org.openhab.binding.gemini.internal.GeminiBindingConstants.DEFAULT_MAX_MODEL_TURNS;
import static org.openhab.binding.gemini.internal.GeminiBindingConstants.DEFAULT_SYSTEM_MESSAGE;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.gemini.internal.GeminiConfiguration;
import org.openhab.binding.gemini.internal.GeminiHandler;
import org.openhab.binding.gemini.internal.api.GeminiApiClient;
import org.openhab.core.thing.Thing;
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
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * The {@link GeminiHLIService} is a {@link HumanLanguageInterpreter} implementation based on Google Gemini. Each
 * Gemini Thing has its own interpreter with the id {@code gemini:<thingId>}.
 * <p>
 * Tools, permissions, confirmations and the conversation are handled by the core
 * {@link org.openhab.core.voice.text.interpreter.llm.ToolLoop}, which is passed in by the Thing handler.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - One interpreter per Thing, use the core tool loop
 */
@Component(scope = ServiceScope.PROTOTYPE, service = GeminiHLIService.class)
@NonNullByDefault
public class GeminiHLIService implements ThingHandlerService, HumanLanguageInterpreter {
    private static final String LABEL = "Gemini Interpreter";

    private final @Nullable Bundle bundle;

    private @Nullable GeminiHandler handler;

    public GeminiHLIService() {
        this.bundle = FrameworkUtil.getBundle(GeminiHLIService.class);
    }

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        if (handler instanceof GeminiHandler geminiHandler) {
            this.handler = geminiHandler;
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
        GeminiHandler geminiHandler = handler;
        if (geminiHandler != null) {
            return BINDING_ID + ":" + geminiHandler.getThing().getUID().getId();
        }
        return BINDING_ID;
    }

    @Override
    public String getLabel(@Nullable Locale locale) {
        GeminiHandler geminiHandler = handler;
        if (geminiHandler != null) {
            Thing thing = geminiHandler.getThing();
            return LABEL + " (" + Objects.requireNonNullElseGet(thing.getLabel(), () -> thing.getUID().getId()) + ")";
        }
        return LABEL;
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
        GeminiHandler geminiHandler = handler;
        GeminiConfiguration config = geminiHandler != null ? geminiHandler.getGeminiConfiguration() : null;
        GeminiChatModel model = chatModel(geminiHandler, config, locale);
        ModelRequest request = new ModelRequest(DEFAULT_SYSTEM_MESSAGE, List.of(new ModelMessage.User(text)), List.of(),
                locale);
        try {
            ModelReply reply = model.send(request);
            return Objects.requireNonNullElse(reply.text(), "");
        } catch (ChatModelException e) {
            throw new InterpretationException(Objects.requireNonNullElse(e.getMessage(), ""), e);
        }
    }

    @Override
    public InterpreterReply interpret(Locale locale, InterpreterContext interpreterContext)
            throws InterpretationException {
        GeminiHandler geminiHandler = handler;
        GeminiConfiguration config = geminiHandler != null ? geminiHandler.getGeminiConfiguration() : null;
        GeminiChatModel model = chatModel(geminiHandler, config, locale);
        int maxRounds = config != null && config.maxModelTurns > 0 ? config.maxModelTurns : DEFAULT_MAX_MODEL_TURNS;
        return Objects.requireNonNull(geminiHandler).getToolLoop().run(model, interpreterContext, locale, maxRounds);
    }

    private GeminiChatModel chatModel(@Nullable GeminiHandler geminiHandler, @Nullable GeminiConfiguration config,
            Locale locale) throws InterpretationException {
        GeminiApiClient client = geminiHandler != null ? geminiHandler.getApiClient() : null;
        if (geminiHandler == null || client == null || config == null) {
            String message = geminiHandler != null
                    ? GeminiMessage.MISSING_CONFIGURATION.text(geminiHandler.getTranslationProvider(), bundle, locale)
                    : GeminiMessage.MISSING_CONFIGURATION.defaultText();
            throw new InterpretationException(message);
        }
        return new GeminiChatModel(client, config, geminiHandler.getTranslationProvider(), bundle);
    }
}
