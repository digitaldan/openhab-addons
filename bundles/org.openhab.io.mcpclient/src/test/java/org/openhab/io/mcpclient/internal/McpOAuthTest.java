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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.auth.oauth2client.internal.InMemoryOAuthFactory;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.test.storage.VolatileStorage;
import org.openhab.io.mcpclient.internal.FakeAuthorizationServer.Answer;

import com.google.gson.Gson;

/**
 * Tests for {@link McpOAuth} against an authorization server that runs in the test.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@Timeout(60)
public class McpOAuthTest {

    private static final String SERVER_ID = "search";
    private static final String CALLBACK_URL = "http://openhab.local:8080/mcp/oauth/callback";

    private final FakeAuthorizationServer authorizationServer = new FakeAuthorizationServer(this::baseUrl);
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private @NonNullByDefault({}) Server jetty;
    private @NonNullByDefault({}) HttpClient httpClient;
    private @NonNullByDefault({}) McpOAuth oauth;
    private int port;

    @BeforeEach
    public void setUp() throws Exception {
        jetty = new Server();
        ServerConnector connector = new ServerConnector(jetty);
        connector.setHost("127.0.0.1");
        jetty.addConnector(connector);
        ServletContextHandler context = new ServletContextHandler();
        context.addServlet(new ServletHolder(authorizationServer), "/*");
        jetty.setHandler(context);
        jetty.start();
        port = connector.getLocalPort();

        httpClient = new HttpClient();
        httpClient.start();
        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.createHttpClient(anyString())).thenAnswer(invocation -> new HttpClient());
        oauth = new McpOAuth(InMemoryOAuthFactory.create(httpClientFactory), new McpOAuthDiscovery(httpClient),
                new VolatileStorage<>(), Clock.systemUTC());
    }

    @AfterEach
    public void tearDown() throws Exception {
        executor.shutdownNow();
        oauth.dispose();
        jetty.stop();
        httpClient.stop();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "429 | {}", "503 | {\"error\":\"invalid_grant\"}", "400 | {}",
            "400 | {\"error\":null}", "400 | <html>", "400 | {\"error\":\"temporarily_unavailable\"}",
            "400 | {\"error\":\"server_error\"}" })
    public void keepsTheTokensWhenTheRefreshFailsTemporarily(int status, String body) throws Exception {
        authorizationServer.expiresIn = 1;
        McpOAuth.Tokens tokens = login();
        authorizationServer.tokenAnswer = grantType -> new Answer(status, body);

        assertThrows(IOException.class, tokens::accessToken);
        assertThrows(IOException.class, () -> tokens.refreshAfterRefusal("at-1"));
        assertTrue(oauth.isLoggedIn(SERVER_ID));

        authorizationServer.tokenAnswer = grantType -> null;
        assertEquals("at-2", tokens.accessToken());
    }

    @Test
    public void keepsTheTokensWhenTheAuthorizationServerIsDown() throws Exception {
        McpOAuth.Tokens tokens = login();
        jetty.stop();

        IOException exception = assertThrows(IOException.class, () -> tokens.refreshAfterRefusal("at-1"));

        // A cause would look as if the MCP server itself was down.
        assertNull(exception.getCause());
        assertTrue(oauth.isLoggedIn(SERVER_ID));
        assertEquals("at-1", tokens.accessToken());
    }

    @ParameterizedTest
    @ValueSource(strings = { "invalid_grant", "invalid_client", "unauthorized_client" })
    public void removesTheTokensWhenTheyAreRevoked(String error) throws Exception {
        McpOAuth.Tokens tokens = login();
        authorizationServer.tokenAnswer = grantType -> new Answer(400, "{\"error\":\"" + error + "\"}");

        assertFalse(tokens.refreshAfterRefusal("at-1"));

        assertFalse(oauth.isLoggedIn(SERVER_ID));
        assertThrows(McpLoginRequiredException.class, tokens::accessToken);
    }

    @Test
    public void needsALoginButKeepsTheTokensAfterAnotherError() throws Exception {
        McpOAuth.Tokens tokens = login();
        authorizationServer.tokenAnswer = grantType -> new Answer(400, "{\"error\":\"invalid_scope\"}");

        assertFalse(tokens.refreshAfterRefusal("at-1"));

        assertTrue(oauth.isLoggedIn(SERVER_ID));
    }

    @ParameterizedTest
    @ValueSource(ints = { 403, 404 })
    public void needsALoginWhenTheTokenEndpointRefusesTheRequest(int status) throws Exception {
        McpOAuth.Tokens tokens = login();
        authorizationServer.tokenAnswer = grantType -> new Answer(status, "{\"error\":\"invalid_grant\"}");

        assertFalse(tokens.refreshAfterRefusal("at-1"));
    }

    @Test
    public void needsALoginAfterALogoutDuringTheRefresh() throws Exception {
        McpOAuth.Tokens tokens = login();
        authorizationServer.tokenAnswer = grantType -> {
            oauth.logout(SERVER_ID);
            return null;
        };

        assertFalse(tokens.refreshAfterRefusal("at-1"));
        assertFalse(oauth.isLoggedIn(SERVER_ID));
    }

    @Test
    public void refreshesOnceForRequestsRefusedAtTheSameTime() throws Exception {
        McpOAuth.Tokens tokens = login();
        Callable<Boolean> refused = () -> tokens.refreshAfterRefusal("at-1");

        for (Future<Boolean> result : executor.invokeAll(Collections.nCopies(4, refused))) {
            assertTrue(result.get());
        }

        assertEquals(1, refreshes().size());
        assertEquals("at-2", tokens.accessToken());
    }

    @Test
    public void refreshesATokenWithoutALifetimeOnlyWhenItIsRefused() throws Exception {
        authorizationServer.expiresIn = null;
        McpOAuth.Tokens tokens = login();

        assertEquals("at-1", tokens.accessToken());
        assertEquals("at-1", tokens.accessToken());
        assertEquals(0, refreshes().size());

        assertTrue(tokens.refreshAfterRefusal("at-1"));
        assertEquals("at-2", tokens.accessToken());
        assertEquals("at-2", tokens.accessToken());
        assertEquals(1, refreshes().size());
    }

    @Test
    public void refreshesWithoutAScope() throws Exception {
        McpOAuth.Tokens tokens = login();

        tokens.refreshAfterRefusal("at-1");

        assertFalse(refreshes().getFirst().parameters().containsKey("scope"));
    }

    @Test
    public void refusesALoginWithoutAnAccessToken() throws Exception {
        Map<String, String> query = startLogin(null);
        authorizationServer.tokenAnswer = grantType -> new Answer(200, "{\"error\":\"bad_verification_code\"}");

        McpLoginException exception = assertThrows(McpLoginException.class, () -> finishLogin(query));

        assertTrue(Objects.requireNonNull(exception.getMessage()).contains("no access token"));
        assertFalse(oauth.isLoggedIn(SERVER_ID));
    }

    @Test
    public void keepsTheTokensOfANewerLogin() throws Exception {
        McpOAuth.Tokens tokens = login();
        CountDownLatch refreshing = new CountDownLatch(1);
        CountDownLatch loggedIn = new CountDownLatch(1);
        authorizationServer.tokenAnswer = grantType -> {
            if (!"refresh_token".equals(grantType)) {
                return null;
            }
            refreshing.countDown();
            try {
                loggedIn.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Answer(400, "{\"error\":\"invalid_grant\"}");
        };
        Future<Boolean> refresh = executor.submit(() -> tokens.refreshAfterRefusal("at-1"));
        assertTrue(refreshing.await(30, TimeUnit.SECONDS));

        // Also shows that a login does not wait for a refresh that takes long.
        McpOAuth.Tokens newTokens = login();
        loggedIn.countDown();

        assertInstanceOf(IOException.class, assertThrows(ExecutionException.class, refresh::get).getCause());
        assertTrue(oauth.isLoggedIn(SERVER_ID));
        assertEquals("at-2", newTokens.accessToken());
    }

    @Test
    public void asksForTheGrantedAndTheMissingScopes() throws Exception {
        authorizationServer.grantedScope = "tools";
        login();
        String challenge = "Bearer error=\"insufficient_scope\", scope=\"write tools\"";

        assertEquals("tools write", startLogin(challenge).get("scope"));

        // The scopes are still known when the tokens have been revoked.
        authorizationServer.refreshRefused = true;
        assertFalse(Objects.requireNonNull(oauth.tokens(SERVER_ID)).refreshAfterRefusal("at-1"));
        assertEquals("tools write", startLogin(challenge).get("scope"));
        assertEquals("write", startLogin("Bearer scope=\"write\"").get("scope"));

        oauth.logout(SERVER_ID);
        assertEquals("write tools", startLogin(challenge).get("scope"));
    }

    @Test
    public void readsARecordStoredBeforeTheIssuerOfTheClientSecretWasKept() {
        McpOAuth.McpOAuthRecord record = Objects.requireNonNull(new Gson().fromJson(
                "{\"resource\":\"https://mcp.example.com/mcp\",\"registrationUnconfirmed\":false,\"scope\":\"tools\"}",
                McpOAuth.McpOAuthRecord.class));

        assertEquals("https://mcp.example.com/mcp", record.resource());
        assertEquals("tools", record.scope());
        assertNull(record.clientSecretIssuer());
    }

    private McpOAuth.Tokens login() throws Exception {
        finishLogin(startLogin(null));
        return Objects.requireNonNull(oauth.tokens(SERVER_ID));
    }

    private Map<String, String> startLogin(@Nullable String challenge) throws McpLoginException {
        McpServerConfig config = new McpServerConfig(SERVER_ID, URI.create(baseUrl() + "/mcp"), true, false, false,
                null, null, null);
        Map<String, String> query = new HashMap<>();
        for (String parameter : URI.create(oauth.startLogin(config, CALLBACK_URL, challenge)).getRawQuery()
                .split("&")) {
            String[] parts = parameter.split("=", 2);
            query.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return query;
    }

    private void finishLogin(Map<String, String> query) throws McpLoginException {
        String code = authorizationServer.issueCode(Objects.requireNonNull(query.get("code_challenge")));
        oauth.finishLogin(code, query.get("state"), authorizationServer.issuer(), null, null);
    }

    private List<FakeAuthorizationServer.TokenRequest> refreshes() {
        return authorizationServer.tokenRequests.stream()
                .filter(request -> "refresh_token".equals(request.parameters().get("grant_type"))).toList();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }
}
