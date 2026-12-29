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

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;

import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import reactor.core.publisher.Mono;

/**
 * The {@link ToolsChangedTransport} passes everything on to another transport, except for the notification that the
 * tools of the server have changed. The client of the SDK would answer it by listing all tools without any limit.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class ToolsChangedTransport implements McpClientTransport {

    private final McpClientTransport transport;
    private final Runnable toolsChanged;

    /**
     * Creates the transport.
     *
     * @param transport the transport to pass everything on to
     * @param toolsChanged called when the tools of the server have changed; must not block
     */
    ToolsChangedTransport(McpClientTransport transport, Runnable toolsChanged) {
        this.transport = transport;
        this.toolsChanged = toolsChanged;
    }

    @Override
    @NonNullByDefault({})
    public Mono<Void> connect(Function<Mono<JSONRPCMessage>, Mono<JSONRPCMessage>> handler) {
        return transport.connect(messages -> messages.flatMap(message -> {
            if (message instanceof JSONRPCNotification notification
                    && McpSchema.METHOD_NOTIFICATION_TOOLS_LIST_CHANGED.equals(notification.method())) {
                toolsChanged.run();
                return Mono.empty();
            }
            return handler.apply(Mono.just(message));
        }));
    }

    @Override
    @NonNullByDefault({})
    public void setExceptionHandler(Consumer<Throwable> handler) {
        transport.setExceptionHandler(handler);
    }

    @Override
    @NonNullByDefault({})
    public Mono<Void> closeGracefully() {
        return transport.closeGracefully();
    }

    @Override
    @NonNullByDefault({})
    public Mono<Void> sendMessage(JSONRPCMessage message) {
        return transport.sendMessage(message);
    }

    @Override
    @NonNullByDefault({})
    public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
        return transport.unmarshalFrom(data, typeRef);
    }

    @Override
    @NonNullByDefault({})
    public List<String> protocolVersions() {
        return transport.protocolVersions();
    }
}
