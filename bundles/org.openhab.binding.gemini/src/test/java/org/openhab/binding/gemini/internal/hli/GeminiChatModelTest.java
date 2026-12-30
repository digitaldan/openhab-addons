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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
import org.mockito.ArgumentCaptor;
import org.openhab.binding.gemini.internal.GeminiConfiguration;
import org.openhab.binding.gemini.internal.api.GeminiApiClient;
import org.openhab.binding.gemini.internal.api.GeminiApiException;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.voice.text.interpreter.llm.ChatModelException;
import org.openhab.core.voice.text.interpreter.llm.ModelMessage;
import org.openhab.core.voice.text.interpreter.llm.ModelReply;
import org.openhab.core.voice.text.interpreter.llm.ModelRequest;
import org.openhab.core.voice.text.interpreter.llm.ModelTool;
import org.openhab.core.voice.text.interpreter.llm.ModelToolCall;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests for {@link GeminiChatModel}: how core's messages and tools become a Gemini request, and how Gemini's reply
 * becomes a {@link ModelReply} or a localized {@link ChatModelException}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class GeminiChatModelTest {

    private static final String TOOL = "item-command";
    private static final String TEXT_RESPONSE = """
            {"candidates":[{"content":{"role":"model","parts":[{"text":"Done."}]},"finishReason":"STOP"}]}""";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private @NonNullByDefault({}) Request request;
    private @NonNullByDefault({}) TranslationProvider i18nProvider;
    private @NonNullByDefault({}) GeminiChatModel model;

    private static <T> T typedMock(Class<T> clazz) {
        return Objects.requireNonNull(mock(clazz));
    }

    @BeforeEach
    public void setUp() throws Exception {
        HttpClient httpClient = typedMock(HttpClient.class);
        request = typedMock(Request.class);
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any(Request.Content.class))).thenReturn(request);
        respond(HttpStatus.OK_200, TEXT_RESPONSE);

        // German texts are marked, so the tests can tell that the request locale was used
        i18nProvider = typedMock(TranslationProvider.class);
        when(i18nProvider.getText(any(), anyString(), anyString(), any(Locale.class)))
                .thenAnswer(i -> Locale.GERMAN.equals(i.getArgument(3)) ? "de:" + i.getArgument(1) : i.getArgument(2));

        model = new GeminiChatModel(new GeminiApiClient(httpClient, "test-api-key"), new GeminiConfiguration(),
                i18nProvider, null);
    }

    @Test
    public void messagesBecomeContents() throws Exception {
        ModelReply reply = model.send(request("You control a home.", List.of(new ModelMessage.User("Hi"),
                new ModelMessage.Assistant("Hello"), new ModelMessage.User("Turn on the lamp"))));

        assertEquals("Done.", reply.text());
        JsonNode body = requestBody();
        assertEquals("You control a home.", body.get("systemInstruction").get("parts").get(0).get("text").asString());
        JsonNode contents = body.get("contents");
        assertEquals(3, contents.size());
        assertText(contents.get(0), "user", "Hi");
        assertText(contents.get(1), "model", "Hello");
        assertText(contents.get(2), "user", "Turn on the lamp");
        JsonNode generationConfig = body.get("generationConfig");
        assertEquals(2048, generationConfig.get("maxOutputTokens").asInt());
        assertEquals(1.0, generationConfig.get("temperature").asDouble());
        assertEquals("MINIMAL", generationConfig.get("thinkingConfig").get("thinkingLevel").asString());
        assertFalse(body.has("tools"));
    }

    @Test
    public void emptySystemPromptIsLeftOut() throws Exception {
        model.send(request("", List.of(new ModelMessage.User("Hi"))));

        assertFalse(requestBody().has("systemInstruction"));
    }

    @Test
    public void toolsAreSentWithTheirJsonSchema() throws Exception {
        Map<String, Object> schema = Map.of("type", "object", "properties",
                Map.of("item", Map.of("type", "string", "description", "The item", "enum", List.of("Lamp1", "Lamp2")),
                        "levels", Map.of("type", "array", "items", Map.of("type", "number")), "options",
                        Map.of("type", "object", "additionalProperties", true)),
                "required", List.of("item"));
        ModelTool tool = new ModelTool(TOOL, "Sends a command to an item", schema);

        model.send(new ModelRequest("", List.of(new ModelMessage.User("Hi")), List.of(tool), Locale.ENGLISH));

        JsonNode declarations = requestBody().get("tools").get(0).get("functionDeclarations");
        assertEquals(1, declarations.size());
        JsonNode declaration = declarations.get(0);
        assertEquals(TOOL, declaration.get("name").asString());
        assertEquals("Sends a command to an item", declaration.get("description").asString());
        assertEquals(objectMapper.valueToTree(schema), declaration.get("parametersJsonSchema"));
        assertTrue(declaration.get("parametersJsonSchema").get("properties").get("options").get("additionalProperties")
                .asBoolean());
        assertFalse(declaration.has("parameters"));
    }

    @Test
    public void textAndCallsShareOneModelContentAndResultsOneUserContent() throws Exception {
        model.send(request("", List.of(new ModelMessage.User("Turn on the lamps"),
                new ModelMessage.Assistant("Turning them on."),
                new ModelMessage.ToolCalls(List.of(call("fc-1", "Lamp1", "{\"id\":\"fc-1\",\"signature\":\"sig-1\"}"),
                        call("fc-2", "Lamp2", "{\"id\":\"fc-2\"}"))),
                new ModelMessage.ToolResult("fc-1", TOOL, "Lamp1 is ON"),
                new ModelMessage.ToolResult("fc-2", TOOL, "Lamp2 is ON"))));

        JsonNode contents = requestBody().get("contents");
        assertEquals(3, contents.size());
        JsonNode modelParts = contents.get(1).get("parts");
        assertEquals("model", contents.get(1).get("role").asString());
        assertEquals(3, modelParts.size());
        assertEquals("Turning them on.", modelParts.get(0).get("text").asString());
        assertCall(modelParts.get(1), "Lamp1", "fc-1", "sig-1");
        assertCall(modelParts.get(2), "Lamp2", "fc-2", null);

        JsonNode resultParts = contents.get(2).get("parts");
        assertEquals("user", contents.get(2).get("role").asString());
        assertEquals(2, resultParts.size());
        assertResult(resultParts.get(0), "Lamp1 is ON", "fc-1");
        assertResult(resultParts.get(1), "Lamp2 is ON", "fc-2");
    }

    @Test
    public void callNotMadeByGeminiInCurrentTurnGetsPlaceholderSignatureAndNoId() throws Exception {
        // core makes the confirmed call after the user's "yes", with an id of its own
        model.send(request("",
                List.of(new ModelMessage.User("Unlock the door"),
                        new ModelMessage.ToolCalls(
                                List.of(call("fc-9", "Door", "{\"id\":\"fc-9\",\"signature\":\"sig-9\"}"))),
                        new ModelMessage.ToolResult("fc-9", TOOL, "The call was not made."),
                        new ModelMessage.Assistant("Should I unlock the door?"), new ModelMessage.User("yes"),
                        new ModelMessage.ToolCalls(List.of(call("h0000000c", "Door", null))),
                        new ModelMessage.ToolResult("h0000000c", TOOL, "Door is unlocked"))));

        JsonNode contents = requestBody().get("contents");
        assertEquals(7, contents.size());
        assertCall(contents.get(1).get("parts").get(0), "Door", "fc-9", "sig-9");
        assertResult(contents.get(2).get("parts").get(0), "The call was not made.", "fc-9");
        assertCall(contents.get(5).get("parts").get(0), "Door", null, GeminiChatModel.SKIP_SIGNATURE);
        assertResult(contents.get(6).get("parts").get(0), "Door is unlocked", null);
    }

    @Test
    public void callNotMadeByGeminiInEarlierTurnHasNoSignature() throws Exception {
        model.send(request("",
                List.of(new ModelMessage.User("Unlock the door"), new ModelMessage.Assistant("Should I?"),
                        new ModelMessage.User("yes"),
                        new ModelMessage.ToolCalls(List.of(call("h0000000c", "Door", null))),
                        new ModelMessage.ToolResult("h0000000c", TOOL, "Door is unlocked"),
                        new ModelMessage.Assistant("The door is unlocked."), new ModelMessage.User("Thanks"))));

        JsonNode contents = requestBody().get("contents");
        assertCall(contents.get(3).get("parts").get(0), "Door", null, null);
        assertResult(contents.get(4).get("parts").get(0), "Door is unlocked", null);
    }

    @Test
    public void invalidProviderDataCountsAsCallNotMadeByGemini() throws Exception {
        model.send(request("",
                List.of(new ModelMessage.User("Lamp on"),
                        new ModelMessage.ToolCalls(List.of(call("x", "Lamp1", "not json"))),
                        new ModelMessage.ToolResult("x", TOOL, "Lamp1 is ON"))));

        assertCall(requestBody().get("contents").get(1).get("parts").get(0), "Lamp1", null,
                GeminiChatModel.SKIP_SIGNATURE);
    }

    @Test
    public void providerDataOfOtherAddOnCountsAsCallNotMadeByGemini() throws Exception {
        model.send(request("",
                List.of(new ModelMessage.User("Lamp on"),
                        new ModelMessage.ToolCalls(List.of(call("x", "Lamp1", "{\"reasoning_content\":\"Lamp1\"}"))),
                        new ModelMessage.ToolResult("x", TOOL, "Lamp1 is ON"))));

        assertCall(requestBody().get("contents").get(1).get("parts").get(0), "Lamp1", null,
                GeminiChatModel.SKIP_SIGNATURE);
    }

    @Test
    public void callsOfOneEarlierReplyStayInOneTurn() throws Exception {
        // core replays the calls of one reply as one message, followed by their results
        model.send(request("", List.of(new ModelMessage.User("Which lamps are on?"),
                new ModelMessage.ToolCalls(List.of(call("a", "Lamp1", "{\"id\":\"a\",\"signature\":\"sig\"}"),
                        call("b", "Lamp2", "{\"id\":\"b\"}")), "thinking is not sent"),
                new ModelMessage.ToolResult("a", TOOL, "Lamp1 is ON"),
                new ModelMessage.ToolResult("b", TOOL, "Lamp2 is OFF"),
                new ModelMessage.Assistant("Only Lamp1.", "thinking is not sent"), new ModelMessage.User("Thanks"))));

        JsonNode contents = requestBody().get("contents");
        assertEquals(5, contents.size());
        JsonNode calls = contents.get(1).get("parts");
        assertEquals(2, calls.size());
        assertCall(calls.get(0), "Lamp1", "a", "sig");
        assertCall(calls.get(1), "Lamp2", "b", null);
        JsonNode results = contents.get(2).get("parts");
        assertEquals(2, results.size());
        assertResult(results.get(0), "Lamp1 is ON", "a");
        assertResult(results.get(1), "Lamp2 is OFF", "b");
        assertText(contents.get(3), "model", "Only Lamp1.");
        assertFalse(contents.toString().contains("thinking is not sent"));
    }

    @Test
    public void sequentialCallsStaySeparate() throws Exception {
        model.send(request("", List.of(new ModelMessage.User("Which lamps are on?"),
                new ModelMessage.ToolCalls(List.of(call("a", "Lamp1", "{\"id\":\"a\",\"signature\":\"sig-a\"}"))),
                new ModelMessage.ToolResult("a", TOOL, "Lamp1 is ON"),
                new ModelMessage.ToolCalls(List.of(call("b", "Lamp2", "{\"id\":\"b\",\"signature\":\"sig-b\"}"))),
                new ModelMessage.ToolResult("b", TOOL, "Lamp2 is OFF"))));

        JsonNode contents = requestBody().get("contents");
        assertEquals(5, contents.size());
        assertCall(contents.get(1).get("parts").get(0), "Lamp1", "a", "sig-a");
        assertCall(contents.get(3).get("parts").get(0), "Lamp2", "b", "sig-b");
    }

    @Test
    public void replyIsParsedAndItsCallsAreSentBackAsGeminiMadeThem() throws Exception {
        respond(HttpStatus.OK_200,
                """
                        {"candidates":[{"content":{"role":"model","parts":[
                        {"text":"Planning","thought":true},
                        {"text":"Turning on both lamps."},
                        {"functionCall":{"name":"item-command","args":{"item":"Lamp1","on":true},"id":"fc-1"},"thoughtSignature":"sig-1"},
                        {"functionCall":{"name":"item-command","args":{"item":"Lamp2"}}}
                        ]},"finishReason":"STOP"}]}""");

        ModelReply reply = model.send(request("", List.of(new ModelMessage.User("Turn on the lamps"))));

        assertEquals("Turning on both lamps.", reply.text());
        assertEquals("Planning", reply.thinking());
        assertEquals(2, reply.toolCalls().size());
        ModelToolCall first = reply.toolCalls().get(0);
        ModelToolCall second = reply.toolCalls().get(1);
        assertEquals("fc-1", first.id());
        assertEquals(TOOL, first.name());
        assertEquals(Map.of("item", "Lamp1", "on", true), first.arguments());
        assertFalse(second.id().isBlank());
        assertNotEquals(first.id(), second.id());
        assertEquals(Map.of("item", "Lamp2"), second.arguments());

        respond(HttpStatus.OK_200, TEXT_RESPONSE);
        model.send(request("", List.of(new ModelMessage.User("Turn on the lamps"),
                new ModelMessage.Assistant("Turning on both lamps."), new ModelMessage.ToolCalls(reply.toolCalls()),
                new ModelMessage.ToolResult(first.id(), TOOL, "Lamp1 is ON"),
                new ModelMessage.ToolResult(second.id(), TOOL, "Lamp2 is ON"))));

        JsonNode contents = requestBodies(2).get(1).get("contents");
        JsonNode modelParts = contents.get(1).get("parts");
        assertCall(modelParts.get(1), "Lamp1", "fc-1", "sig-1");
        // the id generated for the call without one is not sent to Gemini
        assertCall(modelParts.get(2), "Lamp2", null, null);
        assertResult(contents.get(2).get("parts").get(0), "Lamp1 is ON", "fc-1");
        assertResult(contents.get(2).get("parts").get(1), "Lamp2 is ON", null);
    }

    @Test
    public void repliesWithoutUsableContentFailWithLocalizedMessage() throws Exception {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}", "hli.error.blocked");
        cases.put("{\"candidates\":[{\"finishReason\":\"SAFETY\"}]}", "hli.error.blocked");
        cases.put(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"partial\"}]},\"finishReason\":\"RECITATION\"}]}",
                "hli.error.blocked");
        cases.put("{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}", "hli.error.truncated");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"args\":{}}}]},"
                + "\"finishReason\":\"MAX_TOKENS\"}]}", "hli.error.truncated");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"The lamps are\"}]},"
                + "\"finishReason\":\"MAX_TOKENS\"}]}", "hli.error.truncated");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Turning on the lamp.\"},"
                + "{\"functionCall\":{\"name\":\"item-command\",\"args\":{\"item\":\"Lamp1\"}}}]},"
                + "\"finishReason\":\"MAX_TOKENS\"}]}", "hli.error.truncated");
        cases.put("{\"candidates\":[{\"finishReason\":\"CONTINUATION\"}]}", "hli.error.truncated");
        cases.put(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"item-command\","
                        + "\"args\":{\"item\":\"Lamp1\"}}}]},\"finishReason\":\"CONTINUATION\"}]}",
                "hli.error.truncated");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"item-command\","
                + "\"args\":{\"item\":\"Lamp1\"}}}]},\"finishReason\":\"SAFETY\"}]}", "hli.error.blocked");
        cases.put("{\"candidates\":[{\"finishReason\":\"ESCALATION\"}]}", "hli.error.blocked");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"partial\"}]},\"finishReason\":\"LANGUAGE\"}]}",
                "hli.error.language");
        cases.put("{\"candidates\":[{\"finishReason\":\"PUP_LIMITED_DISABLED\"}]}", "hli.error.account-limited");
        cases.put("{\"candidates\":[{\"finishReason\":\"MALFORMED_RESPONSE\"}]}", "hli.error.request-failed");
        cases.put("{\"candidates\":[{\"finishReason\":\"MISSING_THOUGHT_SIGNATURE\"}]}", "hli.error.request-failed");
        cases.put("{\"candidates\":[{\"finishReason\":\"OTHER\"}]}", "hli.error.no-answer");
        cases.put("{\"candidates\":[{\"finishReason\":\"MALFORMED_FUNCTION_CALL\"}]}", "hli.error.invalid-tool-call");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"args\":{}}}]},"
                + "\"finishReason\":\"STOP\"}]}", "hli.error.invalid-tool-call");
        cases.put("{\"candidates\":[]}", "hli.error.no-answer");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"  \"}]},\"finishReason\":\"STOP\"}]}",
                "hli.error.no-answer");
        cases.put("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hidden\",\"thought\":true}]},"
                + "\"finishReason\":\"STOP\"}]}", "hli.error.no-answer");

        for (Map.Entry<String, String> entry : cases.entrySet()) {
            respond(HttpStatus.OK_200, entry.getKey());
            ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(germanRequest()),
                    entry.getKey());
            assertEquals("de:" + entry.getValue(), e.getMessage(), entry.getKey());
        }
    }

    @Test
    public void apiFailuresFailWithLocalizedMessage() throws Exception {
        assertApiFailure(HttpStatus.TOO_MANY_REQUESTS_429,
                "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}", "hli.error.rate-limited");
        assertApiFailure(HttpStatus.PAYMENT_REQUIRED_402, "{\"error\":{\"code\":402}}", "hli.error.rate-limited");
        assertApiFailure(HttpStatus.BAD_REQUEST_400, """
                {"error":{"code":400,"status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}""",
                "hli.error.authentication");
        assertApiFailure(HttpStatus.NOT_FOUND_404, "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\"}}",
                "hli.error.model-not-found");
        assertApiFailure(HttpStatus.BAD_REQUEST_400, """
                {"error":{"code":400,"message":"Thinking level MINIMAL is not supported for this model. \
                Please retry with other thinking level.","status":"INVALID_ARGUMENT"}}""", "hli.error.thinking-level");
        assertApiFailure(HttpStatus.BAD_REQUEST_400, "{\"error\":{\"code\":400,\"status\":\"INVALID_ARGUMENT\"}}",
                "hli.error.request-failed");

        when(request.send()).thenThrow(new TimeoutException("timed out"));
        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(germanRequest()));
        assertEquals("de:hli.error.unavailable", e.getMessage());
    }

    @Test
    public void defaultTextIsUsedWithoutTranslation() throws Exception {
        respond(HttpStatus.OK_200, "{\"candidates\":[]}");

        ChatModelException e = assertThrows(ChatModelException.class,
                () -> model.send(request("", List.of(new ModelMessage.User("Hi")))));

        assertEquals("Gemini did not answer.", e.getMessage());
    }

    private void assertApiFailure(int status, String body, String key) throws Exception {
        respond(status, body);
        ChatModelException e = assertThrows(ChatModelException.class, () -> model.send(germanRequest()), body);
        assertEquals("de:" + key, e.getMessage(), body);
        assertInstanceOf(GeminiApiException.class, e.getCause());
    }

    private static ModelRequest request(String systemPrompt, List<ModelMessage> messages) {
        return new ModelRequest(systemPrompt, messages, List.of(), Locale.ENGLISH);
    }

    private static ModelRequest germanRequest() {
        return new ModelRequest("", List.of(new ModelMessage.User("Hallo")), List.of(), Locale.GERMAN);
    }

    private static ModelToolCall call(String id, String item, @Nullable String providerData) {
        return new ModelToolCall(id, TOOL, Map.of("item", item), providerData);
    }

    private static void assertText(JsonNode content, String role, String text) {
        assertEquals(role, content.get("role").asString());
        assertEquals(1, content.get("parts").size());
        assertEquals(text, content.get("parts").get(0).get("text").asString());
    }

    private static void assertCall(JsonNode part, String item, @Nullable String id, @Nullable String signature) {
        JsonNode functionCall = part.get("functionCall");
        assertEquals(TOOL, functionCall.get("name").asString());
        assertEquals(item, functionCall.get("args").get("item").asString());
        assertOptional(id, functionCall, "id");
        assertOptional(signature, part, "thoughtSignature");
    }

    private static void assertResult(JsonNode part, String result, @Nullable String id) {
        JsonNode functionResponse = part.get("functionResponse");
        assertEquals(TOOL, functionResponse.get("name").asString());
        assertEquals(result, functionResponse.get("response").get("result").asString());
        assertOptional(id, functionResponse, "id");
    }

    private static void assertOptional(@Nullable String expected, JsonNode node, String field) {
        if (expected == null) {
            assertNull(node.get(field), field);
        } else {
            assertEquals(expected, node.get(field).asString(), field);
        }
    }

    private void respond(int status, String body) throws Exception {
        ContentResponse response = typedMock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        when(request.send()).thenReturn(response);
    }

    private JsonNode requestBody() throws IOException {
        return requestBodies(1).getFirst();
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
