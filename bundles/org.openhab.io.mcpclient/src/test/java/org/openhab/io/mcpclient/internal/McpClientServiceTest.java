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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.auth.Role;
import org.openhab.core.auth.client.oauth2.OAuthFactory;
import org.openhab.core.auth.oauth2client.internal.InMemoryOAuthFactory;
import org.openhab.core.common.registry.ProviderChangeListener;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.StorageService;
import org.openhab.core.test.java.JavaTest;
import org.openhab.core.test.storage.VolatileStorageService;
import org.openhab.core.tool.Tool;
import org.openhab.core.tool.ToolAccess;
import org.openhab.core.tool.ToolCaller;
import org.openhab.core.tool.ToolContext;
import org.openhab.core.tool.ToolEffect;
import org.openhab.core.tool.ToolException;
import org.openhab.core.tool.ToolGroup;
import org.openhab.core.tool.ToolPermissions;
import org.openhab.core.tool.ToolPermissions.Decision;
import org.openhab.core.tool.ToolSource;
import org.openhab.core.tool.internal.AnonymousAccess;
import org.openhab.core.tool.internal.ToolPermissionsImpl;
import org.openhab.io.mcpclient.internal.McpClientService.ServerInfo;
import org.openhab.io.mcpclient.internal.McpClientService.ServerUpdate;

