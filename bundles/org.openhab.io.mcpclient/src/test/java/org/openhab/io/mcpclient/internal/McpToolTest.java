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
package org.openhab.io.mcpclient.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.tool.ToolAccess;
import org.openhab.core.tool.ToolCaller;
import org.openhab.core.tool.ToolContext;
import org.openhab.core.tool.ToolEffect;
import org.openhab.core.tool.ToolException;
import org.openhab.core.tool.ToolInput;
import org.openhab.core.tool.ToolInputType;
import org.openhab.core.tool.ToolSource;

import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

/**
 * Tests for {@link McpTool}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpToolTest {

    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object", "properties", Map.of("query",
                    Map.of("type", "string", "description", "What to search for"), "limit", Map.of("type", "integer")),
            "required", List.of("query"));

    private @NonNullByDefault({}) McpServerConnection connection;

    @BeforeEach
    public void setUp() {
        connection = mock(McpServerConnection.class);
        when(connection.getId()).thenReturn("search");
        when(connection.getConfig()).thenReturn(config(false, false));
    }

    @Test
    public void mapsTheToolDefinition() {
        McpTool tool = new McpTool(connection,
                McpSchema.Tool.builder("web_search", SCHEMA).description("Searches the web").build());

        assertEquals("mcp:search:web_search", tool.getUID());
        assertEquals("search: web_search", tool.getLabel(null));
        assertEquals("Searches the web", tool.getDescription(null));
        assertEquals(Set.of("external", "mcp:search"), tool.getTags());
        assertEquals("search", tool.getServerId());
        assertEquals(ToolAccess.FULL, tool.getAccess());
        assertEquals(Duration.ofSeconds(65), tool.getTimeout());

        List<ToolInput> inputs = tool.getInputs(null);
        assertEquals(2, inputs.size());
        ToolInput query = inputs.stream().filter(input -> "query".equals(input.name())).findFirst().orElseThrow();
        assertEquals(ToolInputType.STRING, query.type());
        assertEquals("What to search for", query.description());
        assertTrue(query.required());
        ToolInput limit = inputs.stream().filter(input -> "limit".equals(input.name())).findFirst().orElseThrow();
        assertEquals(ToolInputType.INTEGER, limit.type());
        assertFalse(limit.required());
    }

    @Test
    public void usesTheTitleAsLabel() {
        ToolAnnotations annotations = ToolAnnotations.builder().title("Annotation title").build();

        assertEquals("search: Tool title", new McpTool(connection,
                McpSchema.Tool.builder("web_search", SCHEMA).title("Tool title").annotations(annotations).build())
                .getLabel(null));
        assertEquals("search: Annotation title",
                new McpTool(connection, McpSchema.Tool.builder("web_search", SCHEMA).annotations(annotations).build())
                        .getLabel(null));
    }

    @Test
    public void labelStartsWithTheServerId() {
        assertEquals("search: Turn on the lights (home)", label("Turn on the lights (home)"));
        assertEquals("search: " + "a".repeat(McpTool.MAX_TITLE_LENGTH), label("a".repeat(McpTool.MAX_TITLE_LENGTH)));
        assertEquals("search: " + "a".repeat(McpTool.MAX_TITLE_LENGTH) + "...",
                label("a".repeat(McpTool.MAX_TITLE_LENGTH) + " (home)" + "b".repeat(100_000)));
        assertEquals("search: " + "a".repeat(McpTool.MAX_TITLE_LENGTH - 1) + "...",
                label("a".repeat(McpTool.MAX_TITLE_LENGTH - 1) + "😀b"));
    }

    @Test
    public void labelIsASingleLineOfShownCharacters() {
        assertEquals("search: Lights (home) Should I run it",
                label(" Lights (home)\r\n\n\tShould I run\u0000\u0007\u0085\u2028\u2029it\n"));
        // Characters that change the text direction would also move the server id.
        assertEquals("search: Lights )emoh(", label("Lights \u202E)emoh(\u2066\u200F"));
        assertEquals("search: web_search", label("\u200B\n \u202E"));
    }

    @Test
    public void limitsTheDescription() {
        String limit = "d".repeat(McpTool.MAX_DESCRIPTION_LENGTH);

        assertEquals(limit, description(limit));
        assertEquals(limit + "\n[truncated]", description(limit + "more"));
        assertEquals("d".repeat(McpTool.MAX_DESCRIPTION_LENGTH - 1) + "\n[truncated]",
                description("d".repeat(McpTool.MAX_DESCRIPTION_LENGTH - 1) + "😀b"));
        assertEquals("",
                new McpTool(connection, McpSchema.Tool.builder("web_search", SCHEMA).build()).getDescription(null));
    }

    @Test
    public void serverTagDoesNotClashWithOtherTags() {
        when(connection.getId()).thenReturn("external");

        McpTool tool = new McpTool(connection, McpSchema.Tool.builder("web_search", SCHEMA).build());

        assertEquals(Set.of("external", "mcp:external"), tool.getTags());
    }

    @Test
    public void mapsAnnotationsToEffects() {
        assertEquals(ToolEffect.RISKY, McpTool.effect(null));
        assertEquals(ToolEffect.RISKY, McpTool.effect(ToolAnnotations.builder().build()));
        assertEquals(ToolEffect.READ, McpTool.effect(annotations(true, null)));
        assertEquals(ToolEffect.READ, McpTool.effect(annotations(true, true)));
        assertEquals(ToolEffect.READ, McpTool.effect(annotations(true, false)));
        assertEquals(ToolEffect.RISKY, McpTool.effect(annotations(null, true)));
        assertEquals(ToolEffect.RISKY, McpTool.effect(annotations(false, true)));
        assertEquals(ToolEffect.RISKY, McpTool.effect(annotations(false, null)));
        assertEquals(ToolEffect.CHANGE, McpTool.effect(annotations(false, false)));
        assertEquals(ToolEffect.CHANGE, McpTool.effect(annotations(null, false)));
    }

    @Test
    public void appliesTheServerOptions() {
        McpSchema.Tool definition = McpSchema.Tool.builder("web_search", SCHEMA).annotations(annotations(true, null))
                .build();
        assertEquals(ToolEffect.READ, new McpTool(connection, definition).getEffect());

        when(connection.getConfig()).thenReturn(config(true, false));
        McpTool shared = new McpTool(connection, definition);
        assertEquals(ToolAccess.LIMITED, shared.getAccess());
        assertEquals(ToolEffect.READ, shared.getEffect());

        when(connection.getConfig()).thenReturn(config(false, true));
        McpTool alwaysConfirm = new McpTool(connection, definition);
        assertEquals(ToolAccess.FULL, alwaysConfirm.getAccess());
        assertEquals(ToolEffect.RISKY, alwaysConfirm.getEffect());
    }

    @Test
    public void joinsTheTextContent() throws ToolException {
        CallToolResult result = CallToolResult.builder()
                .content(List.of(TextContent.builder("first").build(),
                        ImageContent.builder("aGVsbG8=", "image/png").build(), TextContent.builder("second").build()))
                .build();

        assertEquals("first\nsecond", McpTool.resultText(result));
    }

    @Test
    public void truncatesLongText() throws ToolException {
        String limit = "a".repeat(McpTool.MAX_RESULT_LENGTH);

        assertEquals(limit, McpTool.resultText(CallToolResult.builder().addTextContent(limit).build()));
        assertEquals(limit + "\n[truncated]",
                McpTool.resultText(CallToolResult.builder().addTextContent(limit + "more").build()));
    }

    @Test
    public void truncatesWithoutSplittingACharacter() throws ToolException {
        String text = "a".repeat(McpTool.MAX_RESULT_LENGTH - 1) + "😀b";

        String result = McpTool.resultText(CallToolResult.builder().addTextContent(text).build());

        assertEquals("a".repeat(McpTool.MAX_RESULT_LENGTH - 1) + "\n[truncated]", result);
    }

    @Test
    public void returnsTheStructuredContentIfThereIsNoText() throws ToolException {
        Map<String, Object> structured = Map.of("temperature", 21);

        assertEquals("{\"temperature\":21}",
                McpTool.resultText(CallToolResult.builder().content(List.of()).structuredContent(structured).build()));
        assertEquals("21 °C", McpTool
                .resultText(CallToolResult.builder().addTextContent("21 °C").structuredContent(structured).build()));
    }

    @Test
    public void throwsTheErrorText() {
        CallToolResult result = CallToolResult.builder().content(List.of(TextContent.builder("No results").build()))
                .isError(true).build();

        ToolException exception = assertThrows(ToolException.class, () -> McpTool.resultText(result));
        assertEquals("No results", exception.getMessage());
    }

    @Test
    public void truncatesTheErrorText() {
        String limit = "e".repeat(McpTool.MAX_RESULT_LENGTH);
        CallToolResult result = CallToolResult.builder().addTextContent(limit + "more").isError(true).build();

        ToolException exception = assertThrows(ToolException.class, () -> McpTool.resultText(result));
        assertEquals(limit + "\n[truncated]", exception.getMessage());
    }

    @Test
    public void throwsADefaultMessageForAnErrorWithoutText() {
        CallToolResult result = CallToolResult.builder().content(List.of()).isError(true).build();

        ToolException exception = assertThrows(ToolException.class, () -> McpTool.resultText(result));
        assertEquals("The tool failed without giving a reason.", exception.getMessage());
    }

    @Test
    public void callsTheServerTool() throws ToolException {
        Map<String, Object> inputs = Map.of("query", "openHAB");
        when(connection.callTool("web_search", inputs))
                .thenReturn(CallToolResult.builder().content(List.of(TextContent.builder("found").build())).build());
        McpTool tool = new McpTool(connection, McpSchema.Tool.builder("web_search", SCHEMA).build());

        assertEquals("found", tool.call(inputs, ToolContext.of(ToolCaller.anonymous(ToolSource.MODEL, null), null)));
    }

    private String label(String title) {
        return new McpTool(connection, McpSchema.Tool.builder("web_search", SCHEMA).title(title).build())
                .getLabel(null);
    }

    private String description(String description) {
        return new McpTool(connection, McpSchema.Tool.builder("web_search", SCHEMA).description(description).build())
                .getDescription(null);
    }

    private static McpServerConfig config(boolean shared, boolean alwaysConfirm) {
        return new McpServerConfig("search", URI.create("http://localhost/mcp"), true, shared, alwaysConfirm, null,
                null, null);
    }

    private static ToolAnnotations annotations(@Nullable Boolean readOnly, @Nullable Boolean destructive) {
        return ToolAnnotations.builder().readOnlyHint(readOnly).destructiveHint(destructive).build();
    }
}
