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

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.CompletableResponseListener;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * The {@link McpOAuthDiscovery} finds the authorization server of an MCP server and registers clients with it, as
 * described in the authorization part of the MCP specification: it reads the protected resource metadata (RFC 9728)
 * of the MCP server, the metadata of its authorization server (RFC 8414 or OpenID Connect discovery), and registers a
 * client dynamically (RFC 7591) where needed.
 * <p>
 * All URLs it is given or finds must use https, unless the MCP server itself is reached over http.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class McpOAuthDiscovery {

    /**
     * The parameters of the {@code WWW-Authenticate} header of a 401 or 403 response.
     *
     * @param resourceMetadata the URL of the protected resource metadata, or {@code null} if not given
     * @param scope the scopes the server asks for, or {@code null} if not given
     * @param error the error code, such as {@code insufficient_scope}, or {@code null} if not given
     */
    record Challenge(@Nullable String resourceMetadata, @Nullable String scope, @Nullable String error) {

        static final Challenge NONE = new Challenge(null, null, null);

        /**
         * Returns whether the access token was refused because it lacks permissions.
         *
         * @return {@code true} if the token needs more scopes
         */
        boolean insufficientScope() {
            return "insufficient_scope".equals(error);
        }

        /**
         * Reads the parameters of a {@code WWW-Authenticate} header. Unknown parameters are ignored.
         *
         * @param header the header value, or {@code null} if the response had none
         * @return the parameters
         */
        static Challenge parse(@Nullable String header) {
            if (header == null) {
                return NONE;
            }
            Map<String, String> parameters = new LinkedHashMap<>();
            Matcher matcher = AUTH_PARAM.matcher(header);
            while (matcher.find()) {
                String quoted = matcher.group(2);
                String value = quoted != null ? quoted.replaceAll("\\\\(.)", "$1") : matcher.group(3);
                parameters.putIfAbsent(matcher.group(1).toLowerCase(Locale.ROOT), value);
            }
            return new Challenge(parameters.get("resource_metadata"), blankToNull(parameters.get("scope")),
                    parameters.get("error"));
        }
    }

    /**
     * What the protected resource metadata says about the MCP server.
     *
     * @param resource the resource indicator to send to the authorization server
     * @param authorizationServer the issuer of the authorization server to use
     * @param scope the scopes the server supports, separated by spaces, or {@code null} if it lists none
     */
    record ProtectedResource(String resource, String authorizationServer, @Nullable String scope) {
    }

    /**
     * What the metadata of an authorization server says.
     *
     * @param issuer the issuer, as the metadata gives it
     * @param authorizationEndpoint the URL of the authorization endpoint
     * @param tokenEndpoint the URL of the token endpoint
     * @param registrationEndpoint the URL of the dynamic client registration endpoint, or {@code null} if it has none
     * @param clientIdMetadataDocumentSupported whether client ids can be URLs of client metadata documents
     * @param issParameterSupported whether the authorization response always contains the {@code iss} parameter
     * @param tokenEndpointAuthMethods the client authentication methods of the token endpoint
     */
    record AuthorizationServer(String issuer, URI authorizationEndpoint, URI tokenEndpoint,
            @Nullable URI registrationEndpoint, boolean clientIdMetadataDocumentSupported,
            boolean issParameterSupported, List<String> tokenEndpointAuthMethods) {

        /**
         * Returns whether the token endpoint accepts the client secret in the {@code Authorization} header.
         */
        boolean supportsBasicAuth() {
            // RFC 8414 makes client_secret_basic the default when the server lists no methods.
            return tokenEndpointAuthMethods.isEmpty() || tokenEndpointAuthMethods.contains(CLIENT_SECRET_BASIC);
        }
    }

    /**
     * A client registered with an authorization server.
     *
     * @param issuer the issuer of the authorization server
     * @param redirectUri the redirect URI the client was registered with
     * @param clientId the client id
     * @param clientSecret the client secret, or {@code null} for a public client
     * @param basicAuth whether the client secret is sent in the {@code Authorization} header
     */
    record Registration(String issuer, String redirectUri, String clientId, @Nullable String clientSecret,
            boolean basicAuth) {

        /**
         * Returns a string without the client secret, so that it never ends up in a log.
         */
        @Override
        public String toString() {
            return "Registration[issuer=" + issuer + ", redirectUri=" + redirectUri + ", clientId=" + clientId + "]";
        }
    }

    static final Duration TIMEOUT = Duration.ofSeconds(10);
    static final int MAX_RESPONSE_SIZE = 64 * 1024;

    private static final Pattern AUTH_PARAM = Pattern
            .compile("([A-Za-z0-9_-]+)\\s*=\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^\\s,\"]+))");
    private static final String PROTECTED_RESOURCE_PATH = "/.well-known/oauth-protected-resource";
    private static final String AUTHORIZATION_SERVER_PATH = "/.well-known/oauth-authorization-server";
    private static final String OPENID_CONFIGURATION_PATH = "/.well-known/openid-configuration";
    private static final String CLIENT_SECRET_BASIC = "client_secret_basic";
    private static final String CLIENT_SECRET_POST = "client_secret_post";
    private static final String NONE = "none";

    private final Logger logger = LoggerFactory.getLogger(McpOAuthDiscovery.class);

    private final HttpClient httpClient;

    /**
     * Creates the discovery.
     *
     * @param httpClient the started HTTP client to use
     */
    McpOAuthDiscovery(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /**
     * Reads the protected resource metadata of an MCP server. It is taken from the URL in the challenge if there is
     * one, otherwise from the well-known URL for the path of the server, then from the well-known URL at its root.
     *
     * @param serverUrl the URL of the MCP server
     * @param challenge the challenge of the last 401 or 403 response of the server
     * @return the metadata
     * @throws McpLoginException if no valid metadata is found
     */
    ProtectedResource protectedResource(URI serverUrl, Challenge challenge) throws McpLoginException {
        boolean allowHttp = allowsHttp(serverUrl);
        List<URI> urls = new ArrayList<>();
        String resourceMetadata = challenge.resourceMetadata();
        if (resourceMetadata != null) {
            urls.add(checkUrl(resourceMetadata, allowHttp, "resource metadata"));
        } else {
            String path = serverUrl.getRawPath();
            if (path != null && !path.isEmpty() && !"/".equals(path)) {
                urls.add(withPath(serverUrl, PROTECTED_RESOURCE_PATH + path));
            }
            urls.add(withPath(serverUrl, PROTECTED_RESOURCE_PATH));
        }
        for (URI url : urls) {
            JsonObject metadata = getJson(url);
            if (metadata == null) {
                continue;
            }
            String resource = string(metadata, "resource");
            String canonical = canonical(serverUrl);
            if (resource == null) {
                resource = canonical;
            } else if (!covers(resource, canonical)) {
                throw new McpLoginException("The metadata of the server is for another resource: " + resource);
            }
            List<String> servers = strings(metadata, "authorization_servers");
            if (servers.isEmpty()) {
                throw new McpLoginException("The metadata of the server names no authorization server.");
            }
            List<String> scopes = strings(metadata, "scopes_supported");
            return new ProtectedResource(resource, servers.getFirst(),
                    scopes.isEmpty() ? null : String.join(" ", scopes));
        }
        throw new McpLoginException("The server does not publish OAuth metadata, so openHAB cannot log in to it.");
    }

    /**
     * Reads the metadata of an authorization server, trying the OAuth and OpenID Connect well-known URLs in the order
     * the MCP specification gives.
     *
     * @param issuer the issuer, as the protected resource metadata gives it
     * @param serverUrl the URL of the MCP server, which decides whether http URLs are allowed
     * @return the metadata
     * @throws McpLoginException if no valid metadata is found, or if the server does not support PKCE with S256
     */
    AuthorizationServer authorizationServer(String issuer, URI serverUrl) throws McpLoginException {
        boolean allowHttp = allowsHttp(serverUrl);
        URI issuerUrl = checkUrl(issuer, allowHttp, "authorization server");
        if (issuerUrl.getRawQuery() != null || issuerUrl.getRawFragment() != null) {
            throw new McpLoginException("The authorization server " + issuer + " is not a valid issuer.");
        }
        String path = issuerUrl.getRawPath() == null ? "" : issuerUrl.getRawPath();
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        List<URI> urls = path.isEmpty()
                ? List.of(withPath(issuerUrl, AUTHORIZATION_SERVER_PATH),
                        withPath(issuerUrl, OPENID_CONFIGURATION_PATH))
                : List.of(withPath(issuerUrl, AUTHORIZATION_SERVER_PATH + path),
                        withPath(issuerUrl, OPENID_CONFIGURATION_PATH + path),
                        withPath(issuerUrl, path + OPENID_CONFIGURATION_PATH));
        for (URI url : urls) {
            JsonObject metadata = getJson(url);
            if (metadata == null) {
                continue;
            }
            String metadataIssuer = string(metadata, "issuer");
            if (metadataIssuer == null || !sameIssuer(metadataIssuer, issuer)) {
                throw new McpLoginException("The metadata of the authorization server " + issuer
                        + " names another issuer: " + metadataIssuer);
            }
            if (!strings(metadata, "code_challenge_methods_supported").contains("S256")) {
                throw new McpLoginException("The authorization server " + issuer
                        + " does not support PKCE with S256, which the MCP specification requires.");
            }
            URI authorizationEndpoint = checkUrl(required(metadata, "authorization_endpoint"), allowHttp,
                    "authorization endpoint");
            URI tokenEndpoint = checkUrl(required(metadata, "token_endpoint"), allowHttp, "token endpoint");
            String registration = string(metadata, "registration_endpoint");
            return new AuthorizationServer(metadataIssuer, authorizationEndpoint, tokenEndpoint,
                    registration == null ? null : checkUrl(registration, allowHttp, "registration endpoint"),
                    bool(metadata, "client_id_metadata_document_supported"),
                    bool(metadata, "authorization_response_iss_parameter_supported"),
                    strings(metadata, "token_endpoint_auth_methods_supported"));
        }
        throw new McpLoginException("Cannot read the metadata of the authorization server " + issuer + ".");
    }

    /**
     * Registers openHAB as a client with an authorization server (RFC 7591). It asks for a public client if the
     * server allows one.
     *
     * @param server the authorization server
     * @param redirectUri the redirect URI of the client
     * @return the registration
     * @throws McpLoginException if the server has no registration endpoint or refuses the registration
     */
    Registration register(AuthorizationServer server, String redirectUri) throws McpLoginException {
        URI endpoint = server.registrationEndpoint();
        if (endpoint == null) {
            throw new McpLoginException("The authorization server " + server.issuer() + " does not register clients.");
        }
        List<String> methods = server.tokenEndpointAuthMethods();
        String method = methods.contains(NONE) ? NONE
                : server.supportsBasicAuth() ? CLIENT_SECRET_BASIC : CLIENT_SECRET_POST;
        JsonObject body = new JsonObject();
        body.addProperty("client_name", "openHAB");
        body.addProperty("client_uri", "https://www.openhab.org");
        body.add("redirect_uris", array(redirectUri));
        body.add("grant_types", array("authorization_code", "refresh_token"));
        body.add("response_types", array("code"));
        body.addProperty("token_endpoint_auth_method", method);
        body.addProperty("application_type", isLoopback(URI.create(redirectUri)) ? "native" : "web");

        Request request = httpClient.newRequest(endpoint).method(HttpMethod.POST).followRedirects(false)
                .timeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).headers(headers -> {
                    headers.put(HttpHeader.ACCEPT, "application/json");
                }).body(new StringRequestContent("application/json", body.toString(), StandardCharsets.UTF_8));
        ContentResponse response = send(request);
        if (response.getStatus() != 200 && response.getStatus() != 201) {
            throw new McpLoginException("The authorization server " + server.issuer()
                    + " refused to register openHAB (HTTP " + response.getStatus() + ").");
        }
        JsonObject registration = parse(response);
        if (registration == null) {
            throw new McpLoginException("The authorization server " + server.issuer()
                    + " sent an invalid answer to the client registration.");
        }
        String clientId = string(registration, "client_id");
        if (clientId == null) {
            throw new McpLoginException(
                    "The authorization server " + server.issuer() + " registered openHAB without a client id.");
        }
        String clientSecret = string(registration, "client_secret");
        String registeredMethod = string(registration, "token_endpoint_auth_method");
        boolean basicAuth = clientSecret != null
                && CLIENT_SECRET_BASIC.equals(registeredMethod == null ? method : registeredMethod);
        return new Registration(server.issuer(), redirectUri, clientId, clientSecret, basicAuth);
    }

    /**
     * Returns the canonical URI of an MCP server, which identifies it to the authorization server: the scheme and the
     * host in lower case, without a default port, a query or a fragment. The query is left out because RFC 8707
     * advises against one and because it may hold a key.
     *
     * @param serverUrl the URL of the MCP server
     * @return the canonical URI
     */
    static String canonical(URI serverUrl) {
        String scheme = String.valueOf(serverUrl.getScheme()).toLowerCase(Locale.ROOT);
        String host = String.valueOf(serverUrl.getHost()).toLowerCase(Locale.ROOT);
        int port = serverUrl.getPort();
        boolean defaultPort = port == -1 || ("https".equals(scheme) && port == 443)
                || ("http".equals(scheme) && port == 80);
        String path = serverUrl.getRawPath() == null ? "" : serverUrl.getRawPath();
        return scheme + "://" + host + (defaultPort ? "" : ":" + port) + path;
    }

    /**
     * Returns whether a host is this machine.
     *
     * @param url the URL whose host is checked
     * @return {@code true} if the host is a loopback name or address
     */
    static boolean isLoopback(URI url) {
        String host = String.valueOf(url.getHost()).toLowerCase(Locale.ROOT);
        return "localhost".equals(host) || "[::1]".equals(host) || "[0:0:0:0:0:0:0:1]".equals(host)
                || host.matches("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    }

    // The resource of the metadata may be the server URL itself or a URL above it, e.g. https://mcp.example.com for
    // https://mcp.example.com/mcp.
    private static boolean covers(String resource, String canonical) {
        String normalized;
        try {
            normalized = canonical(new URI(resource));
        } catch (URISyntaxException e) {
            return false;
        }
        if (normalized.equals(canonical)) {
            return true;
        }
        String prefix = normalized.endsWith("/") ? normalized : normalized + "/";
        return canonical.startsWith(prefix);
    }

    // RFC 8414 asks for identical issuers. A missing or extra slash at the end is accepted, as some servers differ in
    // just that, which does not let one server pass for another.
    private static boolean sameIssuer(String a, String b) {
        return stripSlash(a).equals(stripSlash(b));
    }

    private static String stripSlash(String text) {
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    private static boolean allowsHttp(URI serverUrl) {
        return "http".equalsIgnoreCase(serverUrl.getScheme());
    }

    private static URI checkUrl(String text, boolean allowHttp, String what) throws McpLoginException {
        URI url;
        try {
            url = new URI(text);
        } catch (URISyntaxException e) {
            throw new McpLoginException("The URL of the " + what + " is not valid: " + text);
        }
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if (url.getHost() == null || !("https".equals(scheme) || (allowHttp && "http".equals(scheme)))) {
            throw new McpLoginException("The URL of the " + what + " must use https: " + text);
        }
        return url;
    }

    private static URI withPath(URI url, String path) {
        return URI.create(url.getScheme() + "://" + url.getRawAuthority() + path);
    }

    private @Nullable JsonObject getJson(URI url) throws McpLoginException {
        Request request = httpClient.newRequest(url).method(HttpMethod.GET).followRedirects(false)
                .timeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                .headers(headers -> headers.put(HttpHeader.ACCEPT, "application/json"));
        ContentResponse response = send(request);
        if (response.getStatus() != 200) {
            logger.debug("No OAuth metadata at {}: HTTP {}", url, response.getStatus());
            return null;
        }
        JsonObject metadata = parse(response);
        if (metadata == null) {
            logger.debug("No valid OAuth metadata at {}", url);
        }
        return metadata;
    }

    private ContentResponse send(Request request) throws McpLoginException {
        try {
            return new CompletableResponseListener(request, MAX_RESPONSE_SIZE).send().get(TIMEOUT.toMillis() * 2,
                    TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpLoginException("Interrupted while contacting " + request.getHost() + ".", e);
        } catch (ExecutionException | TimeoutException e) {
            logger.debug("Request to {} failed", request.getURI(), e);
            throw new McpLoginException("Cannot reach " + request.getHost() + ".", e);
        }
    }

    private static @Nullable JsonObject parse(ContentResponse response) {
        try {
            JsonElement element = JsonParser.parseString(response.getContentAsString());
            return element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (JsonParseException e) {
            return null;
        }
    }

    private static String required(JsonObject object, String name) throws McpLoginException {
        String value = string(object, name);
        if (value == null) {
            throw new McpLoginException("The metadata of the authorization server has no " + name + ".");
        }
        return value;
    }

    private static @Nullable String string(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                ? blankToNull(element.getAsString())
                : null;
    }

    private static boolean bool(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean()
                && element.getAsBoolean();
    }

    private static List<String> strings(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray()) {
            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString() && !item.getAsString().isBlank()) {
                values.add(item.getAsString());
            }
        }
        return values;
    }

    private static JsonArray array(String... values) {
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }

    private static @Nullable String blankToNull(@Nullable String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
