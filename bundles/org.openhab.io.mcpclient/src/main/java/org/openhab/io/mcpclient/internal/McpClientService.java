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
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.core.auth.client.oauth2.OAuthFactory;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.common.registry.AbstractProvider;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.tool.Tool;
import org.openhab.core.tool.ToolAccess;
import org.openhab.core.tool.ToolGroup;
import org.openhab.core.tool.ToolGroupRegistry;
import org.openhab.core.tool.ToolProvider;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.spec.McpSchema;

/**
 * The {@link McpClientService} manages the MCP servers, connects to the enabled ones and provides their tools to the
 * {@link org.openhab.core.tool.ToolRegistry}. It also logs in to servers that need OAuth.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@Component(service = { ToolProvider.class, McpClientService.class }, immediate = true, //
        configurationPid = McpClientService.CONFIGURATION_PID, //
        property = Constants.SERVICE_PID + "=" + McpClientService.CONFIGURATION_PID)
@ConfigurableService(category = "io", label = "MCP Client", description_uri = McpClientService.CONFIG_URI)
public class McpClientService extends AbstractProvider<Tool> implements ToolProvider, McpServerConnection.Listener {

    /**
     * An MCP server with the state of its connection.
     *
     * @param config the configuration
     * @param access who may use its tools
     * @param status the status of the connection
     * @param statusMessage a short reason for the status, or {@code null}
     * @param toolCount the number of tools the server provides
     * @param loggedIn whether there are OAuth tokens for the server
     */
    public record ServerInfo(McpServerConfig config, ToolAccess access, McpServerStatus status,
            @Nullable String statusMessage, int toolCount, boolean loggedIn) {
    }

    /**
     * A change of an MCP server.
     *
     * @param url the URL of the server
     * @param enabled whether to connect to the server
     * @param access who may use its tools: {@code null} gives a new server the default access and keeps the one of an
     *            existing server unless the scheme, host or port of the URL changes
     * @param alwaysConfirm whether every call of its tools must be confirmed
     * @param clientId the OAuth client id, or {@code null} to find one
     * @param token the access token: {@code null} keeps the stored one unless the scheme, host or port of the URL
     *            changes, an empty string removes it
     * @param clientSecret the OAuth client secret: {@code null} keeps the stored one unless the scheme, host or port
     *            of the URL or the client id changes, an empty string removes it
     */
    public record ServerUpdate(String url, boolean enabled, @Nullable ToolAccess access, boolean alwaysConfirm,
            @Nullable String clientId, @Nullable String token, @Nullable String clientSecret) {

        @Override
        public String toString() {
            return "ServerUpdate[url=" + url + ", enabled=" + enabled + ", clientId=" + clientId + "]";
        }
    }

    public static final String CONFIGURATION_PID = "org.openhab.mcpclient";
    static final String CONFIG_URI = "io:mcpclient";
    static final String KEY_CLIENT_DOCUMENT = "clientDocument";
    static final String KEY_CLOUD_URL = "cloudUrl";
    static final String DEFAULT_CLOUD_URL = "https://mcp-client.myopenhab.org";
    static final String SERVER_STORAGE = "mcp_servers";
    static final String OAUTH_STORAGE = "mcp_oauth";

    private static final Pattern SERVER_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final String THREAD_POOL_NAME = "mcp-client";
    private static final Duration PING_INTERVAL = Duration.ofMinutes(1);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(5);
    private static final Duration REFRESH_INTERVAL = Duration.ofSeconds(5);

    private final Logger logger = LoggerFactory.getLogger(McpClientService.class);

    private final ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool(THREAD_POOL_NAME);
    private final ExecutorService httpExecutor = ThreadPoolManager.getPool(THREAD_POOL_NAME + "-http");
    private final Storage<McpServerConfig> servers;
    private final McpOAuth oauth;
    private final ToolGroupRegistry groupRegistry;
    private final McpToolGroupProvider groupProvider;
    private final Duration pingInterval;
    private final Duration retryDelay;
    private final Duration refreshInterval;

    // Guarded by this object.
    private final Map<String, McpServerConnection> connections = new HashMap<>();
    private final Map<String, McpTool> tools = new ConcurrentHashMap<>();
    private boolean active;

    @Activate
    public McpClientService(@Reference StorageService storageService, @Reference OAuthFactory oauthFactory,
            @Reference HttpClientFactory httpClientFactory, @Reference ToolGroupRegistry groupRegistry,
            @Reference McpToolGroupProvider groupProvider, Map<String, Object> config) {
        this(storageService, oauthFactory, httpClientFactory.getCommonHttpClient(), groupRegistry, groupProvider,
                Clock.systemUTC(), PING_INTERVAL, RETRY_DELAY, REFRESH_INTERVAL);
        activate(config);
    }

    McpClientService(StorageService storageService, OAuthFactory oauthFactory, HttpClient httpClient,
            ToolGroupRegistry groupRegistry, McpToolGroupProvider groupProvider, Clock clock, Duration pingInterval,
            Duration retryDelay, Duration refreshInterval) {
        ClassLoader classLoader = McpClientService.class.getClassLoader();
        this.servers = storageService.getStorage(SERVER_STORAGE, classLoader);
        this.oauth = new McpOAuth(oauthFactory, new McpOAuthDiscovery(httpClient),
                storageService.getStorage(OAUTH_STORAGE, classLoader), clock);
        this.groupRegistry = groupRegistry;
        this.groupProvider = groupProvider;
        this.pingInterval = pingInterval;
        this.retryDelay = retryDelay;
        this.refreshInterval = refreshInterval;
    }

    synchronized void activate(Map<String, Object> config) {
        active = true;
        modified(config);
        servers.getKeys().forEach(this::apply);
    }

    @Modified
    protected void modified(Map<String, Object> config) {
        boolean clientDocument = !"false".equalsIgnoreCase(String.valueOf(config.get(KEY_CLIENT_DOCUMENT)));
        Object cloudUrl = config.get(KEY_CLOUD_URL);
        oauth.setCloudUrl(!clientDocument ? null
                : cloudUrl == null || cloudUrl.toString().isBlank() ? DEFAULT_CLOUD_URL : cloudUrl.toString());
    }

    @Deactivate
    protected synchronized void deactivate() {
        active = false;
        connections.values().forEach(connection -> {
            connection.dispose();
            removeTools(connection.getId());
        });
        connections.clear();
        groupProvider.clear();
        oauth.dispose();
    }

    @Override
    public Collection<Tool> getAll() {
        return List.copyOf(tools.values());
    }

    /**
     * Returns all servers, sorted by id.
     *
     * @return the servers
     */
    public synchronized List<ServerInfo> getServers() {
        return servers.getValues().stream().filter(Objects::nonNull).map(this::info)
                .sorted(Comparator.comparing(info -> info.config().id())).toList();
    }

    /**
     * Returns a server.
     *
     * @param id the server id
     * @return the server, or {@code null} if there is none with this id
     */
    public synchronized @Nullable ServerInfo getServer(String id) {
        McpServerConfig config = servers.get(id);
        return config == null ? null : info(config);
    }

    /**
     * Adds or changes a server and connects to it if it is enabled. Changing the URL or the client id removes the
     * OAuth tokens of the server. The stored access token and client secret are only sent to the scheme, host and port
     * they were entered for, and the client secret only with its client id and to the authorization server of its
     * first login. Entering the client secret again lets the next login send it to another authorization server.
     * <p>
     * With another scheme, host or port, the server also goes back to the default access if the update has none. Nobody
     * can use its tools if that was the case before.
     *
     * @param id the server id
     * @param update the server settings
     * @return the server
     * @throws IllegalArgumentException if the id or the URL is not valid
     * @throws IllegalStateException if the access could not be stored; nothing is changed then
     */
    public synchronized ServerInfo putServer(String id, ServerUpdate update) {
        if (!SERVER_ID.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "The id may only contain letters, digits, _ and -, and at most 64 characters.");
        }
        // The access is stored in a configuration, and its keys are not case-sensitive.
        if (servers.getKeys().stream().anyMatch(key -> !key.equals(id) && key.equalsIgnoreCase(id))) {
            throw new IllegalArgumentException(
                    "There is already a server whose id only differs in upper and lower case.");
        }
        URI url = parseUrl(update.url());
        McpServerConfig old = servers.get(id);
        String clientId = blankToNull(update.clientId());
        boolean sameOrigin = old != null && origin(old.url()).equals(origin(url));
        String oldToken = old != null && sameOrigin ? old.token() : null;
        String oldClientSecret = old != null && sameOrigin && Objects.equals(old.clientId(), clientId)
                ? old.clientSecret()
                : null;
        McpServerConfig config = new McpServerConfig(id, url, update.enabled(), update.alwaysConfirm(),
                secret(update.token(), oldToken), clientId, secret(update.clientSecret(), oldClientSecret));
        if (old != null && !old.equals(config)) {
            // Closed before the access changes, as the new one is not meant for the old settings, and before the tokens
            // are removed, as closing still uses them.
            stop(id);
        }
        try {
            ToolGroup group = groupProvider.createGroup(id);
            ToolAccess access = update.access();
            if (access != null || old == null || (!sameOrigin && groupRegistry.getAccess(group) != ToolAccess.OFF)) {
                groupRegistry.setAccess(group, access);
            }
            if (old != null
                    && (!old.url().equals(config.url()) || !Objects.equals(old.clientId(), config.clientId()))) {
                oauth.forget(id);
            } else if (update.clientSecret() != null) {
                oauth.forgetClientSecretIssuer(id);
            }
            servers.put(id, config);
        } finally {
            // If the access could not be stored, this connects again with the old settings.
            apply(id);
        }
        return info(config);
    }

    /**
     * Removes a server and everything kept for it.
     *
     * @param id the server id
     * @return {@code true} if there was a server with this id
     * @throws IllegalStateException if the server is removed but its access could not be
     */
    public synchronized boolean removeServer(String id) {
        if (servers.remove(id) == null) {
            return false;
        }
        stop(id);
        groupProvider.remove(id);
        oauth.forget(id);
        groupRegistry.setAccess(groupProvider.createGroup(id), null);
        return true;
    }

    /**
     * Starts an OAuth login to a server.
     *
     * @param id the server id
     * @param callbackUrl the address of the Main UI page that finishes the login
     * @return the URL to open in the browser
     * @throws McpLoginException if the login cannot be started; the message says why
     */
    public String startLogin(String id, String callbackUrl) throws McpLoginException {
        McpServerConfig config;
        String challenge;
        synchronized (this) {
            config = servers.get(id);
            McpServerConnection connection = connections.get(id);
            challenge = connection == null ? null : connection.getChallenge();
        }
        if (config == null) {
            throw new McpLoginException("There is no MCP server with the id " + id + ".");
        }
        return oauth.startLogin(config, callbackUrl, challenge);
    }

    /**
     * Finishes an OAuth login and connects to the server again.
     *
     * @param code the authorization code, or {@code null} if there is none
     * @param state the state
     * @param iss the issuer, or {@code null} if it was not sent
     * @param error the error code, or {@code null} if there was no error
     * @param errorDescription the error description, or {@code null} if there is none
     * @return the server
     * @throws McpLoginException if the login failed; the message says why
     */
    public ServerInfo finishLogin(@Nullable String code, @Nullable String state, @Nullable String iss,
            @Nullable String error, @Nullable String errorDescription) throws McpLoginException {
        if (state != null && "invalid_scope".equals(error)) {
            forgetScopes(oauth.pendingServer(state));
        }
        McpOAuth.Login login = oauth.finishLogin(code, state, iss, error, errorDescription);
        synchronized (this) {
            McpServerConfig config = servers.get(login.serverId());
            if (config == null || !config.url().equals(login.serverUrl())) {
                oauth.logout(login.serverId());
                throw new McpLoginException("The server was changed or removed during the login.");
            }
            restart(login.serverId());
            return info(config);
        }
    }

    // The permissions a tool asked for cannot be granted, so the next login must not ask for them again.
    private synchronized void forgetScopes(@Nullable String id) {
        McpServerConnection connection = id == null ? null : connections.get(id);
        if (connection != null) {
            connection.forgetScopes();
        }
    }

    /**
     * Removes the OAuth tokens of a server.
     *
     * @param id the server id
     * @return the server, or {@code null} if there is none with this id
     */
    public synchronized @Nullable ServerInfo logout(String id) {
        McpServerConfig config = servers.get(id);
        if (config == null) {
            return null;
        }
        stop(id);
        oauth.logout(id);
        apply(id);
        return info(config);
    }

    // Listeners are notified while holding the lock, so that a late tool list cannot add tools of a removed server.
    @Override
    public synchronized void toolsListed(McpServerConnection connection, List<McpSchema.Tool> definitions) {
        if (!connection.equals(connections.get(connection.getId()))) {
            return;
        }
        Map<String, McpTool> newTools = new LinkedHashMap<>();
        for (McpSchema.Tool definition : definitions) {
            try {
                McpTool tool = new McpTool(connection, definition);
                newTools.put(tool.getUID(), tool);
            } catch (RuntimeException e) {
                logger.warn("Ignoring tool '{}' of MCP server '{}': {}", definition.name(), connection.getId(),
                        e.getMessage());
            }
        }
        toolsOf(connection.getId()).stream().filter(tool -> !newTools.containsKey(tool.getUID())).forEach(tool -> {
            tools.remove(tool.getUID());
            notifyListenersAboutRemovedElement(tool);
        });
        for (McpTool tool : newTools.values()) {
            McpTool oldTool = tools.get(tool.getUID());
            if (oldTool == null) {
                tools.put(tool.getUID(), tool);
                notifyListenersAboutAddedElement(tool);
            } else if (!oldTool.getDefinition().equals(tool.getDefinition())) {
                tools.put(tool.getUID(), tool);
                notifyListenersAboutUpdatedElement(oldTool, tool);
            }
        }
        logger.debug("MCP server '{}' provides {} tools", connection.getId(), newTools.size());
    }

    @Override
    public synchronized void disconnected(McpServerConnection connection) {
        if (connection.equals(connections.get(connection.getId()))) {
            removeTools(connection.getId());
        }
    }

    // Callers hold the lock of this object.
    private void apply(String id) {
        McpServerConfig config = active ? servers.get(id) : null;
        McpServerConnection connection = connections.get(id);
        if (connection != null && (config == null || !connection.getConfig().equals(config))) {
            stop(connection);
            connection = null;
        }
        if (config != null) {
            groupProvider.add(id);
        }
        if (connection == null && config != null && config.enabled()) {
            start(config);
        }
    }

    // Connects again with the current tokens. Callers hold the lock of this object.
    private void restart(String id) {
        stop(id);
        apply(id);
    }

    // Callers hold the lock of this object.
    private void stop(String id) {
        McpServerConnection connection = connections.get(id);
        if (connection != null) {
            stop(connection);
        }
    }

    // Callers hold the lock of this object.
    private void start(McpServerConfig config) {
        if (config.token() != null && sendsTokenUnencrypted(config.url())) {
            logger.warn("The access token of MCP server '{}' is sent unencrypted, as its URL uses http and a host "
                    + "other than this machine", config.id());
        }
        McpServerConnection connection = new McpServerConnection(config, oauth.tokens(config.id()), this, scheduler,
                httpExecutor, pingInterval, retryDelay, refreshInterval);
        connections.put(config.id(), connection);
        connection.start();
    }

    // Callers hold the lock of this object.
    private void stop(McpServerConnection connection) {
        connections.remove(connection.getId());
        connection.dispose();
        removeTools(connection.getId());
    }

    // Callers hold the lock of this object.
    private ServerInfo info(McpServerConfig config) {
        McpServerConnection connection = connections.get(config.id());
        McpServerConnection.Status status = !config.enabled() || connection == null
                ? new McpServerConnection.Status(McpServerStatus.DISABLED, null)
                : connection.getStatus();
        return new ServerInfo(config, groupRegistry.getAccess(groupProvider.createGroup(config.id())), status.status(),
                status.message(), toolsOf(config.id()).size(), oauth.isLoggedIn(config.id()));
    }

    private void removeTools(String serverId) {
        toolsOf(serverId).forEach(tool -> {
            tools.remove(tool.getUID());
            notifyListenersAboutRemovedElement(tool);
        });
    }

    private List<McpTool> toolsOf(String serverId) {
        return tools.values().stream().filter(tool -> tool.getServerId().equals(serverId)).toList();
    }

    private static URI parseUrl(String text) {
        try {
            URI url = new URI(text.strip());
            String scheme = url.getScheme();
            if (scheme != null && Set.of("http", "https").contains(scheme.toLowerCase(Locale.ROOT))
                    && url.getHost() != null && url.getRawFragment() == null) {
                return url;
            }
        } catch (URISyntaxException e) {
            // reported below
        }
        throw new IllegalArgumentException("The URL must be an http or https URL.");
    }

    private static String origin(URI url) {
        String scheme = url.getScheme().toLowerCase(Locale.ROOT);
        int port = url.getPort() != -1 ? url.getPort() : "https".equals(scheme) ? 443 : 80;
        return scheme + "://" + url.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }

    private static @Nullable String secret(@Nullable String update, @Nullable String old) {
        return update == null ? old : blankToNull(update);
    }

    private static @Nullable String blankToNull(@Nullable String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static boolean sendsTokenUnencrypted(URI url) {
        return "http".equalsIgnoreCase(url.getScheme()) && !McpOAuthDiscovery.isLoopback(url);
    }
}
