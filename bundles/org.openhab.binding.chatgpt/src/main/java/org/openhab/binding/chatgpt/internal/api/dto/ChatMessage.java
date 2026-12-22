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
package org.openhab.binding.chatgpt.internal.api.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * @author Artur Fedjukevits - Initial contribution
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ChatMessage {

    public enum Role {
        USER("user"),
        ASSISTANT("assistant"),
        SYSTEM("system"),
        TOOL("tool");

        private final String value;

        Role(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }
    }

    private String role;
    private String content;

    @JsonProperty("tool_call_id")
    private String toolCallId;

    private String name;

    @JsonProperty("tool_calls")
    List<ChatToolCalls> toolCalls;

    // sent by some compatible servers, e.g. DeepSeek
    @JsonProperty("reasoning_content")
    private String reasoningContent;

    // sent by e.g. OpenRouter, Groq and vLLM; not typed, so a server sending another form doesn't fail the reply
    @JsonProperty("reasoning")
    private Object reasoning;

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public List<ChatToolCalls> getToolCalls() {
        return toolCalls;
    }

    public String getToolCallId() {
        return toolCallId;
    }

    public String getName() {
        return name;
    }

    public String getReasoningContent() {
        return reasoningContent;
    }

    public String getReasoning() {
        return reasoning instanceof String text ? text : null;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public void setToolCalls(List<ChatToolCalls> toolCalls) {
        this.toolCalls = toolCalls;
    }

    public void setToolCallId(String toolCallId) {
        this.toolCallId = toolCallId;
    }

    public void setName(String name) {
        this.name = name;
    }

    public void setReasoningContent(String reasoningContent) {
        this.reasoningContent = reasoningContent;
    }
}
