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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.Gson;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The {@link FakeAuthorizationServer} serves the OAuth metadata of an MCP server and acts as its authorization server
 * in tests. It is mounted at {@code /.well-known/*} and {@code /auth/*}, the MCP server at {@code /mcp}.
 * <p>
 * The test plays the browser: it reads the authorization URL, puts its code challenge with {@link #issueCode}, and
 * finishes the login with the code.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class FakeAuthorizationServer extends HttpServlet {

    private static final long serialVersionUID = 1L;

    /**
     * A token request.
     *
     * @param parameters the form parameters
     * @param authorization the {@code Authorization} header, or an empty string
     */
    public record TokenRequest(Map<String, String> parameters, String authorization) {
    }

    /**
     * An answer of the token endpoint.
     *
     * @param status the HTTP status
     * @param body the body
     */
    public record Answer(int status, String body) {
    }

    private final transient Gson gson = new Gson();
    private final transient Supplier<String> baseUrl;

    public final List<TokenRequest> tokenRequests = new CopyOnWriteArrayList<>();
    public final List<String> registrations = new CopyOnWriteArrayList<>();
    public volatile boolean clientDocumentSupported;
    public volatile boolean issParameterSupported = true;
    // The path of the issuer. The endpoints stay below /auth.
    public volatile String issuerPath = "/auth";
    // The test's own authorization endpoint when null.
    public volatile @Nullable String authorizationEndpoint;
    public volatile boolean pkceSupported = true;
    public volatile @Nullable String metadataIssuer;
    public volatile boolean refreshRefused;
    // Some servers refuse with 401 and no WWW-Authenticate header.
    public volatile int refreshRefusalStatus = 400;
    // Returns the answer to a token request with the given grant type, or null to handle the request normally.
    public transient volatile Function<String, @Nullable Answer> tokenAnswer = grantType -> null;
    // Left out of the answer when null.
    public volatile @Nullable Integer expiresIn = 3600;
    public volatile @Nullable String grantedScope;
    private volatile @Nullable String code;
    private volatile @Nullable String codeChallenge;
    private volatile int tokenCount;

    /**
     * Creates the server.
     *
     * @param baseUrl gives the base URL of the test server, such as {@code http://127.0.0.1:1234}
     */
    public FakeAuthorizationServer(Supplier<String> baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String issuer() {
        return baseUrl.get() + issuerPath;
    }

    public String resourceMetadataUrl() {
        return baseUrl.get() + "/.well-known/oauth-protected-resource/mcp";
    }

    /**
     * Issues an authorization code, as the authorization endpoint would after the user agreed.
     *
     * @param codeChallenge the code challenge of the authorization URL
     * @return the code
     */
    public String issueCode(String codeChallenge) {
        String code = "code-" + System.nanoTime();
        this.code = code;
        this.codeChallenge = codeChallenge;
        return code;
    }

    /**
     * Returns the access token that the next token response will contain.
     */
    public String nextAccessToken() {
        return "at-" + (tokenCount + 1);
    }

    @Override
    protected void doGet(@NonNullByDefault({}) HttpServletRequest request,
            @NonNullByDefault({}) HttpServletResponse response) throws IOException {
        String path = request.getRequestURI();
        if ("/.well-known/oauth-protected-resource/mcp".equals(path)) {
            json(response, 200, Map.of("resource", baseUrl.get() + "/mcp", "authorization_servers", List.of(issuer()),
                    "scopes_supported", List.of("tools", "profile")));
        } else if (("/.well-known/oauth-authorization-server" + issuerPath).equals(path)) {
            String issuer = metadataIssuer;
            String authorizationEndpoint = this.authorizationEndpoint;
            String endpoints = baseUrl.get() + "/auth";
            json(response, 200, Map.of("issuer", issuer == null ? issuer() : issuer, "authorization_endpoint",
                    authorizationEndpoint == null ? endpoints + "/authorize" : authorizationEndpoint, "token_endpoint",
                    endpoints + "/token", "registration_endpoint", endpoints + "/register",
                    "code_challenge_methods_supported", pkceSupported ? List.of("S256") : List.of("plain"),
                    "token_endpoint_auth_methods_supported", List.of("none"), "client_id_metadata_document_supported",
                    clientDocumentSupported, "authorization_response_iss_parameter_supported", issParameterSupported));
        } else {
            response.setStatus(404);
        }
    }

    @Override
    protected void doPost(@NonNullByDefault({}) HttpServletRequest request,
            @NonNullByDefault({}) HttpServletResponse response) throws IOException {
        String path = request.getRequestURI();
        if ("/auth/register".equals(path)) {
            registrations.add(new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            json(response, 201,
                    Map.of("client_id", "registered-" + registrations.size(), "token_endpoint_auth_method", "none"));
        } else if ("/auth/token".equals(path)) {
            token(request, response);
        } else {
            response.setStatus(404);
        }
    }

    private void token(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, String> parameters = new HashMap<>();
        request.getParameterMap().forEach((name, values) -> parameters.put(name, values[0]));
        String authorization = request.getHeader("Authorization");
        tokenRequests.add(new TokenRequest(parameters, authorization == null ? "" : authorization));
        Answer answer = tokenAnswer.apply(parameters.getOrDefault("grant_type", ""));
        if (answer != null) {
            response.setStatus(answer.status());
            response.setContentType("application/json");
            response.getWriter().write(answer.body());
            return;
        }
        if (!(baseUrl.get() + "/mcp").equals(parameters.get("resource"))) {
            json(response, 400, Map.of("error", "invalid_target"));
            return;
        }
        if ("authorization_code".equals(parameters.get("grant_type"))) {
            String code = this.code;
            String verifier = parameters.get("code_verifier");
            if (code == null || !code.equals(parameters.get("code")) || verifier == null
                    || !s256(verifier).equals(codeChallenge)) {
                json(response, 400, Map.of("error", "invalid_grant"));
                return;
            }
            this.code = null;
        } else if (!"refresh_token".equals(parameters.get("grant_type"))
                || !("rt-" + tokenCount).equals(parameters.get("refresh_token")) || refreshRefused) {
            json(response, refreshRefused ? refreshRefusalStatus : 400,
                    Map.of("error", "invalid_grant", "error_description", "The refresh token is invalid."));
            return;
        }
        tokenCount++;
        Map<String, Object> tokens = new HashMap<>(Map.of("access_token", "at-" + tokenCount, "token_type", "Bearer",
                "refresh_token", "rt-" + tokenCount));
        Integer expiresIn = this.expiresIn;
        if (expiresIn != null) {
            tokens.put("expires_in", expiresIn);
        }
        String grantedScope = this.grantedScope;
        if (grantedScope != null) {
            tokens.put("scope", grantedScope);
        }
        json(response, 200, tokens);
    }

    private void json(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write(gson.toJson(body));
    }

    private static String s256(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