import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests for {@link McpClientService} against an MCP server and an authorization server that run in the test.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpClientServiceTest extends JavaTest {

    private static final Map<String, Object> SCHEMA = Map.of("type", "object", "properties",
            Map.of("text", Map.of("type", "string")), "required", List.of("text"));
    private static final ToolContext CONTEXT = ToolContext.of(ToolCaller.anonymous(ToolSource.MODEL, null), null);
    private static final String CALLBACK_URL = "http://openhab.local:8080/mcp/oauth/callback";
    private static final String CLOUD_URL = "https://cloud.example.com";
    private static final String HTTPS_AUTHORIZE_URL = "https://login.example.com/authorize";

    private record Request(String path, String authorization) {
    }

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final AtomicInteger getRequests = new AtomicInteger();
    private final StorageService storageService = new VolatileStorageService();
    private final McpToolGroupProvider groupProvider = new McpToolGroupProvider(mock(TranslationProvider.class));
    private final TestToolGroupRegistry groupRegistry = new TestToolGroupRegistry(groupProvider);
    private final FakeAuthorizationServer authorizationServer = new FakeAuthorizationServer(this::baseUrl);

    private @NonNullByDefault({}) Server jetty;
    private @NonNullByDefault({}) HttpClient httpClient;
    private @NonNullByDefault({}) OAuthFactory oauthFactory;
    private @NonNullByDefault({}) McpClientService service;
    private @Nullable McpSyncServer mcpServer;
    private volatile @Nullable HttpServlet mcpServlet;
    // While down, the server answers all requests with 503 but keeps its port.
    private volatile boolean down;
    // When set, the MCP server answers other Authorization headers with 401.
    private volatile @Nullable Predicate<String> acceptedAuthorization;
    // When set, the MCP server answers with 403 because the token lacks this scope.
    private volatile @Nullable String missingScope;
    private int port;

    @BeforeEach
    public void setUp() throws Exception {
        startMcpServer();
        jetty = new Server();
        ServerConnector connector = new ServerConnector(jetty);
        connector.setHost("127.0.0.1");
        jetty.addConnector(connector);
        ServletContextHandler context = new ServletContextHandler();
        context.addFilter((request, response, chain) -> {
            HttpServletRequest httpRequest = (HttpServletRequest) request;
            HttpServletResponse httpResponse = (HttpServletResponse) response;
            String path = httpRequest.getRequestURI();
            if (path.startsWith("/auth/") || path.startsWith("/.well-known/")) {
                chain.doFilter(request, response);
                return;
            }
            String authorization = Objects.requireNonNullElse(httpRequest.getHeader("Authorization"), "");
            requests.add(new Request(path, authorization));
            if (down) {
                httpResponse.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                return;
            }
            Predicate<String> accepts = acceptedAuthorization;
            if (accepts != null && !accepts.test(authorization)) {
                httpResponse.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                httpResponse.setHeader("WWW-Authenticate", "Bearer resource_metadata=\""
                        + authorizationServer.resourceMetadataUrl() + "\", scope=\"tools\"");
                return;
            }
            String missingScope = this.missingScope;
            if (missingScope != null) {
                httpResponse.setStatus(HttpServletResponse.SC_FORBIDDEN);
                httpResponse.setHeader("WWW-Authenticate", "Bearer error=\"insufficient_scope\", scope=\""
                        + missingScope + "\", resource_metadata=\"" + authorizationServer.resourceMetadataUrl() + "\"");
                return;
            }
            chain.doFilter(request, response);
            // The servlet has registered the stream of a GET request once it returns.
            if ("GET".equals(httpRequest.getMethod())) {
                getRequests.incrementAndGet();
            }
        }, "/*", EnumSet.of(DispatcherType.REQUEST));
        ServletHolder holder = new ServletHolder(new McpServlet());
        holder.setAsyncSupported(true);
        context.addServlet(holder, "/*");
        context.addServlet(new ServletHolder(authorizationServer), "/auth/*");
        context.addServlet(new ServletHolder(authorizationServer), "/.well-known/*");
        jetty.setHandler(context);
        jetty.start();
        port = connector.getLocalPort();

        httpClient = new HttpClient();
        httpClient.start();
        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.createHttpClient(anyString())).thenAnswer(invocation -> new HttpClient());
        oauthFactory = InMemoryOAuthFactory.create(httpClientFactory);
        service = createService();
    }

    @AfterEach
    public void tearDown() throws Exception {
        service.deactivate();
        stopMcpServer();
        jetty.stop();
        httpClient.stop();
    }

    @Test
    public void providesTheToolsOfEnabledServers() throws ToolException {
        put("search", update(url(), true));
        put("other", update(url(), false));

        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids()));
        Tool echo = tool("mcp:search:echo");
        assertEquals(ToolEffect.READ, echo.getEffect());
        assertEquals(Set.of("external", "mcp:search"), echo.getTags());
        assertEquals("mcp.search", echo.getGroup());
        assertEquals("hello", echo.call(Map.of("text", "hello"), CONTEXT));
        Tool fail = tool("mcp:search:fail");
        assertEquals(ToolEffect.RISKY, fail.getEffect());
        ToolException exception = assertThrows(ToolException.class, () -> fail.call(Map.of("text", "x"), CONTEXT));
        assertEquals("bad input", exception.getMessage());

        waitForAssert(() -> assertEquals(McpServerStatus.CONNECTED, info("search").status()));
        assertEquals(2, info("search").toolCount());
        assertEquals(McpServerStatus.DISABLED, info("other").status());
        assertEquals(List.of("other", "search"),
                service.getServers().stream().map(server -> server.config().id()).toList());
    }

    @Test
    public void appliesTheServerOptions() {
        put("search", new ServerUpdate(url(), true, ToolAccess.EVERYONE, false, null, null, null));
        put("other", new ServerUpdate(url(), true, null, true, null, null, null));

        waitForAssert(() -> assertEquals(4, uids().size()));
        Tool search = tool("mcp:search:echo");
        assertEquals(ToolEffect.READ, search.getEffect());
        assertEquals(ToolAccess.EVERYONE, info("search").access());
        Tool other = tool("mcp:other:echo");
        assertEquals(ToolEffect.RISKY, other.getEffect());
        assertEquals(ToolAccess.ADMINISTRATORS, info("other").access());
    }

    @Test
    public void refusesInvalidServers() {
        assertThrows(IllegalArgumentException.class, () -> put("no spaces", update(url(), true)));
        assertThrows(IllegalArgumentException.class, () -> put("search", update("ftp://127.0.0.1/mcp", true)));
        assertThrows(IllegalArgumentException.class, () -> put("search", update("not a url", true)));
        assertEquals(List.of(), service.getServers());
        assertEquals(Set.of(), groups());
        assertEquals(Map.of(), groupRegistry.stored());
    }

    @Test
    public void refusesAnIdThatOnlyDiffersInCase() {
        put("Search", new ServerUpdate(url(), false, ToolAccess.OFF, false, null, null, null));

        assertThrows(IllegalArgumentException.class,
                () -> put("search", new ServerUpdate(url(), false, ToolAccess.EVERYONE, false, null, null, null)));

        assertEquals(ToolAccess.OFF, info("Search").access());
        assertEquals(Map.of("mcp.Search", "OFF"), groupRegistry.stored());
    }

    @Test
    public void providesAGroupForEachServer() {
        ProviderChangeListener<ToolGroup> listener = addGroupListener();
        put("disabled", update(url(), false));
        put("failing", update(url("missing") + "/missing", true));

        assertEquals(Set.of("mcp.disabled", "mcp.failing"), groups());
        verify(listener).added(eq(groupProvider), argThat(group -> "mcp.disabled".equals(group.getUID())));
        verify(listener).added(eq(groupProvider), argThat(group -> "mcp.failing".equals(group.getUID())));

        put("disabled", new ServerUpdate(url() + "?changed", false, ToolAccess.USERS, false, null, null, null));
        verifyNoMoreInteractions(listener);

        assertTrue(service.removeServer("disabled"));
        assertEquals(Set.of("mcp.failing"), groups());
        verify(listener).removed(eq(groupProvider), argThat(group -> "mcp.disabled".equals(group.getUID())));

        service.deactivate();
        assertEquals(Set.of(), groups());
        verify(listener).removed(eq(groupProvider), argThat(group -> "mcp.failing".equals(group.getUID())));

        service = createService();
        assertEquals(Set.of("mcp.failing"), groups());
    }

    @Test
    public void keepsTheAccessUnlessTheUpdateHasOne() {
        put("search", update(url(), true));
        assertEquals(ToolAccess.ADMINISTRATORS, info("search").access());
        waitForAssert(() -> assertEquals(2, uids().size()));
        ProviderChangeListener<Tool> listener = addListener();

        put("search", update(url(), true, ToolAccess.USERS));
        assertEquals(ToolAccess.USERS, info("search").access());
        // Only the access changed, so the server stays connected.
        verifyNoInteractions(listener);

        put("search", update(url() + "?changed", false));
        assertEquals(ToolAccess.USERS, info("search").access());

        service.deactivate();
        service = createService();
        assertEquals(ToolAccess.USERS, info("search").access());
    }

    @Test
    public void theAccessDecidesWhoCanUseTheTools() {
        ToolPermissions permissions = new ToolPermissionsImpl(new AnonymousAccess(Map.of()), groupRegistry);
        ToolCaller administrator = new ToolCaller(ToolSource.MODEL, "admin", Set.of(Role.ADMIN), null);
        ToolCaller user = new ToolCaller(ToolSource.MODEL, "user", Set.of(Role.USER), null);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(2, uids().size()));
        Tool echo = tool("mcp:search:echo");
        assertEquals(Decision.ALLOW, permissions.check(echo, administrator));
        assertEquals(Decision.CONFIRM, permissions.check(tool("mcp:search:fail"), administrator));
        assertEquals(Decision.DENY, permissions.check(echo, user));

        put("search", update(url(), true, ToolAccess.USERS));
        assertEquals(Decision.ALLOW, permissions.check(echo, user));

        service.removeServer("search");
        assertEquals(Decision.DENY, permissions.check(echo, administrator));
    }

    @Test
    public void usesTheAccessOfTheRegistry() {
        put("search", update(url(), false));

        groupRegistry.setAccess(groupProvider.createGroup("search"), ToolAccess.OFF);

        assertEquals(ToolAccess.OFF, info("search").access());
    }

    @Test
    public void removesTheAccessWithTheServer() {
        put("search", update(url(), true, ToolAccess.EVERYONE));
        waitForAssert(() -> assertEquals(2, uids().size()));
        groupRegistry.onSetAccess = access -> assertEquals(Set.of(), uids());

        service.removeServer("search");

        assertEquals(Map.of(), groupRegistry.stored());
        put("search", update(url(), false));
        assertEquals(ToolAccess.ADMINISTRATORS, info("search").access());
    }

    @Test
    public void aNewServerDoesNotGetALeftoverAccess() {
        groupRegistry.setAccess(groupProvider.createGroup("search"), ToolAccess.EVERYONE);
        List<ToolAccess> accessWhenAdded = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> accessWhenAdded.add(info("search").access())).when(addListener()).added(any(), any());
        ProviderChangeListener<ToolGroup> groupListener = addGroupListener();
        doAnswer(invocation -> accessWhenAdded.add(groupRegistry.getAccess(invocation.getArgument(1, ToolGroup.class))))
                .when(groupListener).added(any(), any());

        put("search", update(url(), true));

        waitForAssert(() -> assertEquals(3, accessWhenAdded.size()));
        assertEquals(Set.of(ToolAccess.ADMINISTRATORS), Set.copyOf(accessWhenAdded));
    }

    @Test
    public void anotherOriginGoesBackToTheDefaultAccess() {
        put("search", update("https://a.example.com/mcp", false, ToolAccess.EVERYONE));
        put("search", update("https://a.example.com/other", false));
        assertEquals(ToolAccess.EVERYONE, info("search").access());

        put("search", update("https://b.example.com/mcp", false));
        assertEquals(ToolAccess.ADMINISTRATORS, info("search").access());

        put("search", update("https://c.example.com/mcp", false, ToolAccess.USERS));
        assertEquals(ToolAccess.USERS, info("search").access());

        // The default would let administrators use the tools again.
        put("search", update("https://c.example.com/mcp", false, ToolAccess.OFF));
        put("search", update("https://d.example.com/mcp", false));
        assertEquals(ToolAccess.OFF, info("search").access());
    }

    @Test
    public void theOldToolsDoNotGetTheNewAccess() {
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(2, uids().size()));
        AtomicInteger calls = new AtomicInteger();
        groupRegistry.onSetAccess = access -> {
            calls.incrementAndGet();
            assertEquals(Set.of(), uids());
        };

        put("search", new ServerUpdate(url(), true, ToolAccess.EVERYONE, true, null, null, null));

        assertEquals(1, calls.get());
        waitForAssert(() -> assertEquals(2, uids().size()));
        assertEquals(ToolEffect.RISKY, tool("mcp:search:echo").getEffect());
    }

    @Test
    public void changesNothingIfTheAccessCannotBeStored() {
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(2, uids().size()));
        groupRegistry.onSetAccess = access -> {
            throw new IllegalStateException();
        };

        assertThrows(IllegalStateException.class,
                () -> put("search", update("https://b.example.com/mcp", true, ToolAccess.EVERYONE)));
        assertThrows(IllegalStateException.class, () -> put("other", update(url(), true)));

        assertEquals(URI.create(url()), info("search").config().url());
        assertEquals(ToolAccess.ADMINISTRATORS, info("search").access());
        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids()));
        assertNull(service.getServer("other"));
        assertEquals(Set.of("mcp.search"), groups());
    }

    @Test
    public void connectsToStoredServersWhenActivated() {
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(2, uids().size()));
        service.deactivate();

        service = createService();

        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids()));
    }

    @Test
    public void updatesTheToolsWhenTheServerChangesThem() {
        ProviderChangeListener<Tool> listener = addListener();
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids()));
        // The server sends tools/list_changed over the stream the client opens with a GET request.
        waitForAssert(() -> assertTrue(getRequests.get() > 0));

        server().addTool(echoTool("added"));
        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail", "mcp:search:added"), uids()));
        verify(listener).added(eq(service), argThat(tool -> "mcp:search:added".equals(tool.getUID())));

        server().addTool(failTool("Fails with a new description"));
        waitForAssert(() -> assertEquals("Fails with a new description", tool("mcp:search:fail").getDescription(null)));
        verify(listener).updated(eq(service), argThat(tool -> "mcp:search:fail".equals(tool.getUID())),
                argThat(tool -> "mcp:search:fail".equals(tool.getUID())));

        server().removeTool("fail");
        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:added"), uids()));
        verify(listener).removed(eq(service), argThat(tool -> "mcp:search:fail".equals(tool.getUID())));
    }

    @Test
    public void connectsOnceTheServerIsUp() {
        down = true;
        put("search", update(url(), true));
        waitForAssert(() -> assertFalse(requests.isEmpty()));
        assertEquals(Set.of(), uids());
        waitForAssert(() -> assertEquals(McpServerStatus.ERROR, info("search").status()));

        down = false;
        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids()));
        assertEquals(McpServerStatus.CONNECTED, info("search").status());
    }

    @Test
    public void connectsOnlyToEnabledServers() {
        put("search", update(url(), false));
        put("other", update(url(), true));
        waitForAssert(() -> assertEquals(Set.of("mcp:other:echo", "mcp:other:fail"), uids()));

        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(
                Set.of("mcp:other:echo", "mcp:other:fail", "mcp:search:echo", "mcp:search:fail"), uids()));

        put("other", update(url(), false));
        assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids());

        assertTrue(service.removeServer("search"));
        assertEquals(Set.of(), uids());
        assertFalse(service.removeServer("search"));
        assertEquals(List.of("other"), service.getServers().stream().map(server -> server.config().id()).toList());
    }

    @Test
    public void reconnectsWhenTheTokenChanges() {
        put("search", new ServerUpdate(url(), true, null, false, null, "first", null));
        waitForAssert(() -> assertEquals(2, uids().size()));
        assertTrue(authorizations().contains("Bearer first"));
        assertTrue(info("search").config().token() != null);

        ProviderChangeListener<Tool> listener = addListener();
        requests.clear();
        put("search", new ServerUpdate(url(), true, null, false, null, "second", null));

        verify(listener, times(2)).removed(eq(service), any());
        waitForAssert(() -> assertEquals(2, uids().size()));
        assertTrue(authorizations().contains("Bearer second"));
    }

    @Test
    public void keepsTheTokenUnlessItIsRemoved() throws ToolException {
        put("search", new ServerUpdate(url(), true, null, false, null, "first", null));
        waitForAssert(() -> assertEquals(2, uids().size()));

        put("search", new ServerUpdate(url(), true, null, false, null, null, null));
        assertEquals("first", info("search").config().token());

        put("search", new ServerUpdate(url(), true, null, false, null, "", null));
        assertNull(info("search").config().token());
        waitForAssert(() -> assertEquals(2, uids().size()));
        requests.clear();
        tool("mcp:search:echo").call(Map.of("text", "hello"), CONTEXT);
        assertEquals(Set.of(""), Set.copyOf(authorizations()));
    }

    @Test
    public void keepsTheSecretsOnlyForTheSameOriginAndClient() {
        put("search", new ServerUpdate("https://a.example.com/mcp", false, null, false, "id", "token", "secret"));

        put("search", update("HTTPS://A.example.com:443/other", "id", null, null));
        assertEquals("token", info("search").config().token());
        assertEquals("secret", info("search").config().clientSecret());

        put("search", update("https://a.example.com/other", "id2", null, null));
        assertEquals("token", info("search").config().token());
        assertNull(info("search").config().clientSecret());

        for (String url : List.of("https://b.example.com/mcp", "http://a.example.com/mcp",
                "https://a.example.com:8443/mcp")) {
            put("search", new ServerUpdate("https://a.example.com/mcp", false, null, false, "id", "token", "secret"));
            put("search", update(url, "id", null, null));
            assertNull(info("search").config().token());
            assertNull(info("search").config().clientSecret());
        }

        put("search", update("https://c.example.com/mcp", "id3", "token2", "secret2"));
        assertEquals("token2", info("search").config().token());
        assertEquals("secret2", info("search").config().clientSecret());
    }

    @Test
    public void sendsEachTokenOnlyToItsServer() {
        put("a", new ServerUpdate(url("a"), true, null, false, null, "first", null));
        put("b", new ServerUpdate(url("b"), true, null, false, null, "second", null));
        put("c", new ServerUpdate(url("c"), true, null, false, null, null, null));

        waitForAssert(() -> assertEquals(6, uids().size()));
        Map<String, Set<String>> authorizationsByPath = requests.stream().collect(
                Collectors.groupingBy(Request::path, Collectors.mapping(Request::authorization, Collectors.toSet())));
        assertEquals(Map.of("/a/mcp", Set.of("Bearer first"), "/b/mcp", Set.of("Bearer second"), "/c/mcp", Set.of("")),
                authorizationsByPath);
    }

    @Test
    public void reportsARefusedToken() {
        acceptedAuthorization = "Bearer good"::equals;
        put("search", new ServerUpdate(url(), true, null, false, null, "bad", null));

        waitForAssert(() -> assertEquals(McpServerStatus.ERROR, info("search").status()));
        assertTrue(Objects.requireNonNull(info("search").statusMessage()).contains("refused the access token"));
        assertThrows(McpLoginException.class, () -> service.startLogin("search", CALLBACK_URL));
    }

    @Test
    public void reconnectsAfterTheServerRestarts() throws Exception {
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(2, uids().size()));
        Tool echo = tool("mcp:search:echo");

        down = true;
        waitForAssert(() -> assertEquals(Set.of(), uids()));
        assertThrows(ToolException.class, () -> echo.call(Map.of("text", "hello"), CONTEXT));

        stopMcpServer();
        startMcpServer();
        down = false;
        waitForAssert(() -> assertEquals(2, uids().size()));
        assertEquals("hello", tool("mcp:search:echo").call(Map.of("text", "hello"), CONTEXT));
    }

    @Test
    public void ignoresToolsOfAConnectionThatIsNotCurrent() {
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids()));
        McpServerConfig config = new McpServerConfig("search", URI.create(url()), true, false, null, null, null);
        McpServerConnection disposed = new McpServerConnection(config, null, service,
                mock(ScheduledExecutorService.class), Runnable::run, Duration.ofMinutes(1), Duration.ofSeconds(1),
                Duration.ofSeconds(1));
        disposed.dispose();

        service.toolsListed(disposed, List.of(McpSchema.Tool.builder("late", SCHEMA).build()));
        service.disconnected(disposed);

        assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids());
    }

    @Test
    public void deactivateRemovesAllTools() {
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(2, uids().size()));

        service.deactivate();

        assertEquals(Set.of(), uids());
    }

    @Test
    public void logsInWithARegisteredClient() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        assertFalse(info("search").loggedIn());

        String loginUrl = service.startLogin("search", CALLBACK_URL);

        assertTrue(loginUrl.startsWith(authorizationServer.issuer() + "/authorize?"), loginUrl);
        Map<String, String> query = query(loginUrl);
        assertEquals("code", query.get("response_type"));
        assertEquals("registered-1", query.get("client_id"));
        assertEquals(CALLBACK_URL, query.get("redirect_uri"));
        assertEquals("S256", query.get("code_challenge_method"));
        assertEquals(url(), query.get("resource"));
        assertEquals("tools", query.get("scope"));
        assertEquals(1, authorizationServer.registrations.size());
        assertTrue(authorizationServer.registrations.getFirst().contains(CALLBACK_URL));

        ServerInfo server = finishLogin(query);

        assertTrue(server.loggedIn());
        waitForAssert(() -> assertEquals(Set.of("mcp:search:echo", "mcp:search:fail"), uids()));
        assertEquals(McpServerStatus.CONNECTED, info("search").status());
        FakeAuthorizationServer.TokenRequest tokenRequest = authorizationServer.tokenRequests.getFirst();
        assertEquals("registered-1", tokenRequest.parameters().get("client_id"));
        assertEquals(CALLBACK_URL, tokenRequest.parameters().get("redirect_uri"));
        assertEquals("", tokenRequest.authorization());
    }

    @Test
    public void reusesTheRegisteredClientOfAFinishedLogin() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        service.logout("search");

        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));

        assertEquals("registered-1", query.get("client_id"));
        assertEquals(1, authorizationServer.registrations.size());
        query(service.startLogin("search", "https://other.example.com/mcp/oauth/callback"));
        assertEquals(2, authorizationServer.registrations.size());
    }

    @Test
    public void registersAgainAfterALoginThatDidNotFinish() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        assertEquals("registered-1", query(service.startLogin("search", CALLBACK_URL)).get("client_id"));

        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));

        assertEquals("registered-2", query.get("client_id"));
        finishLogin(query);
        waitForAssert(() -> assertEquals(2, uids().size()));
    }

    @Test
    public void usesTheClientDocumentWhenTheServerAcceptsIt() throws Exception {
        authorizationServer.clientDocumentSupported = true;
        authorizationServer.authorizationEndpoint = HTTPS_AUTHORIZE_URL;
        service.modified(Map.of("cloudUrl", CLOUD_URL + "/"));
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        String loginUrl = service.startLogin("search", CALLBACK_URL);

        assertTrue(loginUrl.startsWith(CLOUD_URL + "/mcp-client/start#"), loginUrl);
        Map<String, String> fragment = parameters(URI.create(loginUrl).getRawFragment());
        assertEquals(CALLBACK_URL, fragment.get("return"));
        String authorize = Objects.requireNonNull(fragment.get("authorize"));
        assertTrue(authorize.startsWith(HTTPS_AUTHORIZE_URL + "?"), authorize);
        Map<String, String> query = query(authorize);
        assertEquals(CLOUD_URL + "/mcp-client/openhab.json", query.get("client_id"));
        assertEquals(CLOUD_URL + "/mcp-client/return", query.get("redirect_uri"));
        assertEquals(List.of(), authorizationServer.registrations);

        finishLogin(query);

        waitForAssert(() -> assertEquals(2, uids().size()));
        assertEquals(CLOUD_URL + "/mcp-client/return",
                authorizationServer.tokenRequests.getFirst().parameters().get("redirect_uri"));
    }

    @Test
    public void registersAClientWhenTheClientDocumentIsOff() throws Exception {
        authorizationServer.clientDocumentSupported = true;
        authorizationServer.authorizationEndpoint = HTTPS_AUTHORIZE_URL;
        service.modified(Map.of("clientDocument", false));
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));

        assertEquals("registered-1", query.get("client_id"));
    }

    @Test
    public void registersAClientWhenTheLoginAnswerDoesNotNameTheIssuer() throws Exception {
        authorizationServer.clientDocumentSupported = true;
        authorizationServer.authorizationEndpoint = HTTPS_AUTHORIZE_URL;
        authorizationServer.issParameterSupported = false;
        service.modified(Map.of("cloudUrl", CLOUD_URL));
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        String loginUrl = service.startLogin("search", CALLBACK_URL);

        assertTrue(loginUrl.startsWith(HTTPS_AUTHORIZE_URL + "?"), loginUrl);
        assertEquals("registered-1", query(loginUrl).get("client_id"));
        assertEquals(CALLBACK_URL, query(loginUrl).get("redirect_uri"));
    }

    @Test
    public void registersAClientWhenTheLoginAddressIsNotHttps() throws Exception {
        authorizationServer.clientDocumentSupported = true;
        service.modified(Map.of("cloudUrl", CLOUD_URL));
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        String loginUrl = service.startLogin("search", CALLBACK_URL);

        assertTrue(loginUrl.startsWith(authorizationServer.issuer() + "/authorize?"), loginUrl);
        assertEquals("registered-1", query(loginUrl).get("client_id"));
        assertEquals(CALLBACK_URL, query(loginUrl).get("redirect_uri"));
    }

    @Test
    public void usesTheEnteredClientId() throws Exception {
        acceptTokensFrom(1);
        put("search", new ServerUpdate(url(), true, null, false, "my-client", null, "my-secret"));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));

        assertEquals("my-client", query.get("client_id"));
        assertEquals(List.of(), authorizationServer.registrations);
        finishLogin(query);
        // The server only lists "none", so the secret is sent in the form.
        FakeAuthorizationServer.TokenRequest tokenRequest = authorizationServer.tokenRequests.getFirst();
        assertEquals("my-secret", tokenRequest.parameters().get("client_secret"));
        assertTrue(info("search").config().clientSecret() != null);
    }

    @Test
    public void sendsTheClientSecretOnlyToTheAuthorizationServerOfItsFirstLogin() throws Exception {
        acceptTokensFrom(1);
        put("search", new ServerUpdate(url(), true, null, false, "my-client", null, "my-secret"));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        String firstIssuer = authorizationServer.issuer();
        authorizationServer.issuerPath = "/other";

        McpLoginException exception = assertThrows(McpLoginException.class,
                () -> service.startLogin("search", CALLBACK_URL));

        String message = Objects.requireNonNull(exception.getMessage());
        assertTrue(message.contains(firstIssuer) && message.contains(authorizationServer.issuer()), message);
        assertTrue(message.contains("Enter the client id and secret again"), message);
        assertFalse(message.contains("my-secret"), message);
        // Neither a logout nor saving the server without its secret changes that.
        service.logout("search");
        put("search", new ServerUpdate(url(), true, null, false, "my-client", null, null));
        assertThrows(McpLoginException.class, () -> service.startLogin("search", CALLBACK_URL));
        assertEquals(1, authorizationServer.tokenRequests.size());

        authorizationServer.issuerPath = "/auth";
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        assertEquals(2, authorizationServer.tokenRequests.size());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    public void sendsTheClientSecretToAnotherAuthorizationServerOnceTheUserAllowsIt(boolean secretEntered)
            throws Exception {
        acceptTokensFrom(1);
        put("search", new ServerUpdate(url(), true, null, false, "my-client", null, "my-secret"));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        authorizationServer.issuerPath = "/other";
        assertThrows(McpLoginException.class, () -> service.startLogin("search", CALLBACK_URL));

        // Either the secret is entered again, or the URL changes and the secret is kept for the same host.
        put("search", new ServerUpdate(secretEntered ? url() : url() + "?changed", true, null, false, "my-client", null,
                secretEntered ? "my-secret" : null));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));

        assertEquals("my-secret", authorizationServer.tokenRequests.getLast().parameters().get("client_secret"));
        // The secret now belongs to the new authorization server.
        authorizationServer.issuerPath = "/auth";
        assertThrows(McpLoginException.class, () -> service.startLogin("search", CALLBACK_URL));
    }

    @Test
    public void usesAClientIdWithoutSecretWithAnotherAuthorizationServer() throws Exception {
        acceptTokensFrom(1);
        put("search", new ServerUpdate(url(), true, null, false, "my-client", null, null));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        authorizationServer.issuerPath = "/other";

        String loginUrl = service.startLogin("search", CALLBACK_URL);

        assertEquals("my-client", query(loginUrl).get("client_id"));
    }

    @Test
    public void refreshesARefusedAccessToken() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        waitForAssert(() -> assertEquals(2, uids().size()));

        acceptTokensFrom(2);

        assertEquals("hello", tool("mcp:search:echo").call(Map.of("text", "hello"), CONTEXT));
        FakeAuthorizationServer.TokenRequest refresh = authorizationServer.tokenRequests.getLast();
        assertEquals("refresh_token", refresh.parameters().get("grant_type"));
        assertEquals(url(), refresh.parameters().get("resource"));
        assertTrue(authorizations().contains("Bearer at-2"));
    }

    @Test
    public void needsALoginWhenTheRefreshIsRefused() throws Exception {
        needsALoginWhenTheRefreshIsRefused(400);
    }

    @Test
    public void needsALoginWhenTheRefreshIsRefusedWith401() throws Exception {
        needsALoginWhenTheRefreshIsRefused(401);
    }

    private void needsALoginWhenTheRefreshIsRefused(int status) throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        waitForAssert(() -> assertEquals(2, uids().size()));

        acceptedAuthorization = authorization -> false;
        authorizationServer.refreshRefusalStatus = status;
        authorizationServer.refreshRefused = true;

        assertThrows(ToolException.class, () -> tool("mcp:search:echo").call(Map.of("text", "hello"), CONTEXT));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        assertEquals(Set.of(), uids());
        assertFalse(info("search").loggedIn());
        // The authorization server may have forgotten the client too.
        assertEquals("registered-2", query(service.startLogin("search", CALLBACK_URL)).get("client_id"));
    }

    @Test
    public void reconnectsAfterATemporaryFailureOfTheAuthorizationServer() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        waitForAssert(() -> assertEquals(2, uids().size()));

        authorizationServer.tokenAnswer = grantType -> new FakeAuthorizationServer.Answer(503, "");
        acceptTokensFrom(2);

        waitForAssert(() -> assertEquals(McpServerStatus.ERROR, info("search").status()));
        assertTrue(Objects.requireNonNull(info("search").statusMessage()).contains("HTTP 503"));
        assertTrue(info("search").loggedIn());

        authorizationServer.tokenAnswer = grantType -> null;
        waitForAssert(() -> assertEquals(McpServerStatus.CONNECTED, info("search").status()));
        assertEquals("hello", tool("mcp:search:echo").call(Map.of("text", "hello"), CONTEXT));
    }

    @Test
    public void logoutRemovesTheTokens() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        waitForAssert(() -> assertEquals(2, uids().size()));

        ServerInfo server = Objects.requireNonNull(service.logout("search"));

        assertFalse(server.loggedIn());
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        assertEquals(Set.of(), uids());
    }

    @Test
    public void changingTheUrlLogsOut() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        assertTrue(info("search").loggedIn());

        put("search", update(url() + "?changed", true));

        assertFalse(info("search").loggedIn());
    }

    @Test
    public void refusesALoginAnswerFromAnotherIssuer() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));
        String code = authorizationServer.issueCode(Objects.requireNonNull(query.get("code_challenge")));

        assertThrows(McpLoginException.class,
                () -> service.finishLogin(code, query.get("state"), "https://evil.example.com", null, null));
        // A login can only be finished once.
        assertThrows(McpLoginException.class,
                () -> service.finishLogin(code, query.get("state"), authorizationServer.issuer(), null, null));
        assertFalse(info("search").loggedIn());
        assertEquals(List.of(), authorizationServer.tokenRequests);
    }

    @Test
    public void refusesALoginAnswerWithoutTheIssuer() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));
        String code = authorizationServer.issueCode(Objects.requireNonNull(query.get("code_challenge")));

        assertThrows(McpLoginException.class, () -> service.finishLogin(code, query.get("state"), null, null, null));
    }

    @Test
    public void reportsAnUnknownLoginAndAnError() throws Exception {
        McpLoginException unknown = assertThrows(McpLoginException.class,
                () -> service.finishLogin("code", "unknown", null, null, null));
        assertTrue(Objects.requireNonNull(unknown.getMessage()).contains("unknown or has expired"));

        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));
        McpLoginException denied = assertThrows(McpLoginException.class, () -> service.finishLogin(null,
                query.get("state"), authorizationServer.issuer(), "access_denied", "The user said no."));
        assertTrue(Objects.requireNonNull(denied.getMessage()).contains("The user said no."));
    }

    @Test
    public void asksForTheDefaultScopesAfterTheOthersWereRefused() throws Exception {
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));
        finishLogin(query(service.startLogin("search", CALLBACK_URL)));
        waitForAssert(() -> assertEquals(McpServerStatus.CONNECTED, info("search").status()));
        missingScope = "admin";
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        Map<String, String> query = query(service.startLogin("search", CALLBACK_URL));
        assertTrue(Objects.requireNonNull(query.get("scope")).contains("admin"));
        assertThrows(McpLoginException.class, () -> service.finishLogin(null, query.get("state"),
                authorizationServer.issuer(), "invalid_scope", null));

        assertEquals("tools profile", query(service.startLogin("search", CALLBACK_URL)).get("scope"));
    }

    @Test
    public void refusesAnAuthorizationServerWithoutPkce() {
        authorizationServer.pkceSupported = false;
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        McpLoginException exception = assertThrows(McpLoginException.class,
                () -> service.startLogin("search", CALLBACK_URL));
        assertTrue(Objects.requireNonNull(exception.getMessage()).contains("PKCE"));
    }

    @Test
    public void refusesMetadataOfAnotherIssuer() {
        authorizationServer.metadataIssuer = "https://evil.example.com";
        acceptTokensFrom(1);
        put("search", update(url(), true));
        waitForAssert(() -> assertEquals(McpServerStatus.LOGIN_REQUIRED, info("search").status()));

        assertThrows(McpLoginException.class, () -> service.startLogin("search", CALLBACK_URL));
    }

    private void acceptTokensFrom(int first) {
        acceptedAuthorization = authorization -> authorization.startsWith("Bearer at-")
                && Integer.parseInt(authorization.substring("Bearer at-".length())) >= first;
    }

    private ServerInfo finishLogin(Map<String, String> query) throws McpLoginException {
        String code = authorizationServer.issueCode(Objects.requireNonNull(query.get("code_challenge")));
        return service.finishLogin(code, query.get("state"), authorizationServer.issuer(), null, null);
    }

    private McpClientService createService() {
        McpClientService service = new McpClientService(storageService, oauthFactory, httpClient, groupRegistry,
                groupProvider, Clock.systemUTC(), Duration.ofMillis(200), Duration.ofMillis(100),
                Duration.ofMillis(100));
        service.activate(Map.of());
        return service;
    }

    private void put(String id, ServerUpdate update) {
        service.putServer(id, update);
    }

    private static ServerUpdate update(String url, boolean enabled) {
        return update(url, enabled, null);
    }

    private static ServerUpdate update(String url, boolean enabled, @Nullable ToolAccess access) {
        return new ServerUpdate(url, enabled, access, false, null, null, null);
    }

    private static ServerUpdate update(String url, String clientId, @Nullable String token,
            @Nullable String clientSecret) {
        return new ServerUpdate(url, false, null, false, clientId, token, clientSecret);
    }

    private ServerInfo info(String id) {
        return Objects.requireNonNull(service.getServer(id));
    }

    private void startMcpServer() {
        HttpServletStreamableServerTransportProvider transport = HttpServletStreamableServerTransportProvider.builder()
                .jsonMapper(new JacksonMcpJsonMapper(JsonMapper.shared())).mcpEndpoint("/mcp").build();
        mcpServer = McpServer.sync(transport).serverInfo("test", "1.0")
                .capabilities(ServerCapabilities.builder().tools(true).build())
                .tools(echoTool("echo"), failTool("Fails")).build();
        mcpServlet = transport;
    }

    private void stopMcpServer() {
        McpSyncServer mcpServer = this.mcpServer;
        if (mcpServer != null) {
            mcpServer.close();
            this.mcpServer = null;
        }
    }

    private SyncToolSpecification echoTool(String name) {
        return SyncToolSpecification.builder()
                .tool(McpSchema.Tool.builder(name, SCHEMA)
                        .annotations(ToolAnnotations.builder().readOnlyHint(true).build()).build())
                .callHandler((exchange, request) -> CallToolResult.builder()
                        .addTextContent(String.valueOf(request.arguments().get("text"))).build())
                .build();
    }

    private SyncToolSpecification failTool(String description) {
        CallToolResult failure = CallToolResult.builder().addTextContent("bad input").isError(true).build();
        return SyncToolSpecification.builder()
                .tool(McpSchema.Tool.builder("fail", SCHEMA).description(description).build())
                .callHandler((exchange, request) -> failure).build();
    }

    private McpSyncServer server() {
        return Objects.requireNonNull(mcpServer);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private String url() {
        return baseUrl() + "/mcp";
    }

    private String url(String path) {
        return baseUrl() + "/" + path + "/mcp";
    }

    private List<String> authorizations() {
        return requests.stream().map(Request::authorization).toList();
    }

    private Set<String> uids() {
        return service.getAll().stream().map(Tool::getUID).collect(Collectors.toSet());
    }

    private Tool tool(String uid) {
        return service.getAll().stream().filter(tool -> uid.equals(tool.getUID())).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private ProviderChangeListener<Tool> addListener() {
        ProviderChangeListener<Tool> listener = mock(ProviderChangeListener.class);
        service.addProviderChangeListener(listener);
        return listener;
    }

    private Set<String> groups() {
        return groupRegistry.stream().map(ToolGroup::getUID).collect(Collectors.toSet());
    }

    @SuppressWarnings("unchecked")
    private ProviderChangeListener<ToolGroup> addGroupListener() {
        ProviderChangeListener<ToolGroup> listener = mock(ProviderChangeListener.class);
        groupProvider.addProviderChangeListener(listener);
        return listener;
    }

    private static Map<String, String> query(String url) {
        return parameters(URI.create(url).getRawQuery());
    }

    private static Map<String, String> parameters(String text) {
        Map<String, String> parameters = new HashMap<>();
        for (String parameter : text.split("&")) {
            String[] parts = parameter.split("=", 2);
            parameters.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return parameters;
    }

    // Passes requests to the current MCP server, so a test can replace the server without giving up the port.
    private class McpServlet extends HttpServlet {

        private static final long serialVersionUID = 1L;

        @Override
        @NonNullByDefault({})
        public void service(ServletRequest request, ServletResponse response) throws ServletException, IOException {
            Objects.requireNonNull(mcpServlet).service(request, response);
        }
    }
}
