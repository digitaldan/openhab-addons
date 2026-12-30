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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.chatgpt.internal.ChatGPTConfiguration;
import org.openhab.binding.chatgpt.internal.ChatGPTHandler;
import org.openhab.binding.chatgpt.internal.api.ChatGPTApiClient;
import org.openhab.binding.chatgpt.internal.api.dto.ChatMessage;
import org.openhab.binding.chatgpt.internal.api.dto.ChatResponse;
import org.openhab.binding.chatgpt.internal.api.dto.ChatTools;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.InterpreterContext;
import org.openhab.core.voice.text.InterpreterReply;
import org.openhab.core.voice.text.conversation.Conversation;
import org.openhab.core.voice.text.interpreter.llm.ChatModel;
import org.openhab.core.voice.text.interpreter.llm.ChatModelException;
import org.openhab.core.voice.text.interpreter.llm.ModelMessage;
import org.openhab.core.voice.text.interpreter.llm.ModelRequest;
import org.openhab.core.voice.text.interpreter.llm.ToolLoop;

/**
 * Unit tests for {@link ChatGPTHLIService}.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Tests for the tool loop
 */
public class ChatGPTHLIServiceTest {

    private final ToolLoop toolLoop = mock(ToolLoop.class);

    @Test
    public void testGetIdAndGetLabel() {
        ChatGPTHLIService service = new ChatGPTHLIService();

        ChatGPTHandler handler = mock(ChatGPTHandler.class);
        Thing thing = mock(Thing.class);
        ThingUID thingUid = new ThingUID("chatgpt:account:ollama");

        when(thing.getUID()).thenReturn(thingUid);
        when(thing.getLabel()).thenReturn("Ollama");
        when(handler.getThing()).thenReturn(thing);

        service.setThingHandler(handler);

        assertEquals("chatgpt:ollama", service.getId());
        assertEquals("ChatGPT Interpreter (Ollama)", service.getLabel(null));
        assertEquals("ChatGPT Interpreter (Ollama)", service.getLabel(Locale.ENGLISH));
    }

    @Test
    public void testGetLabelWithNullLabelFallback() {
        ChatGPTHLIService service = new ChatGPTHLIService();

        ChatGPTHandler handler = mock(ChatGPTHandler.class);
        Thing thing = mock(Thing.class);
        ThingUID thingUid = new ThingUID("chatgpt:account:ollama");

        when(thing.getUID()).thenReturn(thingUid);
        when(thing.getLabel()).thenReturn(null);
        when(handler.getThing()).thenReturn(thing);

        service.setThingHandler(handler);

        assertEquals("ChatGPT Interpreter (ollama)", service.getLabel(null));
    }

    @Test
    public void testIdUniquenessAcrossThings() {
        ChatGPTHLIService service1 = new ChatGPTHLIService();
        ChatGPTHLIService service2 = new ChatGPTHLIService();

        ChatGPTHandler handler1 = mock(ChatGPTHandler.class);
        Thing thing1 = mock(Thing.class);
        ThingUID thingUid1 = new ThingUID("chatgpt:account:ollama");
        when(thing1.getUID()).thenReturn(thingUid1);
        when(handler1.getThing()).thenReturn(thing1);

        ChatGPTHandler handler2 = mock(ChatGPTHandler.class);
        Thing thing2 = mock(Thing.class);
        ThingUID thingUid2 = new ThingUID("chatgpt:account:mistral");
        when(thing2.getUID()).thenReturn(thingUid2);
        when(handler2.getThing()).thenReturn(thing2);

        service1.setThingHandler(handler1);
        service2.setThingHandler(handler2);

        assertNotEquals(service1.getId(), service2.getId());
        assertEquals("chatgpt:ollama", service1.getId());
        assertEquals("chatgpt:mistral", service2.getId());
    }

    @Test
    public void testInterpretHandsModelAndMaxModelTurnsToToolLoop() throws Exception {
        ChatGPTApiClient client = mock(ChatGPTApiClient.class);
        ChatGPTConfiguration config = new ChatGPTConfiguration();
        config.model = "test-model";
        config.maxModelTurns = 3;
        ChatGPTHLIService service = new ChatGPTHLIService();
        service.setThingHandler(handler(client, config));

        InterpreterContext context = new InterpreterContext(mock(Conversation.class), List.of(), null, null);
        when(toolLoop.run(any(), any(), any(), anyInt())).thenReturn(InterpreterReply.question("Which lamp?"));

        assertEquals(InterpreterReply.question("Which lamp?"), service.interpret(Locale.ENGLISH, context));

        ArgumentCaptor<ChatModel> modelCaptor = ArgumentCaptor.forClass(ChatModel.class);
        verify(toolLoop).run(modelCaptor.capture(), same(context), eq(Locale.ENGLISH), eq(3));
        ChatModel model = assertInstanceOf(ChatGPTChatModel.class, modelCaptor.getValue());

        // the model sends to the Thing's client with the Thing's settings
        when(client.sendPrompt(anyString(), anyList(), any(), any(), any(), anyList(), anyString(), any()))
                .thenReturn(response("Hello"));
        model.send(new ModelRequest("", List.of(new ModelMessage.User("Hi")), List.of(), Locale.ENGLISH));
        verify(client).sendPrompt(eq("test-model"), anyList(), any(), any(), any(), anyList(), anyString(), any());
    }

