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
package org.openhab.binding.gemini.internal.api.dto.response;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The {@link GeminiErrorResponse} record represents the body of a failed Gemini API request.
 *
 * @author Dan Cunningham - Initial contribution
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@NonNullByDefault
public record GeminiErrorResponse(@Nullable Error error) {

    /**
     * The error, e.g. {@code {"code": 400, "message": "...", "status": "INVALID_ARGUMENT"}}.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Error(@Nullable Integer code, @Nullable String message, @Nullable String status,
            @Nullable List<Detail> details) {
    }

    /**
     * An error detail; a {@code google.rpc.ErrorInfo} detail has a {@code reason}, e.g. {@code API_KEY_INVALID}.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Detail(@Nullable String reason) {
    }
}
