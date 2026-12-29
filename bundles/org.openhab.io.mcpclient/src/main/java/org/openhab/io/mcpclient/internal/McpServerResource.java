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

import java.util.Arrays;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.JSONResponse;
import org.openhab.core.io.rest.RESTConstants;
import org.openhab.core.io.rest.RESTResource;
import org.openhab.core.tool.ToolAccess;
import org.openhab.io.mcpclient.internal.McpClientService.ServerInfo;
import org.openhab.io.mcpclient.internal.McpClientService.ServerUpdate;
import org.openhab.io.mcpclient.internal.dto.McpLoginCallbackDTO;
import org.openhab.io.mcpclient.internal.dto.McpLoginDTO;
import org.openhab.io.mcpclient.internal.dto.McpLoginRequestDTO;
import org.openhab.io.mcpclient.internal.dto.McpServerDTO;
import org.openhab.io.mcpclient.internal.dto.McpServerUpdateDTO;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.jakartars.whiteboard.JakartarsWhiteboardConstants;
import org.osgi.service.jakartars.whiteboard.propertytypes.JSONRequired;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsApplicationSelect;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsName;
import org.osgi.service.jakartars.whiteboard.propertytypes.JakartarsResource;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;

/**
 * The {@link McpServerResource} lets administrators manage the MCP servers that openHAB connects to, and log in to
 * the servers that need OAuth.
 *
 * @author Dan Cunningham - Initial contribution
 */
@Component
@JakartarsResource
@JakartarsName(McpServerResource.PATH)
@JakartarsApplicationSelect("(" + JakartarsWhiteboardConstants.JAKARTA_RS_NAME + "=" + RESTConstants.JAX_RS_NAME + ")")
@JSONRequired
@Path(McpServerResource.PATH)
@RolesAllowed({ Role.ADMIN })
@SecurityRequirement(name = "oauth2", scopes = { "admin" })
@Tag(name = McpServerResource.PATH)
@NonNullByDefault
public class McpServerResource implements RESTResource {

    public static final String PATH = "mcp";

    // Not limited by a pattern, so that an invalid id gets a message from the service rather than a bare 404.
    private static final String SERVER_ID = "{id}";

    private final McpClientService service;

    @Activate
    public McpServerResource(@Reference McpClientService service) {
        this.service = service;
    }

    @GET
    @Path("/servers")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "getMcpServers", summary = "Get all MCP servers.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(array = @ArraySchema(schema = @Schema(implementation = McpServerDTO.class)))) })
    public Response getServers() {
        List<McpServerDTO> servers = service.getServers().stream().map(McpServerResource::toDTO).toList();
        return Response.ok(servers).build();
    }

