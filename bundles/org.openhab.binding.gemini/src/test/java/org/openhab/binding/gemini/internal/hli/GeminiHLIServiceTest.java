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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.gemini.internal.GeminiBindingConstants;
import org.openhab.binding.gemini.internal.GeminiConfiguration;
import org.openhab.binding.gemini.internal.GeminiHandler;
import org.openhab.binding.gemini.internal.api.GeminiApiClient;
import org.openhab.binding.gemini.internal.api.dto.GeminiContent;
import org.openhab.binding.gemini.internal.api.dto.GeminiPart;
import org.openhab.binding.gemini.internal.api.dto.request.GeminiRequest;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiCandidate;
import org.openhab.binding.gemini.internal.api.dto.response.GeminiResponse;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.InterpreterContext;
import org.openhab.core.voice.text.InterpreterReply;
import org.openhab.core.voice.text.conversation.Conversation;
import org.openhab.core.voice.text.interpreter.llm.ChatModelException;
import org.openhab.core.voice.text.interpreter.llm.ToolLoop;

/**
 * Tests for {@link GeminiHLIService}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class GeminiHLIServiceTest {

    private final GeminiConfiguration config = new GeminiConfiguration();

    private @NonNullByDefault({}) GeminiHandler handler;
    private @NonNullByDefault({}) Thing thing;
    private @NonNullByDefault({}) ToolLoop toolLoop;
    private @NonNullByDefault({}) GeminiApiClient client;

    private static <T> T typedMock(Class<T> clazz) {
        return Objects.requireNonNull(mock(clazz));
    }

    @BeforeEach
    public void setUp() {
        thing = typedMock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("gemini:account:home"));
        when(thing.getLabel()).thenReturn("Home");
        toolLoop = typedMock(ToolLoop.class);
        client = typedMock(GeminiApiClient.class);

        handler = typedMock(GeminiHandler.class);
        when(handler.getThing()).thenReturn(thing);
        when(handler.getToolLoop()).thenReturn(toolLoop);
        when(handler.getTranslationProvider()).thenReturn(typedMock(TranslationProvider.class));
        when(handler.getApiClient()).thenReturn(client);
        when(handler.getGeminiConfiguration()).thenReturn(config);
    }

    @Test
    public void idAndLabelBelongToTheThing() {
        GeminiHLIService service = service(handler);

        assertEquals("gemini:home", service.getId());
        assertEquals("Gemini Interpreter (Home)", service.getLabel(null));
        assertEquals("Gemini Interpreter (Home)", service.getLabel(Locale.GERMAN));
    }

    @Test
    public void labelFallsBackToThingId() {
        when(thing.getLabel()).thenReturn(null);

        assertEquals("Gemini Interpreter (home)", service(handler).getLabel(null));
    }

    @Test
    public void eachThingHasItsOwnId() {
        Thing otherThing = typedMock(Thing.class);
        when(otherThing.getUID()).thenReturn(new ThingUID("gemini:account:office"));
        GeminiHandler otherHandler = typedMock(GeminiHandler.class);
        when(otherHandler.getThing()).thenReturn(otherThing);

        GeminiHLIService home = service(handler);
        GeminiHLIService office = service(otherHandler);

        assertNotEquals(home.getId(), office.getId());
        assertEquals("gemini:office", office.getId());
    }

    @Test
    public void interpretHandsTheConversationToTheToolLoop() throws Exception {
        config.maxModelTurns = 7;
        InterpreterContext context = new InterpreterContext(typedMock(Conversation.class), List.of(), null, null);
        when(toolLoop.run(any(), any(), any(), anyInt())).thenReturn(InterpreterReply.question("Which lamp?"));

        InterpreterReply reply = service(handler).interpret(Locale.ENGLISH, context);

        assertEquals(InterpreterReply.question("Which lamp?"), reply);
        verify(toolLoop).run(any(GeminiChatModel.class), same(context), eq(Locale.ENGLISH), eq(7));
    }

    @Test
    public void invalidMaxModelTurnsFallBackToDefault() throws Exception {
        config.maxModelTurns = 0;
        InterpreterContext context = new InterpreterContext(typedMock(Conversation.class), List.of(), null, null);

        service(handler).interpret(Locale.ENGLISH, context);

        verify(toolLoop).run(any(GeminiChatModel.class), same(context), eq(Locale.ENGLISH),
                eq(GeminiBindingConstants.DEFAULT_MAX_MODEL_TURNS));
    }

    @Test
    public void interpretWithoutClientFails() throws Exception {
        when(handler.getApiClient()).thenReturn(null);
        InterpreterContext context = new InterpreterContext(typedMock(Conversation.class), List.of(), null, null);

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> service(handler).interpret(Locale.ENGLISH, context));

        assertEquals("Cannot interpret due to missing configuration.", e.getMessage());
        verify(toolLoop, never()).run(any(), any(), any(), anyInt());
    }

    @Test
    public void interpretWithoutThingFails() {
        InterpreterContext context = new InterpreterContext(typedMock(Conversation.class), List.of(), null, null);

        assertThrows(InterpretationException.class, () -> new GeminiHLIService().interpret(Locale.ENGLISH, context));
    }

    @Test
    public void interpretTextSendsOnePromptWithoutTools() throws Exception {
        GeminiPart part = new GeminiPart("Paris.", null, null, null, null);
        GeminiResponse response = new GeminiResponse(
                List.of(new GeminiCandidate(new GeminiContent("model", List.of(part)), "STOP")), null, null);
        when(client.generateContent(anyString(), any(GeminiRequest.class), any())).thenReturn(response);

        String answer = service(handler).interpret(Locale.ENGLISH, "What is the capital of France?");

        assertEquals("Paris.", answer);
        ArgumentCaptor<GeminiRequest> captor = ArgumentCaptor.captor();
        verify(client).generateContent(eq(config.model), captor.capture(), eq(config.requestTimeout));
        GeminiRequest request = captor.getValue();
        assertNull(request.tools());
        List<GeminiContent> contents = Objects.requireNonNull(request.contents());
        assertEquals(1, contents.size());
        assertEquals("What is the capital of France?",
                Objects.requireNonNull(contents.getFirst().parts()).getFirst().text());
        GeminiContent systemInstruction = Objects.requireNonNull(request.systemInstruction());
        assertEquals(GeminiBindingConstants.DEFAULT_SYSTEM_MESSAGE,
                Objects.requireNonNull(systemInstruction.parts()).getFirst().text());
        verify(toolLoop, never()).run(any(), any(), any(), anyInt());
    }

    @Test
    public void interpretTextFailureKeepsTheModelMessage() throws Exception {
        GeminiResponse response = new GeminiResponse(List.of(), null, null);
        when(client.generateContent(anyString(), any(GeminiRequest.class), any())).thenReturn(response);

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> service(handler).interpret(Locale.ENGLISH, "Hi"));

        assertEquals("Gemini did not answer.", e.getMessage());
        assertInstanceOf(ChatModelException.class, e.getCause());
    }

    private static GeminiHLIService service(GeminiHandler handler) {
        GeminiHLIService service = new GeminiHLIService();
        service.setThingHandler(handler);
        return service;
    }
}
