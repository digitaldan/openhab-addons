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
import java.net.ConnectException;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.OpenHAB;
import org.openhab.core.tool.ToolException;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.HttpRequestSnapshot;
import io.modelcontextprotocol.client.transport.McpHttpClientTransportAuthorizationException;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.InitializeResult;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.util.ToolNameValidator;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@link McpServerConnection} connects to an MCP server over Streamable HTTP and reports its tools to a
 * {@link Listener}. It lists the tools again when the server says they changed or when the client had to start a new
 * session, pings the server to find out when it is gone, and reconnects with an increasing delay. At most
 * {@value #MAX_TOOLS} tools are taken from a server. A server that keeps saying that its tools changed has them listed
 * only once per refresh interval.
 * <p>
 * It sends the access token of the configuration or, without one, the OAuth access token of the server. When the
 * server refuses an OAuth token, the token is refreshed and the request sent once more. A server that still refuses,
 * or that wants a token when there is none, needs a login: the connection then waits for one instead of reconnecting.
 * A tool call that the server forbids with 403 only fails that call.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class McpServerConnection {

    /**
     * The {@link Listener} interface is notified about the tools of an MCP server. Calls for one connection never
     * overlap.
     */
    interface Listener {

        /**
         * Called when the tools of the server have been listed. Tools with names that are not valid in MCP are left
         * out.
         *
         * @param connection the connection
         * @param tools the tools of the server
         */
        void toolsListed(McpServerConnection connection, List<McpSchema.Tool> tools);

        /**
         * Called when the connection to the server has been lost. The tools of the server cannot be called until they
         * are listed again.
         *
         * @param connection the connection
         */
        void disconnected(McpServerConnection connection);
    }

    /**
     * The status of the connection.
     *
     * @param status the status
     * @param message a short reason for {@link McpServerStatus#ERROR} and {@link McpServerStatus#LOGIN_REQUIRED}, or
     *            {@code null}
     */
    record Status(McpServerStatus status, @Nullable String message) {
    }

    /** The time the client waits for the answer to a request. */
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    /** The maximum number of tools taken from a server. */
    static final int MAX_TOOLS = 256;

    /** The maximum number of pages read when listing the tools of a server. */
    static final int MAX_TOOL_PAGES = 10;

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration INITIALIZATION_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(5);
    private static final String BEARER = "Bearer ";
    private static final int MAX_RESPONSE_SIZE = 2 * 1024 * 1024;
    private static final int MAX_LOGGED_NAME_LENGTH = 128;
    private static final int MAX_REASON_LENGTH = 200;
    private static final McpJsonMapper JSON_MAPPER = new JacksonMcpJsonMapper(JsonMapper.shared());
    private static final JsonSchemaValidator SCHEMA_VALIDATOR = new DefaultJsonSchemaValidator(JsonMapper.shared());
    private static final McpSchema.Implementation CLIENT_INFO = McpSchema.Implementation.builder("openHAB", version())
            .build();

    private final Logger logger = LoggerFactory.getLogger(McpServerConnection.class);

    private final McpServerConfig config;
    private final McpOAuth.@Nullable Tokens tokens;
    private final Listener listener;
    private final ScheduledExecutorService scheduler;
    private final Executor httpExecutor;
    private final Duration pingInterval;
    private final Duration retryDelay;
    private final Duration refreshInterval;

    // Connecting, listing tools and pinging hold this lock, so tool lists reach the listener in order.
    private final Object workLock = new Object();
    // Guarded by the work lock.
    private final Set<String> invalidToolNames = new HashSet<>();
    private boolean toolLimitLogged;

    private @Nullable McpSyncClient client;
    private @Nullable InitializeResult initializeResult;
    private @Nullable ScheduledFuture<?> job;
    private @Nullable ScheduledFuture<?> listJob;
    // Set from the time a change of the tools is reported until the refresh interval after its listing has ended.
    private @Nullable ScheduledFuture<?> refreshJob;
    // Whether the server reported a change that has not been listed yet.
    private boolean changePending;
    // Failed attempts since the tools were last listed.
    private int failures;
    private boolean listed;
    private boolean listingFailed;
    private boolean disposed;
    private volatile Status status = new Status(McpServerStatus.CONNECTING, null);
    // The WWW-Authenticate header for the next login.
    private volatile @Nullable String challenge;

    /**
     * Creates a connection. It connects once {@link #start()} is called.
     *
     * @param config the server configuration
     * @param tokens the OAuth tokens to send, or {@code null} to send the token of the configuration, if any
     * @param listener the listener for the tools of the server
     * @param scheduler the scheduler for connecting, listing tools and pinging, which may block
     * @param httpExecutor the executor of the HTTP client
     * @param pingInterval the time between pings
     * @param retryDelay the delay before the first retry, doubled after each failure
     * @param refreshInterval the minimum time between listing the tools because the server says they changed
     */
    McpServerConnection(McpServerConfig config, McpOAuth.@Nullable Tokens tokens, Listener listener,
            ScheduledExecutorService scheduler, Executor httpExecutor, Duration pingInterval, Duration retryDelay,
            Duration refreshInterval) {
        this.config = config;
        this.tokens = config.token() == null ? tokens : null;
        this.listener = listener;
        this.scheduler = scheduler;
        this.httpExecutor = httpExecutor;
        this.pingInterval = pingInterval;
        this.retryDelay = retryDelay;
        this.refreshInterval = refreshInterval;
    }

    /**
     * Returns the server id.
     *
     * @return the id
     */
    String getId() {
        return config.id();
    }

    /**
     * Returns the server configuration.
     *
     * @return the configuration
     */
    McpServerConfig getConfig() {
        return config;
    }

    /**
     * Returns the status of the connection.
     *
     * @return the status
     */
    Status getStatus() {
        return status;
    }

    /**
     * Returns the {@code WWW-Authenticate} header to log in with. This is the header of the last 401 or 403 response
     * that asked for more permissions or, without one, of the last 401 or 403 response.
     *
     * @return the header, or {@code null} if there was none
     */
    @Nullable
    String getChallenge() {
        return challenge;
    }

    /**
     * Forgets the permissions that the server asked for, so that the next login asks for the default ones.
     */
    synchronized void forgetScopes() {
        String resourceMetadata = McpOAuthDiscovery.Challenge.parse(challenge).resourceMetadata();
        challenge = resourceMetadata == null ? null : "Bearer resource_metadata=\"" + resourceMetadata + "\"";
    }

    /**
     * Starts connecting to the server in the background.
     */
    synchronized void start() {
        if (!disposed && job == null && client == null) {
            job = scheduler.schedule(this::connect, 0, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Closes the connection and stops all background work. The listener is not called afterwards, except by a call
     * that is already running.
     */
    void dispose() {
        McpSyncClient client;
        synchronized (this) {
            disposed = true;
            cancelJob(true);
            cancelListJob(true);
            cancelRefreshJob(true);
            client = this.client;
            this.client = null;
        }
        if (client != null) {
            client.close();
        }
    }

    /**
     * Calls a tool of the server.
     *
     * @param name the tool name
     * @param arguments the tool arguments
     * @return the result
     * @throws ToolException if the server is not connected, cannot be reached or returns a protocol error
     */
    CallToolResult callTool(String name, Map<String, Object> arguments) throws ToolException {
        McpSyncClient client = currentClient();
        if (client == null) {
            throw new ToolException("The MCP server '" + getId() + "' is not connected.");
        }
        try {
            return client.callTool(CallToolRequest.builder(name).arguments(arguments).build());
        } catch (McpError e) {
            String message = e.getMessage();
            throw new ToolException(message == null || message.isBlank() ? "The MCP server returned an error."
                    : McpTool.truncate(message), e);
        } catch (RuntimeException e) {
            logger.debug("Calling tool '{}' of MCP server '{}' failed", name, getId(), e);
            McpHttpClientTransportAuthorizationException refusal = refusal(e);
            if (refusal != null && refusal.getResponseInfo().statusCode() == 403) {
                throw new ToolException(forbiddenMessage(refusal), e);
            }
            if (authorizationStatus(e) != null) {
                // Handled like a lost connection, which must hold the work lock.
                scheduler.execute(() -> {
                    synchronized (workLock) {
                        lost(client, e);
                    }
                });
                throw new ToolException("The MCP server '" + getId() + "' refused the access.", e);
            }
            throw new ToolException("The MCP server '" + getId() + "' did not answer.", e);
        }
    }

    private String forbiddenMessage(McpHttpClientTransportAuthorizationException refusal) {
        if (!challenge(refusal).insufficientScope()) {
            return "The MCP server '" + getId() + "' does not allow this tool call.";
        } else if (config.token() != null) {
            return "The MCP server '" + getId() + "' needs an access token with more permissions for this tool.";
        }
        return "The MCP server '" + getId()
                + "' needs more permissions for this tool. Log in to it again to grant them.";
    }

    private synchronized @Nullable McpSyncClient currentClient() {
        return client;
    }

    private void connect() {
        synchronized (workLock) {
            synchronized (this) {
                if (disposed) {
                    return;
                }
            }
            McpSyncClient newClient = createClient();
            InitializeResult result;
            try {
                result = newClient.initialize();
            } catch (RuntimeException e) {
                newClient.close();
                failed(e, false);
                return;
            }
            boolean accepted;
            synchronized (this) {
                accepted = !disposed;
                if (accepted) {
                    client = newClient;
                    initializeResult = result;
                    listed = false;
                    listingFailed = false;
                    job = scheduler.scheduleWithFixedDelay(this::ping, pingInterval.toMillis(), pingInterval.toMillis(),
                            TimeUnit.MILLISECONDS);
                }
            }
            if (!accepted) {
                newClient.close();
                return;
            }
            logger.debug("Started a session with MCP server '{}'", getId());
            listTools(newClient);
        }
    }

    private void refreshTools() {
        synchronized (workLock) {
            McpSyncClient client = currentClient();
            if (client != null) {
                listTools(client);
            }
        }
    }

    /**
     * Called when the server says that its tools changed. The tools are listed right away, unless they were already
     * listed for a change within the refresh interval. They are then listed once when the interval ends.
     */
    synchronized void toolsChanged() {
        if (disposed) {
            return;
        }
        changePending = true;
        if (refreshJob == null) {
            refreshJob = scheduler.schedule(this::refreshChangedTools, 0, TimeUnit.MILLISECONDS);
        }
    }

    // Runs when a change is reported outside of the refresh interval, and whenever the interval ends.
    private void refreshChangedTools() {
        synchronized (workLock) {
            McpSyncClient client;
            synchronized (this) {
                client = this.client;
                if (client == null || !changePending) {
                    refreshJob = null;
                    changePending = false;
                    return;
                }
                changePending = false;
                // Only this task schedules the next one, so at most one waits for the lock while a listing takes long.
                refreshJob = scheduler.schedule(this::refreshChangedTools, refreshInterval.toMillis(),
                        TimeUnit.MILLISECONDS);
            }
            listTools(client);
        }
    }

    private void ping() {
        synchronized (workLock) {
            McpSyncClient client = currentClient();
            if (client == null) {
                return;
            }
            try {
                client.ping();
            } catch (McpError e) {
                // An error response shows that the server is still there.
                logger.debug("MCP server '{}' answered the ping with an error: {}", getId(), reason(e));
            } catch (RuntimeException e) {
                lost(client, e);
                return;
            }
            if (isNewSession(client)) {
                logger.debug("Listing the tools of MCP server '{}' again, as the client started a new session",
                        getId());
                listTools(client);
            }
        }
    }

    // The client starts a new session by itself when the server no longer knows the old one, e.g. after a restart.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private synchronized boolean isNewSession(McpSyncClient client) {
        @Nullable
        InitializeResult current = client.getCurrentInitializationResult();
        // Each session has its own result object, even if the server sends the same values again.
        if (current == null || current == initializeResult) {
            return false;
        }
        initializeResult = current;
        return true;
    }

    // Callers hold the work lock.
    private void listTools(McpSyncClient client) {
        List<McpSchema.Tool> tools;
        try {
            tools = fetchTools(client);
        } catch (McpError e) {
            // An error response shows that the server is still there, so the session is kept.
            retryListing(client, e);
            return;
        } catch (RuntimeException e) {
            lost(client, e);
            return;
        }
        boolean connected;
        synchronized (this) {
            if (disposed || !client.equals(this.client)) {
                return;
            }
            connected = !listed;
            listed = true;
            listingFailed = false;
            failures = 0;
            status = new Status(McpServerStatus.CONNECTED, null);
            cancelListJob(false);
        }
        if (connected) {
            logger.info("Connected to MCP server '{}'", getId());
        }
        listener.toolsListed(this, validTools(tools));
    }

    // Callers hold the work lock.
    private List<McpSchema.Tool> fetchTools(McpSyncClient client) {
        @Nullable
        ServerCapabilities capabilities = client.getServerCapabilities();
        if (capabilities != null && capabilities.tools() == null) {
            return List.of();
        }
        List<McpSchema.Tool> tools = new ArrayList<>();
        Set<String> cursors = new HashSet<>();
        @Nullable
        String cursor = McpSchema.FIRST_PAGE;
        for (int page = 1;; page++) {
            ListToolsResult result = client.listTools(cursor);
            tools.addAll(result.tools());
            if (tools.size() > MAX_TOOLS) {
                toolsCutOff("it lists more than " + MAX_TOOLS + " tools");
                return List.copyOf(tools.subList(0, MAX_TOOLS));
            }
            @Nullable
            String next = result.nextCursor();
            if (next == null || next.isEmpty()) {
                return tools;
            } else if (tools.size() == MAX_TOOLS) {
                toolsCutOff("it lists more than " + MAX_TOOLS + " tools");
                return tools;
            } else if (page == MAX_TOOL_PAGES) {
                toolsCutOff("it lists more than " + MAX_TOOL_PAGES + " pages of tools");
                return tools;
            } else if (!cursors.add(next)) {
                toolsCutOff("it sends the same page cursor twice");
                return tools;
            }
            cursor = next;
        }
    }

    // Callers hold the work lock.
    private void toolsCutOff(String reason) {
        if (toolLimitLogged) {
            logger.debug("Using only some tools of MCP server '{}', as {}", getId(), reason);
        } else {
            toolLimitLogged = true;
            logger.warn("Using only some tools of MCP server '{}', as {}", getId(), reason);
        }
    }

    // Callers hold the work lock.
    private List<McpSchema.Tool> validTools(List<McpSchema.Tool> tools) {
        List<McpSchema.Tool> valid = new ArrayList<>(tools.size());
        for (McpSchema.Tool tool : tools) {
            try {
                ToolNameValidator.validate(tool.name(), true);
                valid.add(tool);
            } catch (IllegalArgumentException e) {
                String name = tool.name().length() > MAX_LOGGED_NAME_LENGTH
                        ? tool.name().substring(0, MAX_LOGGED_NAME_LENGTH) + "..."
                        : tool.name();
                String message = "Ignoring tool '{}' of MCP server '{}', as its name must be 1 to 128 characters "
                        + "long and only contain letters, digits, _, - and .";
                if (invalidToolNames.size() < MAX_TOOLS && invalidToolNames.add(name)) {
                    logger.warn(message, name, getId());
                } else {
                    logger.debug(message, name, getId());
                }
            }
        }
        return valid;
    }

    // Callers hold the work lock.
    private void retryListing(McpSyncClient listClient, McpError e) {
        long delay;
        boolean firstFailure;
        synchronized (this) {
            if (disposed || !listClient.equals(client)) {
                return;
            }
            firstFailure = !listingFailed;
            listingFailed = true;
            status = new Status(McpServerStatus.ERROR, "Cannot list the tools: " + reason(e));
            delay = nextRetryDelay();
            // The caller may be the list job itself, which must not interrupt its own thread.
            cancelListJob(false);
            listJob = scheduler.schedule(this::refreshTools, delay, TimeUnit.MILLISECONDS);
        }
        if (firstFailure) {
            logger.info("Cannot list the tools of MCP server '{}': {}", getId(), reason(e));
        }
        logger.debug("Listing the tools of MCP server '{}' again in {} ms", getId(), delay, e);
    }

    // Callers hold the work lock.
    private void lost(McpSyncClient lostClient, Exception e) {
        boolean wasConnected;
        synchronized (this) {
            if (disposed || !lostClient.equals(client)) {
                return;
            }
            client = null;
            initializeResult = null;
            wasConnected = listed;
            listed = false;
            // The caller may be the ping or list job itself, which must not interrupt its own thread.
            cancelJob(false);
            cancelListJob(false);
            cancelRefreshJob(false);
        }
        // Closing sends a request to end the session, which the SDK logs as a warning when the server is down.
        if (!isConnectFailure(e)) {
            lostClient.close();
        }
        listener.disconnected(this);
        failed(e, wasConnected);
    }

    // A server that needs a login is not tried again, as only a login can change its answer.
    private void failed(Exception e, boolean wasConnected) {
        Status authorization = authorizationStatus(e);
        if (authorization != null && authorization.status() == McpServerStatus.LOGIN_REQUIRED) {
            synchronized (this) {
                if (disposed) {
                    return;
                }
                status = authorization;
            }
            logger.info("MCP server '{}' needs a login: {}", getId(), authorization.message());
            logger.debug("MCP server '{}' refused the access", getId(), e);
            return;
        }
        String reason = authorization == null ? reason(e) : String.valueOf(authorization.message());
        long delay;
        boolean firstFailure;
        synchronized (this) {
            if (disposed) {
                return;
            }
            firstFailure = failures == 0;
            status = new Status(McpServerStatus.ERROR,
                    (wasConnected ? "Lost the connection: " : "Cannot connect: ") + reason);
            delay = nextRetryDelay();
            job = scheduler.schedule(this::connect, delay, TimeUnit.MILLISECONDS);
        }
        if (wasConnected) {
            logger.info("Lost the connection to MCP server '{}': {}", getId(), reason);
        } else if (firstFailure) {
            logger.info("Cannot connect to MCP server '{}': {}", getId(), reason);
        }
        logger.debug("Reconnecting to MCP server '{}' in {} ms", getId(), delay, e);
    }

    /**
     * Returns the status for a failure caused by the authorization.
     *
     * @param e the failure
     * @return the status, or {@code null} if the failure has another cause
     */
    private @Nullable Status authorizationStatus(Throwable e) {
        @Nullable
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof McpLoginRequiredException) {
                return new Status(McpServerStatus.LOGIN_REQUIRED, "Log in to use the server.");
            }
            if (cause instanceof McpHttpClientTransportAuthorizationException refusal) {
                int code = refusal.getResponseInfo().statusCode();
                if (config.token() != null) {
                    return new Status(McpServerStatus.ERROR, "The server refused the access token (HTTP " + code
                            + "). Check the token, or remove it to log in with OAuth.");
                } else if (code == 401) {
                    return new Status(McpServerStatus.LOGIN_REQUIRED, "Log in to use the server.");
                } else if (challenge(refusal).insufficientScope()) {
                    return new Status(McpServerStatus.LOGIN_REQUIRED,
                            "The server needs more permissions. Log in again to grant them.");
                }
                return new Status(McpServerStatus.ERROR, "The server refused the access (HTTP " + code + ").");
            }
            cause = cause.getCause();
        }
        return null;
    }

    private static @Nullable McpHttpClientTransportAuthorizationException refusal(Throwable e) {
        @Nullable
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof McpHttpClientTransportAuthorizationException refusal) {
                return refusal;
            }
            cause = cause.getCause();
        }
        return null;
    }

    // Read from the failure itself, as other requests may have been refused in the meantime.
    private static McpOAuthDiscovery.Challenge challenge(McpHttpClientTransportAuthorizationException refusal) {
        return McpOAuthDiscovery.Challenge.parse(challengeHeader(refusal.getResponseInfo()));
    }

    private static @Nullable String challengeHeader(HttpResponse.ResponseInfo response) {
        return response.headers().firstValue("WWW-Authenticate").orElse(null);
    }

    // Called by the transport on a 401 or 403 response; returns whether to send the request again.
    private boolean authorizationError(HttpRequestSnapshot request, HttpResponse.ResponseInfo response)
            throws IOException {
        keepChallenge(challengeHeader(response));
        McpOAuth.Tokens tokens = this.tokens;
        @Nullable
        String authorization = request.headers().firstValue("Authorization").orElse(null);
        return response.statusCode() == 401 && tokens != null && authorization != null
                && authorization.startsWith(BEARER)
                && tokens.refreshAfterRefusal(authorization.substring(BEARER.length()));
    }

    // A later refusal, e.g. of an expired token, must not hide which permissions are missing.
    private synchronized void keepChallenge(@Nullable String header) {
        if (header != null && (McpOAuthDiscovery.Challenge.parse(header).insufficientScope()
                || !McpOAuthDiscovery.Challenge.parse(challenge).insufficientScope())) {
            challenge = header;
        }
    }

    // Callers hold the lock of this object.
    private long nextRetryDelay() {
        long delay = Math.min(retryDelay.toMillis() << Math.min(failures, 16), MAX_RETRY_DELAY.toMillis());
        failures++;
        return delay;
    }

    private void cancelJob(boolean interrupt) {
        ScheduledFuture<?> job = this.job;
        if (job != null) {
            job.cancel(interrupt);
            this.job = null;
        }
    }

    private void cancelListJob(boolean interrupt) {
        ScheduledFuture<?> listJob = this.listJob;
        if (listJob != null) {
            listJob.cancel(interrupt);
            this.listJob = null;
        }
    }

    private void cancelRefreshJob(boolean interrupt) {
        ScheduledFuture<?> refreshJob = this.refreshJob;
        if (refreshJob != null) {
            refreshJob.cancel(interrupt);
            this.refreshJob = null;
        }
        changePending = false;
    }

    private McpSyncClient createClient() {
        String url = config.url().toString();
        HttpClientStreamableHttpTransport.Builder transport = HttpClientStreamableHttpTransport.builder(url)
                .endpoint(url).jsonMapper(JSON_MAPPER).connectTimeout(CONNECT_TIMEOUT)
                .maxResponseSize(MAX_RESPONSE_SIZE).customizeClient(builder -> builder.executor(httpExecutor));
        String token = config.token();
        McpOAuth.Tokens tokens = this.tokens;
        if (token != null) {
            transport.addHttpRequestCustomizer(
                    (request, method, uri, body, context) -> request.header("Authorization", BEARER + token));
        } else if (tokens != null) {
            // Getting the token may refresh it, which blocks.
            transport.addAsyncHttpRequestCustomizer((request, method, uri, body, context) -> Mono
                    .fromCallable(() -> request.header("Authorization", BEARER + tokens.accessToken()))
                    .subscribeOn(Schedulers.boundedElastic()));
        }
        // The streams stay open until the request that ends the session has been answered or has failed.
        transport.addHttpRequestCustomizer((request, method, uri, body, context) -> {
            if ("DELETE".equals(method)) {
                request.timeout(CLOSE_TIMEOUT);
            }
        });
        // Refreshing the token blocks. Its failure becomes the failure of the refused request.
        transport.authorizationErrorHandler((request, response, context) -> Mono
                .fromCallable(() -> authorizationError(request, response)).subscribeOn(Schedulers.boundedElastic()));
        return McpClient.sync(new ToolsChangedTransport(transport.build(), this::toolsChanged)).clientInfo(CLIENT_INFO)
                .initializationTimeout(INITIALIZATION_TIMEOUT).requestTimeout(REQUEST_TIMEOUT)
                .jsonSchemaValidator(SCHEMA_VALIDATOR).build();
    }

    private static String version() {
        // Unit tests run outside of OSGi, where OpenHAB.getVersion() fails.
        return FrameworkUtil.getBundle(OpenHAB.class) == null ? "unknown" : OpenHAB.getVersion();
    }

    private static boolean isConnectFailure(Throwable e) {
        @Nullable
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof ConnectException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static String reason(Throwable e) {
        String reason = e.getClass().getSimpleName();
        @Nullable
        Throwable cause = e;
        while (cause != null) {
            String message = cause.getMessage();
            if (message != null && !message.isBlank()) {
                reason = message;
            }
            cause = cause.getCause();
        }
        // The SDK puts whole response bodies into its messages; the status needs a short reason.
        reason = reason.strip().replaceAll("\\s+", " ");
        return reason.length() > MAX_REASON_LENGTH ? reason.substring(0, MAX_REASON_LENGTH) + "..." : reason;
    }
}