    @Test
    public void testInterpretUsesDefaultForInvalidMaxModelTurns() throws Exception {
        ChatGPTConfiguration config = new ChatGPTConfiguration();
        config.maxModelTurns = 0;
        ChatGPTHLIService service = new ChatGPTHLIService();
        service.setThingHandler(handler(mock(ChatGPTApiClient.class), config));
        InterpreterContext context = new InterpreterContext(mock(Conversation.class), List.of(), null, null);

        service.interpret(Locale.ENGLISH, context);

        verify(toolLoop).run(any(), same(context), eq(Locale.ENGLISH), eq(10));
    }

    @Test
    public void testModelSendsNothingAfterTheThingLostItsClient() throws Exception {
        ChatGPTApiClient client = mock(ChatGPTApiClient.class);
        ChatGPTHandler handler = handler(client, new ChatGPTConfiguration());
        ChatGPTHLIService service = new ChatGPTHLIService();
        service.setThingHandler(handler);
        service.interpret(Locale.ENGLISH, new InterpreterContext(mock(Conversation.class), List.of(), null, null));
        ArgumentCaptor<ChatModel> modelCaptor = ArgumentCaptor.forClass(ChatModel.class);
        verify(toolLoop).run(modelCaptor.capture(), any(), any(), anyInt());

        when(handler.getApiClient()).thenReturn(null);

        ChatModelException e = assertThrows(ChatModelException.class, () -> modelCaptor.getValue()
                .send(new ModelRequest("", List.of(new ModelMessage.User("Hi")), List.of(), Locale.ENGLISH)));
        assertEquals("Cannot interpret due to missing configuration.", e.getMessage());
        verifyNoInteractions(client);
    }

    @Test
    public void testInterpretFailsWithoutApiClient() {
        ChatGPTHLIService service = new ChatGPTHLIService();
        service.setThingHandler(handler(null, new ChatGPTConfiguration()));
        InterpreterContext context = new InterpreterContext(mock(Conversation.class), List.of(), null, null);

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> service.interpret(Locale.ENGLISH, context));

        assertEquals("Cannot interpret due to missing configuration.", e.getMessage());
        verifyNoInteractions(toolLoop);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testInterpretTextSendsSinglePromptWithoutTools() throws Exception {
        ChatGPTApiClient client = mock(ChatGPTApiClient.class);
        ChatGPTHLIService service = new ChatGPTHLIService();
        service.setThingHandler(handler(client, new ChatGPTConfiguration()));
        when(client.sendPrompt(anyString(), anyList(), any(), any(), any(), anyList(), anyString(), any()))
                .thenReturn(response("Paris"));

        assertEquals("Paris", service.interpret(Locale.ENGLISH, "What is the capital of France?"));

        ArgumentCaptor<List<ChatMessage>> messages = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<ChatTools>> tools = ArgumentCaptor.forClass(List.class);
        verify(client).sendPrompt(anyString(), messages.capture(), any(), any(), any(), tools.capture(), anyString(),
                any());
        assertEquals(2, messages.getValue().size());
        assertEquals("system", messages.getValue().get(0).getRole());
        assertEquals("What is the capital of France?", messages.getValue().get(1).getContent());
        assertEquals(List.of(), tools.getValue());
        verifyNoInteractions(toolLoop);
    }

    private ChatGPTHandler handler(ChatGPTApiClient client, ChatGPTConfiguration config) {
        ChatGPTHandler handler = mock(ChatGPTHandler.class);
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("chatgpt:account:openai"));
        when(handler.getThing()).thenReturn(thing);
        when(handler.getApiClient()).thenReturn(client);
        when(handler.getConfigAs()).thenReturn(config);
        when(handler.getTranslationProvider()).thenReturn(mock(TranslationProvider.class));
        when(handler.getToolLoop()).thenReturn(toolLoop);
        return handler;
    }

    private static ChatResponse response(String content) {
        ChatMessage message = new ChatMessage();
        message.setRole("assistant");
        message.setContent(content);
        ChatResponse.Choice choice = new ChatResponse.Choice();
        choice.setChatMessage(message);
        choice.setFinishReason("stop");
        ChatResponse response = new ChatResponse();
        response.setChoices(List.of(choice));
        return response;
    }
}
