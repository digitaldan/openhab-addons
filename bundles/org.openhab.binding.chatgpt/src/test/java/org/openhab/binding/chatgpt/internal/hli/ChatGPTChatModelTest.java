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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.chatgpt.internal.ChatGPTConfiguration;
import org.openhab.binding.chatgpt.internal.api.ChatGPTApiClient;
import org.openhab.binding.chatgpt.internal.api.ChatGPTApiException;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.voice.text.interpreter.llm.ChatModelException;
import org.openhab.core.voice.text.interpreter.llm.ModelMessage;
import org.openhab.core.voice.text.interpreter.llm.ModelReply;
import org.openhab.core.voice.text.interpreter.llm.ModelRequest;
import org.openhab.core.voice.text.interpreter.llm.ModelTool;
import org.openhab.core.voice.text.interpreter.llm.ModelToolCall;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Unit tests for {@link ChatGPTChatModel}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ChatGPTChatModelTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final ModelRequest HELLO = new ModelRequest("", List.of(new ModelMessage.User("Turn on the lamp")),
            List.of(), Locale.ENGLISH);
    // as core builds it from the conversation history
    private static final ModelRequest HISTORY_WITH_THINKING = new ModelRequest("", List.of( //
            new ModelMessage.User("Are the lamps on?"), //
            new ModelMessage.Assistant("Let me check.", "The user asks about the lamps."), //
            new ModelMessage.ToolCalls(List.of(new ModelToolCall("call1", "get_state", arguments("Lamp"), null),
                    new ModelToolCall("call2", "get_state", arguments("Desk_Lamp"), null))), //
            new ModelMessage.ToolResult("call1", "get_state", "ON"), //
            new ModelMessage.ToolResult("call2", "get_state", "ON"), //
            new ModelMessage.Assistant("Both lamps are on.", "Both results are ON."), //
            new ModelMessage.User("Turn them off"), //
            new ModelMessage.ToolCalls(
                    List.of(new ModelToolCall("call3", "set_state", arguments("Lamp"), null),
                            new ModelToolCall("call4", "set_state", arguments("Desk_Lamp"), null)),
                    "Two calls are needed."),
            new ModelMessage.ToolResult("call3", "set_state", "Done"), //
            new ModelMessage.ToolResult("call4", "set_state", "Done"), //
            new ModelMessage.Assistant("Both lamps are off.", " ")), List.of(), Locale.ENGLISH);

    private final HttpClient httpClient = mock(HttpClient.class);
    private final Request request = mock(Request.class);
    private final ContentResponse response = mock(ContentResponse.class);
    private final TranslationProvider translationProvider = mock(TranslationProvider.class);
    private @NonNullByDefault({}) ChatGPTChatModel model;

    @BeforeEach
    public void setUp() throws Exception {
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(HttpStatus.OK_200);
        reply("""
                {"role": "assistant", "content": "Done."}""", "stop");

        model = model("https://api.openai.com/v1");
    }

    @Test
    public void testMapsEachMessageType() throws Exception {
        model.send(new ModelRequest("Be brief.", List.of( //
                new ModelMessage.User("Is the lamp on?"), //
                new ModelMessage.Assistant("Let me check."), //
                new ModelMessage.ToolCalls(List.of(new ModelToolCall("call1", "get_state", arguments("Lamp"), null),
                        new ModelToolCall("call2", "get_state", arguments("Fan"), null))), //
                new ModelMessage.ToolResult("call1", "get_state", "ON"), //
                new ModelMessage.ToolResult("call2", "get_state", "OFF"), //
                new ModelMessage.Assistant("The lamp is on."), //
                new ModelMessage.User("Turn it off"), //
                new ModelMessage.ToolCalls(
                        List.of(new ModelToolCall("h00000001", "set_state", arguments("Lamp"), null))),
                new ModelMessage.ToolResult("h00000001", "set_state", "Done")), List.of(), Locale.ENGLISH));

        JsonNode messages = sentBody().get("messages");
        assertEquals(9, messages.size());
        assertMessage(messages.get(0), "system", "Be brief.");
        assertMessage(messages.get(1), "user", "Is the lamp on?");

        JsonNode merged = messages.get(2);
        assertMessage(merged, "assistant", "Let me check.");
        assertEquals(2, merged.get("tool_calls").size());
        JsonNode firstCall = merged.get("tool_calls").get(0);
        assertEquals("call1", firstCall.get("id").asString());
        assertEquals("function", firstCall.get("type").asString());
        assertEquals("get_state", firstCall.get("function").get("name").asString());
        assertTrue(firstCall.get("function").get("arguments").isString());
        assertEquals(JSON.readTree("{\"item\":\"Lamp\"}"),
                JSON.readTree(firstCall.get("function").get("arguments").asString()));
        assertEquals("call2", merged.get("tool_calls").get(1).get("id").asString());

        assertToolResult(messages.get(3), "call1", "get_state", "ON");
        assertToolResult(messages.get(4), "call2", "get_state", "OFF");
        assertMessage(messages.get(5), "assistant", "The lamp is on.");
        assertFalse(messages.get(5).has("tool_calls"));
        assertMessage(messages.get(6), "user", "Turn it off");

        JsonNode callsOnly = messages.get(7);
        assertEquals("assistant", callsOnly.get("role").asString());
        assertFalse(callsOnly.has("content"));
        assertEquals("h00000001", callsOnly.get("tool_calls").get(0).get("id").asString());
        assertToolResult(messages.get(8), "h00000001", "set_state", "Done");
    }

    @Test
    public void testOmitsSystemMessageWhenPromptIsEmpty() throws Exception {
        model.send(HELLO);

        JsonNode messages = sentBody().get("messages");
        assertEquals(1, messages.size());
        assertMessage(messages.get(0), "user", "Turn on the lamp");
    }

    @Test
    public void testPassesToolSchemaThrough() throws Exception {
        Map<String, Object> schema = Map.of("type", "object", //
                "properties", Map.of( //
                        "item", Map.of("type", "string", "description", "The Item name"), //
                        "state", Map.of("type", "string", "enum", List.of("ON", "OFF")), //
                        "tags", Map.of("type", "array", "items", Map.of("type", "string")), //
                        "options", Map.of("type", "object", "additionalProperties", true)), //
                "required", List.of("item"));

        model.send(new ModelRequest("", List.of(new ModelMessage.User("Turn on the lamp")),
                List.of(new ModelTool("set_state", "Sends a command to an Item.", schema)), Locale.ENGLISH));

        JsonNode body = sentBody();
        assertEquals("auto", body.get("tool_choice").asString());
        assertEquals(1, body.get("tools").size());
        JsonNode tool = body.get("tools").get(0);
        assertEquals("function", tool.get("type").asString());
        JsonNode function = tool.get("function");
        assertEquals("set_state", function.get("name").asString());
        assertEquals("Sends a command to an Item.", function.get("description").asString());
        assertEquals(JSON.valueToTree(schema), function.get("parameters"));
        assertFalse(function.has("strict"));
    }

    @Test
    public void testSendsNoToolsWhenNoneAreOffered() throws Exception {
        model.send(HELLO);

        JsonNode body = sentBody();
        assertFalse(body.has("tools"));
        assertFalse(body.has("tool_choice"));
    }

    @Test
    public void testReturnsTextAndToolCallsWhenFinishReasonIsStop() throws Exception {
        reply("""
                {"role": "assistant", "content": "Turning it on.", "tool_calls": [{"id": "call_1", "type": "function",
                "function": {"name": "set_state", "arguments": "{\\"item\\": \\"Lamp\\", \\"state\\": \\"ON\\"}"}}]}""",
                "stop");

        ModelReply reply = model.send(HELLO);

        assertEquals("Turning it on.", reply.text());
        assertNull(reply.thinking());
        assertEquals(1, reply.toolCalls().size());
        ModelToolCall call = reply.toolCalls().getFirst();
        assertEquals("call_1", call.id());
        assertEquals("set_state", call.name());
        assertEquals(Map.of("item", "Lamp", "state", "ON"), call.arguments());
        assertNull(call.providerData());
    }

    @Test
    public void testGeneratesMissingCallIds() throws Exception {
        reply("""
                {"role": "assistant", "tool_calls": [
                {"type": "function", "function": {"name": "get_state", "arguments": "{}"}},
                {"id": "", "type": "function", "function": {"name": "get_state", "arguments": ""}}]}""", "tool_calls");

        ModelReply reply = model.send(HELLO);

        assertNull(reply.text());
        assertEquals(2, reply.toolCalls().size());
        String first = reply.toolCalls().get(0).id();
        String second = reply.toolCalls().get(1).id();
        assertTrue(first.matches("[A-Za-z0-9]{9}"), first);
        assertTrue(second.matches("[A-Za-z0-9]{9}"), second);
        assertNotEquals(first, second);
        assertEquals(Map.of(), reply.toolCalls().get(1).arguments());
    }

    @Test
    public void testReturnsReasoningContentAsThinking() throws Exception {
        reply("""
                {"role": "assistant", "content": "It is on.", "reasoning_content": "The user asks about the lamp."}""",
                "stop");

        ModelReply reply = model.send(HELLO);

        assertEquals("It is on.", reply.text());
        assertEquals("The user asks about the lamp.", reply.thinking());
    }

    @Test
    public void testReturnsReasoningAsThinking() throws Exception {
        reply("""
                {"role": "assistant", "content": "It is on.", "reasoning": "The user asks about the lamp."}""", "stop");

        ModelReply reply = model.send(HELLO);

        assertEquals("The user asks about the lamp.", reply.thinking());
    }

    @Test
    public void testPrefersReasoningContentOverReasoning() throws Exception {
        reply("""
                {"role": "assistant", "content": "It is on.", "reasoning_content": "From reasoning_content.",
                "reasoning": "From reasoning."}""", "stop");

        ModelReply reply = model.send(HELLO);

        assertEquals("From reasoning_content.", reply.thinking());
    }

    @Test
    public void testIgnoresReasoningThatIsNotText() throws Exception {
        reply("""
                {"role": "assistant", "content": "It is on.", "reasoning": {"summary": "The user asks."}}""", "stop");

        ModelReply reply = model.send(HELLO);

        assertEquals("It is on.", reply.text());
        assertNull(reply.thinking());
    }

    @Test
    public void testReturnsReasoningContentWithToolCallsAsThinking() throws Exception {
        reply("""
                {"role": "assistant", "content": null, "reasoning_content": "The lamp state is needed.",
                "tool_calls": [{"id": "call_1", "type": "function", "function": {"name": "get_state",
                "arguments": "{}"}}]}""", "tool_calls");

        ModelReply reply = model.send(HELLO);

        assertEquals("The lamp state is needed.", reply.thinking());
        assertNull(reply.toolCalls().getFirst().providerData());
    }

    @ParameterizedTest
    @ValueSource(strings = { "https://api.deepseek.com", "https://API.DeepSeek.com/v1" })
    public void testSendsThinkingBackToDeepSeek(String baseUrl) throws Exception {
        model(baseUrl).send(HISTORY_WITH_THINKING);

        JsonNode messages = sentBody().get("messages");
        assertEquals(10, messages.size());
        assertMessage(messages.get(1), "assistant", "Let me check.");
        assertEquals(2, messages.get(1).get("tool_calls").size());
        assertEquals("The user asks about the lamps.", messages.get(1).get("reasoning_content").asString());
        assertMessage(messages.get(4), "assistant", "Both lamps are on.");
        assertEquals("Both results are ON.", messages.get(4).get("reasoning_content").asString());
        assertFalse(messages.get(6).has("content"));
        assertEquals(2, messages.get(6).get("tool_calls").size());
        assertEquals("Two calls are needed.", messages.get(6).get("reasoning_content").asString());
        // blank thinking is not sent
        assertFalse(messages.get(9).has("reasoning_content"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "https://api.openai.com/v1", "https://openrouter.ai/api/v1", "http://localhost:11434/v1" })
    public void testSendsNoThinkingToOtherServers(String baseUrl) throws Exception {
        model(baseUrl).send(HISTORY_WITH_THINKING);

        JsonNode messages = sentBody().get("messages");
        assertEquals(10, messages.size());
        for (JsonNode message : messages) {
            assertFalse(message.has("reasoning_content"), message.toString());
            assertFalse(message.has("reasoning"), message.toString());
        }
    }

    @Test
    public void testFailsWhenMaxTokensWereReached() {
        reply("""
                {"role": "assistant", "content": null, "reasoning_content": "Thinking..."}""", "length");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the maximum number of tokens was reached.", e.getMessage());
    }

    @Test
    public void testFailsWhenMaxTokensWereReachedWithPartialText() {
        reply("""
                {"role": "assistant", "content": "The lamp in the kitchen is"}""", "length");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the maximum number of tokens was reached.", e.getMessage());
    }

    @Test
    public void testFailsWhenContentFilterBlockedTheAnswer() {
        reply("""
                {"role": "assistant", "content": ""}""", "content_filter");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the answer was blocked by the content filter.", e.getMessage());
    }

    @Test
    public void testFailsWhenContentFilterBlockedPartOfTheAnswer() {
        reply("""
                {"role": "assistant", "content": "Here is how to"}""", "content_filter");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the answer was blocked by the content filter.", e.getMessage());
    }

    @Test
    public void testFailsOnEmptyAnswer() {
        reply("""
                {"role": "assistant", "content": " "}""", "stop");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the AI service returned an empty answer.", e.getMessage());
    }

    @Test
    public void testFailsWithoutChoices() {
        when(response.getContentAsString()).thenReturn("{\"choices\": []}");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot interpret due to a technical problem.", e.getMessage());
    }

    @Test
    public void testLocalizesErrorsWithTheRequestLocale() {
        reply("""
                {"role": "assistant"}""", "length");
        when(translationProvider.getText(any(), eq("hli.error.max-tokens"), anyString(), eq(Locale.GERMAN)))
                .thenReturn("Die maximale Anzahl an Tokens wurde erreicht.");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model
                .send(new ModelRequest("", List.of(new ModelMessage.User("Hallo")), List.of(), Locale.GERMAN)));

        assertEquals("Die maximale Anzahl an Tokens wurde erreicht.", e.getMessage());
    }

    @Test
    public void testSendsNothingWhenTheThingHasNoClient() {
        ChatGPTApiClient client = new ChatGPTApiClient(httpClient, "test-api-key", "https://api.openai.com/v1");
        ChatGPTChatModel model = new ChatGPTChatModel(client, () -> null, new ChatGPTConfiguration(),
                translationProvider);

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot interpret due to missing configuration.", e.getMessage());
        verifyNoInteractions(httpClient);
    }

    @Test
    public void testSendsNothingWhenTheThingHasAnotherClient() {
        ChatGPTApiClient client = new ChatGPTApiClient(httpClient, "test-api-key", "https://api.openai.com/v1");
        ChatGPTApiClient newClient = new ChatGPTApiClient(httpClient, "new-api-key", "https://api.openai.com/v1");
        ChatGPTChatModel model = new ChatGPTChatModel(client, () -> newClient, new ChatGPTConfiguration(),
                translationProvider);

        assertThrows(ChatModelException.class, () -> model.send(HELLO));

        verifyNoInteractions(httpClient);
    }

    @Test
    public void testMapsHttpErrors() {
        when(response.getStatus()).thenReturn(HttpStatus.INTERNAL_SERVER_ERROR_500);
        when(response.getContentAsString()).thenReturn("{\"error\": {\"message\": \"Server error\"}}");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot interpret due to a technical problem.", e.getMessage());
        assertInstanceOf(ChatGPTApiException.class, e.getCause());
    }

    @Test
    public void testFailsOnInvalidArguments() {
        reply("""
                {"role": "assistant", "tool_calls": [{"id": "call_1", "type": "function",
                "function": {"name": "set_state", "arguments": "{\\"item\\": "}}]}""", "tool_calls");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot interpret due to a technical problem.", e.getMessage());
        verify(translationProvider).getText(any(), eq("hli.error.technical-problem"), anyString(), eq(Locale.ENGLISH));
    }

    @Test
    public void testFailsOnArgumentsThatAreNotAnObject() {
        reply("""
                {"role": "assistant", "tool_calls": [{"id": "call_1", "type": "function",
                "function": {"name": "set_state", "arguments": "[\\"Lamp\\", \\"ON\\"]"}}]}""", "tool_calls");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot interpret due to a technical problem.", e.getMessage());
    }

    @Test
    public void testIgnoresToolCallsOfOtherTypes() throws Exception {
        reply("""
                {"role": "assistant", "tool_calls": [
                {"id": "call_1", "type": "custom", "function": {"name": "shell", "arguments": "{}"}},
                {"id": "call_2", "type": "function", "function": {"name": "get_state", "arguments": "{}"}}]}""",
                "tool_calls");

        ModelReply reply = model.send(HELLO);

        assertEquals(1, reply.toolCalls().size());
        assertEquals("call_2", reply.toolCalls().getFirst().id());
    }

    @Test
    public void testReportsMaxTokensForArgumentsCutOffByTheTokenLimit() {
        reply("""
                {"role": "assistant", "tool_calls": [{"id": "call_1", "type": "function",
                "function": {"name": "set_state", "arguments": "{\\"item\\": \\"La"}}]}""", "length");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the maximum number of tokens was reached.", e.getMessage());
    }

    @Test
    public void testFailsWhenMaxTokensWereReachedBeforeTheArguments() {
        reply("""
                {"role": "assistant", "tool_calls": [{"id": "call_1", "type": "function",
                "function": {"name": "open_garage", "arguments": ""}}]}""", "length");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the maximum number of tokens was reached.", e.getMessage());
    }

    @Test
    public void testFailsWhenMaxTokensWereReachedAfterACompleteToolCall() {
        reply("""
                {"role": "assistant", "content": "Turning it on.", "tool_calls": [
                {"id": "call_1", "type": "function",
                "function": {"name": "set_state", "arguments": "{\\"item\\": \\"Lamp\\", \\"state\\": \\"ON\\"}"}},
                {"id": "call_2", "type": "function", "function": {"name": "set_state"}}]}""", "length");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the maximum number of tokens was reached.", e.getMessage());
    }

    @Test
    public void testFailsWhenContentFilterBlockedAReplyWithToolCalls() {
        reply("""
                {"role": "assistant", "content": "Here is how to", "tool_calls": [{"id": "call_1", "type": "function",
                "function": {"name": "set_state", "arguments": "{\\"item\\": \\"Lamp\\", \\"state\\": \\"ON\\"}"}}]}""",
                "content_filter");

        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(HELLO));

        assertEquals("Cannot answer, as the answer was blocked by the content filter.", e.getMessage());
    }

    private void reply(String message, String finishReason) {
        when(response.getContentAsString()).thenReturn("""
                {"id": "chatcmpl-1", "object": "chat.completion", "choices": [
                {"index": 0, "message": %s, "finish_reason": "%s"}]}""".formatted(message, finishReason));
    }

    private JsonNode sentBody() throws IOException {
        ArgumentCaptor<Request.Content> content = ArgumentCaptor.forClass(Request.Content.class);
        verify(request).body(content.capture());
        return JSON.readTree(Content.Source.asString(content.getValue(), StandardCharsets.UTF_8));
    }

    private ChatGPTChatModel model(String baseUrl) {
        ChatGPTConfiguration config = new ChatGPTConfiguration();
        config.baseUrl = baseUrl;
        ChatGPTApiClient client = new ChatGPTApiClient(httpClient, "test-api-key", baseUrl);
        return new ChatGPTChatModel(client, () -> client, config, translationProvider);
    }

    private static Map<String, @Nullable Object> arguments(String item) {
        Map<String, @Nullable Object> arguments = new LinkedHashMap<>();
        arguments.put("item", item);
        return arguments;
    }

    private static void assertMessage(JsonNode message, String role, String content) {
        assertEquals(role, message.get("role").asString());
        assertEquals(content, message.get("content").asString());
    }

    private static void assertToolResult(JsonNode message, String callId, String name, String content) {
        assertMessage(message, "tool", content);
        assertEquals(callId, message.get("tool_call_id").asString());
        assertEquals(name, message.get("name").asString());
    }
}
