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
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.client.oauth2.AccessTokenResponse;
import org.openhab.core.auth.client.oauth2.OAuthClientService;
import org.openhab.core.auth.client.oauth2.OAuthException;
import org.openhab.core.auth.client.oauth2.OAuthFactory;
import org.openhab.core.auth.client.oauth2.OAuthHttpException;
import org.openhab.core.auth.client.oauth2.OAuthResponseException;
import org.openhab.core.storage.Storage;
import org.openhab.io.mcpclient.internal.McpOAuthDiscovery.AuthorizationServer;
import org.openhab.io.mcpclient.internal.McpOAuthDiscovery.Challenge;
import org.openhab.io.mcpclient.internal.McpOAuthDiscovery.ProtectedResource;
import org.openhab.io.mcpclient.internal.McpOAuthDiscovery.Registration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link McpOAuth} logs in to MCP servers with OAuth and gives their connections the access tokens.
 * <p>
 * A login takes the client id the user entered for the server. Without one, it takes openHAB's client metadata
 * document on openHAB Cloud if the authorization server accepts such documents, names itself in its login answers
 * (RFC 9207) and has an https login address, and otherwise registers a client with the authorization server. A login
 * started with the client document returns to the start page of openHAB Cloud, which sends the browser back to the
 * address the user started from.
 * <p>
 * A client secret the user entered is only sent to the authorization server of its first login, until the user
 * enters the secret again.
 * <p>
 * The tokens are kept by the {@link OAuthFactory}, which stores them encrypted. Logins in progress are kept in memory
 * for {@link #LOGIN_TIMEOUT}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class McpOAuth {

    /**
     * What is stored for a server.
     *
     * @param resource the resource indicator the tokens were issued for, or {@code null} if the server has no tokens
     * @param registration the client registered for the server, or {@code null} if none was registered
     * @param registrationUnconfirmed whether a login with the registered client was started but did not finish
     * @param scope the scopes granted by the last login, or {@code null} if they are not known
     * @param clientSecretIssuer the issuer of the authorization server that the user logged in to with the client
     *            secret entered for the server, or {@code null} if there was no such login
     */
    record McpOAuthRecord(@Nullable String resource, @Nullable Registration registration,
            boolean registrationUnconfirmed, @Nullable String scope, @Nullable String clientSecretIssuer) {
    }

    /**
     * The result of a finished login.
     *
     * @param serverId the id of the server
     * @param serverUrl the URL the server had when the login started
     */
    record Login(String serverId, URI serverUrl) {
    }

    /**
     * Gives the access tokens of a server to its connection.
     */
    interface Tokens {

        /**
         * Returns the access token, refreshing it first if it has expired. May block.
         *
         * @return the access token
         * @throws McpLoginRequiredException if the server needs a new login
         * @throws IOException if the token cannot be refreshed at the moment
         */
        String accessToken() throws McpLoginRequiredException, IOException;

        /**
         * Refreshes the access token after the server refused it, unless another request has already done so. May
         * block.
         *
         * @param refusedToken the access token that the server refused
         * @return {@code true} if there is a new access token, {@code false} if the server needs a new login
         * @throws IOException if the token cannot be refreshed at the moment
         */
        boolean refreshAfterRefusal(String refusedToken) throws IOException;
    }

    static final Duration LOGIN_TIMEOUT = Duration.ofMinutes(10);
    static final int MAX_PENDING_LOGINS = 20;
    static final String CLIENT_DOCUMENT_PATH = "/mcp-client/openhab.json";
    static final String START_PATH = "/mcp-client/start";
    static final String RETURN_PATH = "/mcp-client/return";

    private static final String HANDLE_PREFIX = "mcp-client:";
    private static final String LOGIN_HANDLE_PREFIX = "mcp-client-login:";
    private static final String RESOURCE = "resource";
    // The errors that say that the tokens can no longer be used.
    private static final Set<String> REVOKED_ERRORS = Set.of("invalid_grant", "invalid_client", "unauthorized_client");
    // The empty error stands for an answer without an error code.
    private static final Set<String> TEMPORARY_ERRORS = Set.of("", "temporarily_unavailable", "server_error");
    private static final Duration UNKNOWN_LIFETIME = Duration.ofDays(36500);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final Logger logger = LoggerFactory.getLogger(McpOAuth.class);

    private final OAuthFactory oauthFactory;
    private final McpOAuthDiscovery discovery;
    private final Storage<McpOAuthRecord> records;
    private final Clock clock;

    // Guarded by this object.
    private final Map<String, PendingLogin> pendingLogins = new HashMap<>();
    // The client services this class added the resource field to, by server id. Guarded by this object.
    private final Map<String, TokenService> services = new HashMap<>();

    private volatile @Nullable String cloudUrl;

    /**
     * Creates the OAuth support.
     *
     * @param oauthFactory the factory that keeps the tokens
     * @param discovery the discovery of authorization servers
     * @param records the storage for what is kept per server
     * @param clock the clock for the expiry of logins
     */
    McpOAuth(OAuthFactory oauthFactory, McpOAuthDiscovery discovery, Storage<McpOAuthRecord> records, Clock clock) {
        this.oauthFactory = oauthFactory;
        this.discovery = discovery;
        this.records = records;
        this.clock = clock;
    }

    /**
     * Sets the address of openHAB Cloud, whose client metadata document is used to log in to servers that accept
     * one.
     *
     * @param cloudUrl the address, such as {@code https://mcp-client.myopenhab.org}, or {@code null} not to use a
     *            document
     */
    void setCloudUrl(@Nullable String cloudUrl) {
        this.cloudUrl = cloudUrl == null || cloudUrl.isBlank() ? null : cloudUrl.strip().replaceAll("/+$", "");
    }

    /**
     * Starts a login to a server.
     *
     * @param server the server
     * @param callbackUrl the address of the Main UI page that finishes the login
     * @param challenge the {@code WWW-Authenticate} header of a 401 or 403 response of the server, or {@code null} if
     *            there was none. If it asks for more permissions, the scopes of the last login are requested as well.
     * @return the URL to open in the browser
     * @throws McpLoginException if the login cannot be started; the message says why
     */
    String startLogin(McpServerConfig server, String callbackUrl, @Nullable String challenge) throws McpLoginException {
        if (server.token() != null) {
            throw new McpLoginException("The server uses an access token. Remove it to log in with OAuth.");
        }
        checkCallbackUrl(callbackUrl);
        Challenge parsedChallenge = Challenge.parse(challenge);
        ProtectedResource resource = discovery.protectedResource(server.url(), parsedChallenge);
        AuthorizationServer authorizationServer = discovery.authorizationServer(resource.authorizationServer(),
                server.url());
        String scope = parsedChallenge.scope() != null ? parsedChallenge.scope() : resource.scope();
        if (parsedChallenge.insufficientScope()) {
            // The server may only name the scopes that are missing.
            McpOAuthRecord record = records.get(server.id());
            scope = union(record == null ? null : record.scope(), scope);
        }
        Client client = client(server, authorizationServer, callbackUrl);

        String handle = LOGIN_HANDLE_PREFIX + server.id();
        String state = randomString();
        String authorizationUrl;
        // Under the lock, so that a login that finishes at the same time cannot remove the client service of this one.
        synchronized (this) {
            removePendingLogins(server.id());
            OAuthClientService service = oauthFactory.createOAuthClientService(handle,
                    authorizationServer.tokenEndpoint().toString(),
                    authorizationServer.authorizationEndpoint().toString(), client.clientId(), client.clientSecret(),
                    scope, client.basicAuth());
            service.addExtraAuthField(RESOURCE, resource.resource());
            try {
                authorizationUrl = service.getAuthorizationUrlWithPkce(client.redirectUri(), null, state,
                        Map.of(RESOURCE, resource.resource()));
            } catch (OAuthException e) {
                oauthFactory.deleteServiceAndAccessToken(handle);
                throw new McpLoginException("Cannot create the login URL: " + e.getMessage(), e);
            }
            Instant now = clock.instant();
            pendingLogins.entrySet().removeIf(entry -> {
                if (entry.getValue().expired(now)) {
                    oauthFactory.deleteServiceAndAccessToken(entry.getValue().handle());
                    return true;
                }
                return false;
            });
            if (pendingLogins.size() >= MAX_PENDING_LOGINS) {
                pendingLogins.values().stream().min(Comparator.comparing(PendingLogin::expires))
                        .ifPresent(oldest -> removePendingLogins(oldest.serverId()));
            }
            pendingLogins.put(state, new PendingLogin(server.id(), server.url(), authorizationServer.issuer(),
                    authorizationServer.issParameterSupported(), client, resource.resource(), scope,
                    authorizationServer.tokenEndpoint().toString(),
                    authorizationServer.authorizationEndpoint().toString(), handle, service, now.plus(LOGIN_TIMEOUT)));
        }
        logger.debug("Started a login to MCP server '{}' at {} with client {}", server.id(),
                authorizationServer.issuer(), client.clientId());
        String cloudUrl = this.cloudUrl;
        return client.relayed() && cloudUrl != null
                ? cloudUrl + START_PATH + "#authorize=" + encode(authorizationUrl) + "&return=" + encode(callbackUrl)
                : authorizationUrl;
    }

    /**
     * Returns the server that a login in progress is for.
     *
     * @param state the state of the login
     * @return the server id, or {@code null} if there is no such login
     */
    synchronized @Nullable String pendingServer(String state) {
        PendingLogin login = pendingLogins.get(state);
        return login == null ? null : login.serverId();
    }

    /**
     * Finishes a login with the parameters that the authorization server sent to the callback page.
     *
     * @param code the authorization code, or {@code null} if there is none
     * @param state the state
     * @param iss the issuer, or {@code null} if it was not sent
     * @param error the error code, or {@code null} if there was no error
     * @param errorDescription the error description, or {@code null} if there is none
     * @return the server that was logged in to
     * @throws McpLoginException if the login failed; the message says why
     */
    Login finishLogin(@Nullable String code, @Nullable String state, @Nullable String iss, @Nullable String error,
            @Nullable String errorDescription) throws McpLoginException {
        PendingLogin login;
        synchronized (this) {
            login = state == null ? null : pendingLogins.remove(state);
        }
        if (login == null) {
            throw new McpLoginException("This login is unknown or has expired. Start it again.");
        }
        try {
            if (login.expired(clock.instant())) {
                throw new McpLoginException("This login has expired. Start it again.");
            }
            if (error != null) {
                throw new McpLoginException("The login was not completed: "
                        + (errorDescription == null || errorDescription.isBlank() ? error : errorDescription));
            }
            // RFC 9207: the issuer tells logins to different authorization servers apart.
            if (iss != null ? !iss.equals(login.issuer()) : login.issRequired()) {
                throw new McpLoginException("The login answer did not come from the expected authorization server.");
            }
            if (code == null || code.isBlank()) {
                throw new McpLoginException("The login answer has no authorization code.");
            }
            AccessTokenResponse response;
            try {
                response = login.service().getAccessTokenResponseByAuthorizationCode(code,
                        login.client().redirectUri());
            } catch (OAuthResponseException e) {
                throw new McpLoginException("The authorization server refused the login: " + describe(e), e);
            } catch (OAuthException | IOException e) {
                throw new McpLoginException("Cannot get the tokens from the authorization server.", e);
            }
            String accessToken = response.getAccessToken();
            if (accessToken == null || accessToken.isBlank()) {
                throw new McpLoginException("The authorization server sent no access token.");
            }
            storeTokens(login, response);
            logger.debug("Logged in to MCP server '{}'", login.serverId());
            return new Login(login.serverId(), login.serverUrl());
        } finally {
            synchronized (this) {
                // A newer login of the server uses the same handle.
                if (pendingLogins.values().stream().noneMatch(pending -> pending.serverId().equals(login.serverId()))) {
                    oauthFactory.deleteServiceAndAccessToken(login.handle());
                }
            }
        }
    }

    /**
     * Returns whether there are tokens for a server.
     *
     * @param serverId the server id
     * @return {@code true} if the server has tokens
     */
    boolean isLoggedIn(String serverId) {
        return service(serverId) != null;
    }

    /**
     * Returns the access tokens of a server.
     *
     * @param serverId the server id
     * @return the tokens, or {@code null} if the server has none
     */
    @Nullable
    Tokens tokens(String serverId) {
        if (service(serverId) == null) {
            return null;
        }
        return new Tokens() {
            @Override
            public String accessToken() throws McpLoginRequiredException, IOException {
                return McpOAuth.this.accessToken(serverId, null);
            }

            @Override
            public boolean refreshAfterRefusal(String refusedToken) throws IOException {
                try {
                    return !refusedToken.equals(McpOAuth.this.accessToken(serverId, refusedToken));
                } catch (McpLoginRequiredException e) {
                    return false;
                }
            }
        };
    }

    // Refreshes the token if it has expired or is the refused one.
    private String accessToken(String serverId, @Nullable String refusedToken)
            throws McpLoginRequiredException, IOException {
        TokenService current = service(serverId);
        if (current == null) {
            throw new McpLoginRequiredException();
        }
        OAuthClientService service = current.service();
        // Requests that were refused at the same time wait here, so that only the first one refreshes the token.
        synchronized (current.lock()) {
            try {
                AccessTokenResponse response = service.getAccessTokenResponse();
                if (response != null && refusedToken != null && refusedToken.equals(response.getAccessToken())) {
                    response = service.refreshToken();
                }
                String token = response == null ? null : response.getAccessToken();
                if (response == null || token == null) {
                    throw new McpLoginRequiredException();
                }
                if (hasUnknownLifetime(response)) {
                    keepUntilRefused(response);
                    service.importAccessTokenResponse(response);
                } else if (response.getRefreshToken() == null && response.isExpired(Instant.now(), 0)) {
                    throw new McpLoginRequiredException();
                }
                return token;
            } catch (OAuthResponseException e) {
                logger.debug("The authorization server refused to refresh the token of MCP server '{}': {} {}",
                        serverId, e.getError(), e.getErrorDescription());
                if (REVOKED_ERRORS.contains(e.getError())) {
                    if (refused(serverId, current)) {
                        throw new McpLoginRequiredException();
                    }
                    throw loginChanged(serverId);
                } else if (TEMPORARY_ERRORS.contains(e.getError())) {
                    throw new IOException("The authorization server cannot refresh the access token at the moment.");
                }
                throw new McpLoginRequiredException();
            } catch (OAuthHttpException e) {
                logger.debug("Cannot refresh the token of MCP server '{}'", serverId, e);
                if (isRefusal(e.getStatusCode())) {
                    throw new McpLoginRequiredException();
                }
                throw new IOException(
                        "The authorization server did not refresh the access token (HTTP " + e.getStatusCode() + ").");
            } catch (OAuthException e) {
                logger.debug("Cannot use the tokens of MCP server '{}': {}", serverId, e.getMessage());
                if (service.isClosed()) {
                    throw loginChanged(serverId);
                }
                throw new McpLoginRequiredException();
            } catch (IOException e) {
                logger.debug("Cannot refresh the token of MCP server '{}'", serverId, e);
                // Without the cause, which would look as if the MCP server itself could not be reached.
                throw new IOException("Cannot reach the authorization server to refresh the access token.");
            } catch (RuntimeException e) {
                // The OAuth client fails this way when it is closed while it waits for the answer.
                if (service.isClosed()) {
                    throw loginChanged(serverId);
                }
                throw e;
            }
        }
    }

    // The failure of a request whose tokens were replaced or removed in the meantime.
    private IOException loginChanged(String serverId) throws McpLoginRequiredException {
        if (service(serverId) == null) {
            throw new McpLoginRequiredException();
        }
        return new IOException("The login to the server has changed.");
    }

    // Asking again does not help after these, unlike after a timeout, an overload or an unreadable error.
    private static boolean isRefusal(int statusCode) {
        return statusCode > 400 && statusCode < 500 && statusCode != 408 && statusCode != 425 && statusCode != 429;
    }

    private static boolean hasUnknownLifetime(AccessTokenResponse response) {
        return response.getExpiresIn() <= 0;
    }

    // The OAuth client treats a token without a lifetime as expired and would refresh it for every request.
    private static void keepUntilRefused(AccessTokenResponse response) {
        response.setExpiresIn(UNKNOWN_LIFETIME.toSeconds());
    }

    /**
     * Removes the tokens of a server. A client registered for it is kept for the next login.
     *
     * @param serverId the server id
     */
    synchronized void logout(String serverId) {
        services.remove(serverId);
        oauthFactory.deleteServiceAndAccessToken(HANDLE_PREFIX + serverId);
        McpOAuthRecord record = records.get(serverId);
        if (record != null) {
            records.put(serverId, new McpOAuthRecord(null, record.registration(), record.registrationUnconfirmed(),
                    null, record.clientSecretIssuer()));
        }
    }

    /**
     * Forgets which authorization server the client secret of a server was used with, so that the next login may
     * send the secret to the one the server names then.
     *
     * @param serverId the server id
     */
    synchronized void forgetClientSecretIssuer(String serverId) {
        McpOAuthRecord record = records.get(serverId);
        if (record != null && record.clientSecretIssuer() != null) {
            records.put(serverId, new McpOAuthRecord(record.resource(), record.registration(),
                    record.registrationUnconfirmed(), record.scope(), null));
        }
    }

    // Removes the tokens unless they belong to a newer login. The authorization server may have forgotten the
    // registered client as well, which the next login would only show on the server's own page. So the client is
    // registered again at the next login.
    private synchronized boolean refused(String serverId, TokenService refused) {
        if (!refused.equals(services.get(serverId))) {
            return false;
        }
        McpOAuthRecord record = records.get(serverId);
        logout(serverId);
        if (record != null) {
            records.put(serverId,
                    new McpOAuthRecord(null, record.registration(), true, record.scope(), record.clientSecretIssuer()));
        }
        return true;
    }

    /**
     * Removes everything kept for a server: its tokens, its registered client and its logins in progress.
     *
     * @param serverId the server id
     */
    void forget(String serverId) {
        synchronized (this) {
            removePendingLogins(serverId);
        }
        logout(serverId);
        records.remove(serverId);
    }

    /**
     * Closes the client services and drops the logins in progress. The tokens stay stored.
     */
    synchronized void dispose() {
        services.keySet().forEach(serverId -> oauthFactory.ungetOAuthService(HANDLE_PREFIX + serverId));
        services.clear();
        pendingLogins.values().stream().map(PendingLogin::handle).distinct()
                .forEach(oauthFactory::deleteServiceAndAccessToken);
        pendingLogins.clear();
    }

    // Callers hold the lock of this object.
    private void removePendingLogins(String serverId) {
        pendingLogins.values().removeIf(login -> login.serverId().equals(serverId));
        oauthFactory.deleteServiceAndAccessToken(LOGIN_HANDLE_PREFIX + serverId);
    }

    private Client client(McpServerConfig server, AuthorizationServer authorizationServer, String callbackUrl)
            throws McpLoginException {
        String clientId = server.clientId();
        if (clientId != null) {
            String secret = server.clientSecret();
            McpOAuthRecord record = records.get(server.id());
            String secretIssuer = record == null ? null : record.clientSecretIssuer();
            // The secret was given out by one authorization server and is of no use to another.
            if (secret != null && secretIssuer != null && !secretIssuer.equals(authorizationServer.issuer())) {
                throw new McpLoginException("The server now names the authorization server "
                        + authorizationServer.issuer() + ", but its client secret was used with " + secretIssuer
                        + ". Enter the client id and secret again to log in.");
            }
            return new Client(clientId, secret, callbackUrl, secret != null && authorizationServer.supportsBasicAuth(),
                    false, true);
        }
        String cloudUrl = this.cloudUrl;
        // The client document is the same for every server, so its logins are told apart by the issuer in the answer.
        // The start page of openHAB Cloud only opens https addresses.
        if (cloudUrl != null && authorizationServer.clientIdMetadataDocumentSupported()
                && authorizationServer.issParameterSupported()
                && "https".equalsIgnoreCase(authorizationServer.authorizationEndpoint().getScheme())) {
            return new Client(cloudUrl + CLIENT_DOCUMENT_PATH, null, cloudUrl + RETURN_PATH, false, true, false);
        }
        if (authorizationServer.registrationEndpoint() != null) {
            McpOAuthRecord record = records.get(server.id());
            Registration registration = record == null ? null : record.registration();
            // An authorization server that forgot the client shows its error without returning to openHAB. So a
            // client whose last login did not finish is registered again.
            if (record == null || registration == null || record.registrationUnconfirmed()
                    || !registration.issuer().equals(authorizationServer.issuer())
                    || !registration.redirectUri().equals(callbackUrl)) {
                registration = discovery.register(authorizationServer, callbackUrl);
                logger.debug("Registered client {} for MCP server '{}'", registration.clientId(), server.id());
            }
            records.put(server.id(), new McpOAuthRecord(record == null ? null : record.resource(), registration, true,
                    record == null ? null : record.scope(), record == null ? null : record.clientSecretIssuer()));
            return new Client(registration.clientId(), registration.clientSecret(), callbackUrl,
                    registration.basicAuth(), false, false);
        }
        throw new McpLoginException("The authorization server " + authorizationServer.issuer()
                + " needs a client id. Enter the client id that its provider gave you.");
    }

    private synchronized void storeTokens(PendingLogin login, AccessTokenResponse response) throws McpLoginException {
        String handle = HANDLE_PREFIX + login.serverId();
        services.remove(login.serverId());
        oauthFactory.deleteServiceAndAccessToken(handle);
        Client client = login.client();
        // Without a scope, as it would be sent with every refresh, although fewer scopes may have been granted.
        OAuthClientService service = oauthFactory.createOAuthClientService(handle, login.tokenEndpoint(),
                login.authorizationEndpoint(), client.clientId(), client.clientSecret(), null, client.basicAuth());
        if (hasUnknownLifetime(response)) {
            keepUntilRefused(response);
        }
        try {
            service.importAccessTokenResponse(response);
        } catch (OAuthException e) {
            oauthFactory.deleteServiceAndAccessToken(handle);
            throw new McpLoginException("Cannot store the tokens.", e);
        }
        // Closed here, so that service() prepares a fresh one with the resource field.
        oauthFactory.ungetOAuthService(handle);
        // The server only has to name the granted scopes if they differ from the requested ones.
        String grantedScope = response.getScope();
        McpOAuthRecord record = records.get(login.serverId());
        records.put(login.serverId(),
                new McpOAuthRecord(login.resource(), record == null ? null : record.registration(), false,
                        grantedScope == null || grantedScope.isBlank() ? login.scope() : grantedScope,
                        client.entered() && client.clientSecret() != null ? login.issuer()
                                : record == null ? null : record.clientSecretIssuer()));
    }

    private synchronized @Nullable TokenService service(String serverId) {
        TokenService current = services.get(serverId);
        if (current != null && !current.service().isClosed()) {
            return current;
        }
        McpOAuthRecord record = records.get(serverId);
        String resource = record == null ? null : record.resource();
        if (resource == null) {
            return null;
        }
        OAuthClientService service = oauthFactory.getOAuthClientService(HANDLE_PREFIX + serverId);
        if (service == null) {
            return null;
        }
        // The token endpoint must get the resource with every request, also when refreshing (RFC 8707).
        service.addExtraAuthField(RESOURCE, resource);
        current = new TokenService(service, new Object());
        services.put(serverId, current);
        return current;
    }

    private static void checkCallbackUrl(String callbackUrl) throws McpLoginException {
        try {
            URI url = new URI(callbackUrl);
            String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
            if (("http".equals(scheme) || "https".equals(scheme)) && url.getHost() != null
                    && url.getRawFragment() == null) {
                return;
            }
        } catch (URISyntaxException e) {
            // reported below
        }
        throw new McpLoginException("The callback URL must be an http or https URL without a fragment.");
    }

    private static String describe(OAuthResponseException e) {
        String description = e.getErrorDescription();
        return description.isBlank() ? e.getError() : description;
    }

    private static @Nullable String union(@Nullable String scopes, @Nullable String moreScopes) {
        Set<String> union = new LinkedHashSet<>();
        for (String text : new @Nullable String[] { scopes, moreScopes }) {
            if (text != null && !text.isBlank()) {
                union.addAll(List.of(text.strip().split("\\s+")));
            }
        }
        return union.isEmpty() ? null : String.join(" ", union);
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static String randomString() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * The client a login uses.
     *
     * @param clientId the client id
     * @param clientSecret the client secret, or {@code null} for a public client
     * @param redirectUri the redirect URI
     * @param basicAuth whether the client secret is sent in the {@code Authorization} header
     * @param relayed whether the login returns through the start page of openHAB Cloud
     * @param entered whether the user entered the client id
     */
    private record Client(String clientId, @Nullable String clientSecret, String redirectUri, boolean basicAuth,
            boolean relayed, boolean entered) {

        @Override
        public String toString() {
            return "Client[clientId=" + clientId + ", redirectUri=" + redirectUri + "]";
        }
    }

    /**
     * The client service with the tokens of a server.
     *
     * @param service the client service
     * @param lock the lock held while getting or refreshing a token, which may take long
     */
    private record TokenService(OAuthClientService service, Object lock) {
    }

    private record PendingLogin(String serverId, URI serverUrl, String issuer, boolean issRequired, Client client,
            String resource, @Nullable String scope, String tokenEndpoint, String authorizationEndpoint, String handle,
            OAuthClientService service, Instant expires) {

        boolean expired(Instant now) {
            return !now.isBefore(expires);
        }
    }
}
