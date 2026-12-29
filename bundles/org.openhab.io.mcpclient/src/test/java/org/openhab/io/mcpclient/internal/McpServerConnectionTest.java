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
import static org.openhab.io.mcpclient.internal.FakeMcpServer.*;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.openhab.core.test.java.JavaTest;
import org.openhab.core.tool.ToolException;

import io.modelcontextprotocol.spec.McpSchema;

/**
 * Tests for {@link McpServerConnection} against a {@link FakeMcpServer}. Scheduled work is run by the tests, so
 * they can check the retry delays without waiting for them.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@Timeout(30)
public class McpServerConnectionTest extends JavaTest {

    private static final long RETRY_DELAY = 1000;
    private static final long REFRESH_INTERVAL = 5000;

    private record Task(Runnable runnable, long delay, boolean repeated, AtomicBoolean cancelled) {
    }

    private final FakeMcpServer server = new FakeMcpServer();
    private final ExecutorService httpExecutor = Executors.newCachedThreadPool();
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final McpServerConnection.Listener listener = mock(McpServerConnection.Listener.class);
    private final List<Task> tasks = new CopyOnWriteArrayList<>();
    private @Nullable McpServerConnection connection;

    @BeforeEach
    public void setUp() throws Exception {
        server.start();
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> schedule(invocation.getArgument(0), invocation.<Long> getArgument(1), false));
        when(scheduler.scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> schedule(invocation.getArgument(0), invocation.<Long> getArgument(2), true));
        doAnswer(invocation -> schedule(invocation.getArgument(0), 0, false)).when(scheduler)
                .execute(any(Runnable.class));
    }

    @AfterEach
    public void tearDown() throws Exception {
        McpServerConnection connection = this.connection;
        if (connection != null) {
            connection.dispose();
        }
        server.stop();
        httpExecutor.shutdownNow();
    }

    @Test
    public void retryDelayGrowsWhileTheServerIsDown() {
        server.setDown(true);
        connect();

        List<Long> delays = IntStream.range(0, 12).mapToObj(i -> runNext()).toList();

        assertEquals(
                List.of(0L, 1000L, 2000L, 4000L, 8000L, 16000L, 32000L, 64000L, 128000L, 256000L, 300000L, 300000L),
                delays);
        verify(listener, never()).toolsListed(any(), any());
    }

    @Test
    public void retryDelayIsResetOnlyOnceTheToolsAreListed() {
        server.setToolsList(cursor -> new HttpStatus(500));
        connect();

        assertEquals(List.of(0L, 1000L, 2000L), List.of(runNext(), runNext(), runNext()));
        verify(listener, times(3)).disconnected(any());
        verify(listener, never()).toolsListed(any(), any());

        server.setToolsList(cursor -> page(List.of(tool("echo")), null));
        assertEquals(4000L, runNext());
        assertEquals(List.of("echo"), lastListedNames());

        server.setPing(() -> new HttpStatus(500));
        ping();
        assertEquals(RETRY_DELAY, nextTask().delay());
    }

    @Test
    public void keepsTheSessionWhenTheToolListIsAnError() {
        server.setToolsList(cursor -> new RpcError(-32603, "Internal error"));
        connect();

        assertEquals(List.of(0L, 1000L, 2000L), List.of(runNext(), runNext(), runNext()));
        server.setToolsList(cursor -> page(List.of(tool("echo")), null));
        assertEquals(4000L, runNext());

        assertEquals(List.of("echo"), lastListedNames());
        verify(listener, never()).disconnected(any());
        assertEquals(1, server.count("initialize"));
        assertFalse(hasPendingTask());
    }

    @Test
    public void pingErrorDoesNotReconnect() {
        connect();
        runNext();
        server.setPing(() -> new RpcError(-32601, "Method not found"));

        ping();
        ping();

        assertEquals(2, server.count("ping"));
        assertEquals(1, server.count("initialize"));
        verify(listener, never()).disconnected(any());
        verify(listener, times(1)).toolsListed(any(), any());
        assertFalse(hasPendingTask());
    }

    @Test
    public void lostServerIsReconnected() {
        connect();
        runNext();
        server.setDown(true);

        ping();

        verify(listener).disconnected(any());
        assertEquals(RETRY_DELAY, nextTask().delay());
    }

    @Test
    public void listsAllPages() {
        server.setToolsList(cursor -> cursor == null ? page(List.of(tool("a")), "2")
                : "2".equals(cursor) ? page(List.of(tool("b")), "3") : page(List.of(tool("c")), null));
        connect();

        runNext();

        assertEquals(List.of("a", "b", "c"), lastListedNames());
        assertEquals(3, server.count("tools/list"));
    }

    @Test
    public void stopsListingAfterTheMaximumNumberOfPages() {
        server.setToolsList(cursor -> {
            int page = cursor == null ? 1 : Integer.parseInt(cursor);
            return page(List.of(tool("tool" + page)), String.valueOf(page + 1));
        });
        connect();

        runNext();

        assertEquals(McpServerConnection.MAX_TOOL_PAGES, lastListedNames().size());
        assertEquals(McpServerConnection.MAX_TOOL_PAGES, server.count("tools/list"));
    }

    @Test
    public void stopsListingAtTheMaximumNumberOfTools() {
        server.setToolsList(cursor -> {
            int page = cursor == null ? 1 : Integer.parseInt(cursor);
            return page(tools("page" + page + "_", 100), String.valueOf(page + 1));
        });
        connect();

        runNext();

        List<String> names = lastListedNames();
        assertEquals(McpServerConnection.MAX_TOOLS, names.size());
        assertEquals("page1_0", names.getFirst());
        assertEquals("page3_55", names.getLast());
        assertEquals(3, server.count("tools/list"));
    }

    @Test
    public void doesNotRequestAnotherPageOnceTheMaximumNumberOfToolsIsReached() {
        server.setToolsList(cursor -> {
            int page = cursor == null ? 1 : Integer.parseInt(cursor);
            return page(tools("page" + page + "_", McpServerConnection.MAX_TOOLS / 2), String.valueOf(page + 1));
        });
        connect();

        runNext();

        assertEquals(McpServerConnection.MAX_TOOLS, lastListedNames().size());
        assertEquals(2, server.count("tools/list"));
    }

    @Test
    public void stopsListingWhenACursorRepeats() {
        server.setToolsList(cursor -> page(List.of(tool(cursor == null ? "a" : "b")), "same"));
        connect();

        runNext();

        assertEquals(List.of("a", "b"), lastListedNames());
        assertEquals(2, server.count("tools/list"));
    }

    @Test
    public void stopsListingOnAnEmptyCursor() {
        server.setToolsList(cursor -> page(List.of(tool("a")), ""));
        connect();

        runNext();

        assertEquals(List.of("a"), lastListedNames());
        assertEquals(1, server.count("tools/list"));
    }

    @Test
    public void skipsToolsWithInvalidNames() {
        server.setToolsList(cursor -> page(List.of(tool("ok"), tool(""), tool(" "), tool("bad name"),
                tool("x".repeat(129)), tool("y".repeat(128)), tool("a.b-c_1")), null));
        connect();

        runNext();

        assertEquals(List.of("ok", "y".repeat(128), "a.b-c_1"), lastListedNames());
    }

    @Test
    public void listsTheToolsAgainWhenTheClientStartsANewSession() {
        McpServerConnection connection = connect();
        runNext();
        server.setToolsList(cursor -> page(List.of(tool("echo"), tool("added")), null));

        // The server forgets the session, e.g. after a restart, and a tool call makes the client start a new one.
        server.forgetSession();
        assertThrows(ToolException.class, () -> connection.callTool("echo", Map.of()));
        ping();

        assertEquals(2, server.count("initialize"));
        assertEquals(List.of("echo", "added"), lastListedNames());
        verify(listener, never()).disconnected(any());

        ping();
        assertEquals(2, server.count("tools/list"));
    }

    @Test
    public void limitsTheToolsAfterTheServerChangedThem() throws Exception {
        server.enableStream();
        connect();
        runNext();
        assertTrue(server.awaitStreamOpened());
        server.setToolsList(cursor -> {
            int page = cursor == null ? 1 : Integer.parseInt(cursor);
            return page(List.of(tool("tool" + page)), String.valueOf(page + 1));
        });

        server.sendNotification("notifications/tools/list_changed");
        waitForAssert(() -> assertTrue(hasPendingTask()));
        assertEquals(1, server.count("tools/list"));
        runNext();

        assertEquals(McpServerConnection.MAX_TOOL_PAGES, lastListedNames().size());
        assertEquals(1 + McpServerConnection.MAX_TOOL_PAGES, server.count("tools/list"));
        assertEquals(REFRESH_INTERVAL, runNext());
        assertEquals(1 + McpServerConnection.MAX_TOOL_PAGES, server.count("tools/list"));
        assertFalse(hasPendingTask());
    }

    @Test
    public void listsChangedToolsOnlyOncePerRefreshInterval() {
        McpServerConnection connection = connect();
        runNext();

        connection.toolsChanged();
        connection.toolsChanged();
        assertEquals(1, pendingTasks());
        assertEquals(0, runNext());
        assertEquals(2, server.count("tools/list"));

        // The changes reported during the interval are listed once, when it ends.
        server.setToolsList(cursor -> page(List.of(tool("echo"), tool("added")), null));
        IntStream.range(0, 100).forEach(i -> connection.toolsChanged());
        assertEquals(1, pendingTasks());
        assertEquals(2, server.count("tools/list"));
        assertEquals(REFRESH_INTERVAL, runNext());
        assertEquals(3, server.count("tools/list"));
        assertEquals(List.of("echo", "added"), lastListedNames());

        // Without a change, the end of the interval lists nothing, and the next change is listed right away.
        assertEquals(REFRESH_INTERVAL, runNext());
        assertEquals(3, server.count("tools/list"));
        assertFalse(hasPendingTask());
        connection.toolsChanged();
        assertEquals(0, runNext());
        assertEquals(4, server.count("tools/list"));
    }

    @Test
    public void lostConnectionDropsAReportedChange() {
        McpServerConnection connection = connect();
        runNext();
        connection.toolsChanged();
        runNext();
        connection.toolsChanged();
        Task intervalEnd = nextTask();
        server.setDown(true);

        ping();

        assertTrue(intervalEnd.cancelled().get());
        assertEquals(1, pendingTasks());
        assertEquals(RETRY_DELAY, nextTask().delay());

        // The new session lists the tools itself and starts without an interval.
        server.setDown(false);
        runNext();
        long listings = server.count("tools/list");
        intervalEnd.runnable().run();
        assertEquals(listings, server.count("tools/list"));
        assertFalse(hasPendingTask());
        connection.toolsChanged();
        assertEquals(0, runNext());
        assertEquals(listings + 1, server.count("tools/list"));
    }

    @Test
    public void truncatesTheErrorOfAToolCall() {
        String limit = "e".repeat(McpTool.MAX_RESULT_LENGTH);
        server.setToolCall(name -> new RpcError(-32000, "long".equals(name) ? limit + "more" : limit));
        McpServerConnection connection = connect();
        runNext();

        ToolException exact = assertThrows(ToolException.class, () -> connection.callTool("exact", Map.of()));
        ToolException tooLong = assertThrows(ToolException.class, () -> connection.callTool("long", Map.of()));

        assertEquals(limit, exact.getMessage());
        assertEquals(limit + "\n[truncated]", tooLong.getMessage());
    }

    @Test
    public void forbiddenToolCallFailsOnlyThatCall() {
        String challenge = "Bearer error=\"insufficient_scope\", scope=\"write\"";
        server.setToolCall(name -> switch (name) {
            case "write" -> new HttpStatus(403, challenge);
            case "other" -> new HttpStatus(403, "Bearer error=\"access_denied\"");
            default -> Map.of("content", List.of(Map.of("type", "text", "text", "hello")));
        });
        McpServerConnection connection = connect();
        runNext();

        ToolException write = assertThrows(ToolException.class, () -> connection.callTool("write", Map.of()));
        ToolException other = assertThrows(ToolException.class, () -> connection.callTool("other", Map.of()));

        assertTrue(Objects.requireNonNull(write.getMessage()).contains("needs more permissions"));
        assertTrue(Objects.requireNonNull(other.getMessage()).contains("does not allow"));
        assertEquals(challenge, connection.getChallenge());
        assertDoesNotThrow(() -> connection.callTool("echo", Map.of()));
        assertFalse(hasPendingTask());
        verify(listener, never()).disconnected(any());
        assertEquals(McpServerStatus.CONNECTED, connection.getStatus().status());
        assertEquals(1, server.count("initialize"));
    }

    @Test
    public void unauthorizedToolCallNeedsALogin() {
        server.setToolCall(name -> new HttpStatus(401, "Bearer scope=\"tools\""));
        McpServerConnection connection = connect();
        runNext();

        assertThrows(ToolException.class, () -> connection.callTool("echo", Map.of()));
        runNext();

        verify(listener).disconnected(any());
        assertEquals(McpServerStatus.LOGIN_REQUIRED, connection.getStatus().status());
        assertFalse(hasPendingTask());
    }

    @Test
    public void closesTheStreamWhenTheServerDoesNotEndTheSession() throws Exception {
        server.enableStream();
        server.ignoreDelete();
        McpServerConnection connection = connect();
        runNext();
        assertTrue(server.awaitStreamOpened());

        connection.dispose();

        assertTrue(server.awaitStreamClosed());
    }

    @Test
    public void disposeStopsAllWork() {
        McpServerConnection connection = connect();
        runNext();

        connection.dispose();

        assertTrue(tasks.stream().allMatch(task -> task.cancelled().get()));
        assertThrows(ToolException.class, () -> connection.callTool("echo", Map.of()));
    }

    @Test
    public void disposeDropsAReportedChange() {
        McpServerConnection connection = connect();
        runNext();
        connection.toolsChanged();
        runNext();
        connection.toolsChanged();
        Task intervalEnd = nextTask();

        connection.dispose();

        assertTrue(tasks.stream().allMatch(task -> task.cancelled().get()));
        int scheduled = tasks.size();
        intervalEnd.runnable().run();
        connection.toolsChanged();
        assertEquals(scheduled, tasks.size());
        assertEquals(2, server.count("tools/list"));
        verify(listener, times(2)).toolsListed(any(), any());
    }

    private McpServerConnection connect() {
        McpServerConfig config = new McpServerConfig("test", URI.create(server.url()), true, false, false, null, null,
                null);
        McpServerConnection connection = new McpServerConnection(config, null, listener, scheduler, httpExecutor,
                Duration.ofMinutes(1), Duration.ofMillis(RETRY_DELAY), Duration.ofMillis(REFRESH_INTERVAL));
        this.connection = connection;
        connection.start();
        return connection;
    }

    private ScheduledFuture<?> schedule(Runnable runnable, long delay, boolean repeated) {
        Task task = new Task(runnable, delay, repeated, new AtomicBoolean());
        tasks.add(task);
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        when(future.cancel(anyBoolean())).thenAnswer(invocation -> {
            task.cancelled().set(true);
            return true;
        });
        return future;
    }

    private boolean hasPendingTask() {
        return pendingTasks() > 0;
    }

    private long pendingTasks() {
        return tasks.stream().filter(task -> !task.repeated() && !task.cancelled().get()).count();
    }

    private Task nextTask() {
        return tasks.stream().filter(task -> !task.repeated() && !task.cancelled().get()).findFirst().orElseThrow();
    }

    // Runs the next one-off task, e.g. a connection attempt, and returns the delay it was scheduled with.
    private long runNext() {
        Task task = nextTask();
        tasks.remove(task);
        task.runnable().run();
        return task.delay();
    }

    private void ping() {
        tasks.stream().filter(task -> task.repeated() && !task.cancelled().get()).findFirst().orElseThrow().runnable()
                .run();
    }

    @SuppressWarnings("unchecked")
    private List<String> lastListedNames() {
        ArgumentCaptor<List<McpSchema.Tool>> captor = ArgumentCaptor.forClass(List.class);
        verify(listener, atLeastOnce()).toolsListed(any(), captor.capture());
        return captor.getValue().stream().map(McpSchema.Tool::name).toList();
    }

    private static List<Map<String, Object>> tools(String prefix, int count) {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            tools.add(tool(prefix + i));
        }
        return tools;
    }
}