    @GET
    @Path("/servers/" + SERVER_ID)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "getMcpServer", summary = "Get an MCP server.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = McpServerDTO.class))),
            @ApiResponse(responseCode = "404", description = "Server not found") })
    public Response getServer(@PathParam("id") @Parameter(description = "server id") String id) {
        ServerInfo server = service.getServer(id);
        return server == null ? notFound(id) : Response.ok(toDTO(server)).build();
    }

    @PUT
    @Path("/servers/" + SERVER_ID)
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "putMcpServer", summary = "Add or change an MCP server.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = McpServerDTO.class))),
            @ApiResponse(responseCode = "400", description = "Invalid settings") })
    public Response putServer(@PathParam("id") @Parameter(description = "server id") String id,
            @Parameter(description = "server settings", required = true) @Nullable McpServerUpdateDTO update) {
        String url = update == null ? null : update.url;
        if (update == null || url == null) {
            return JSONResponse.createErrorResponse(Status.BAD_REQUEST, "The URL is missing.");
        }
        try {
            ServerInfo server = service.putServer(id, new ServerUpdate(url, update.enabled, parseAccess(update.access),
                    update.alwaysConfirm, update.clientId, update.token, update.clientSecret));
            return Response.ok(toDTO(server)).build();
        } catch (IllegalArgumentException e) {
            return JSONResponse.createErrorResponse(Status.BAD_REQUEST, e.getMessage());
        }
    }

    @DELETE
    @Path("/servers/" + SERVER_ID)
    @Operation(operationId = "removeMcpServer", summary = "Remove an MCP server and its tokens.", responses = {
            @ApiResponse(responseCode = "200", description = "OK"),
            @ApiResponse(responseCode = "404", description = "Server not found") })
    public Response removeServer(@PathParam("id") @Parameter(description = "server id") String id) {
        return service.removeServer(id) ? Response.ok(null, MediaType.TEXT_PLAIN).build() : notFound(id);
    }

    @POST
    @Path("/servers/" + SERVER_ID + "/login")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "loginMcpServer", summary = "Start an OAuth login to an MCP server.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = McpLoginDTO.class))),
            @ApiResponse(responseCode = "400", description = "The login cannot be started"),
            @ApiResponse(responseCode = "404", description = "Server not found") })
    public Response login(@PathParam("id") @Parameter(description = "server id") String id,
            @Parameter(description = "login request", required = true) @Nullable McpLoginRequestDTO request) {
        if (service.getServer(id) == null) {
            return notFound(id);
        }
        String callbackUrl = request == null ? null : request.callbackUrl;
        if (callbackUrl == null) {
            return JSONResponse.createErrorResponse(Status.BAD_REQUEST, "The callback URL is missing.");
        }
        try {
            return Response.ok(new McpLoginDTO(service.startLogin(id, callbackUrl))).build();
        } catch (McpLoginException e) {
            return JSONResponse.createErrorResponse(Status.BAD_REQUEST, e.getMessage());
        }
    }

    @POST
    @Path("/servers/" + SERVER_ID + "/logout")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "logoutMcpServer", summary = "Remove the OAuth tokens of an MCP server.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = McpServerDTO.class))),
            @ApiResponse(responseCode = "404", description = "Server not found") })
    public Response logout(@PathParam("id") @Parameter(description = "server id") String id) {
        ServerInfo server = service.logout(id);
        return server == null ? notFound(id) : Response.ok(toDTO(server)).build();
    }

    @POST
    @Path("/oauth/callback")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(operationId = "finishMcpLogin", summary = "Finish an OAuth login to an MCP server.", responses = {
            @ApiResponse(responseCode = "200", description = "OK", content = @Content(schema = @Schema(implementation = McpServerDTO.class))),
            @ApiResponse(responseCode = "400", description = "The login failed") })
    public Response finishLogin(
            @Parameter(description = "the parameters sent to the callback page", required = true) @Nullable McpLoginCallbackDTO callback) {
        if (callback == null) {
            return JSONResponse.createErrorResponse(Status.BAD_REQUEST, "The login parameters are missing.");
        }
        try {
            ServerInfo server = service.finishLogin(callback.code, callback.state, callback.iss, callback.error,
                    callback.errorDescription);
            return Response.ok(toDTO(server)).build();
        } catch (McpLoginException e) {
            return JSONResponse.createErrorResponse(Status.BAD_REQUEST, e.getMessage());
        }
    }

    private static Response notFound(String id) {
        return JSONResponse.createErrorResponse(Status.NOT_FOUND, "There is no MCP server with the id " + id + ".");
    }

    private static @Nullable ToolAccess parseAccess(@Nullable String access) {
        if (access == null) {
            return null;
        }
        try {
            return ToolAccess.valueOf(access);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "The access must be one of " + Arrays.toString(ToolAccess.values()) + ".", e);
        }
    }

    private static McpServerDTO toDTO(ServerInfo server) {
        McpServerConfig config = server.config();
        McpServerDTO dto = new McpServerDTO();
        dto.id = config.id();
        dto.url = config.url().toString();
        dto.enabled = config.enabled();
        dto.access = server.access().name();
        dto.alwaysConfirm = config.alwaysConfirm();
        dto.clientId = config.clientId();
        dto.tokenSet = config.token() != null;
        dto.clientSecretSet = config.clientSecret() != null;
        dto.loggedIn = server.loggedIn();
        dto.status = server.status().name();
        dto.statusMessage = server.statusMessage();
        dto.toolCount = server.toolCount();
        return dto;
    }
}
