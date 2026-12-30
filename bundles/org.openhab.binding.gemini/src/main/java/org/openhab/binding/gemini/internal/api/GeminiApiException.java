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
package org.openhab.binding.gemini.internal.api;

import java.io.Serial;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link GeminiApiException} class represents an exception thrown during communication
 * with the Google Gemini API.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Add the reason of the failure
 */
@NonNullByDefault
public class GeminiApiException extends Exception {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * The reason of a failure.
     */
    public enum Reason {
        /** The API could not be reached or did not answer in time. */
        UNREACHABLE,
        /** The service failed or is overloaded. */
        UNAVAILABLE,
        /** The API key was rejected. */
        AUTHENTICATION,
        /** The rate limit or the quota was exceeded. */
        RATE_LIMITED,
        /** The model was not found. */
        MODEL_NOT_FOUND,
        /** The model does not support thinking levels. */
        THINKING_NOT_SUPPORTED,
        /** The model does not support the requested thinking level. */
        THINKING_LEVEL_NOT_SUPPORTED,
        /** The request could not be created. */
        INVALID_REQUEST,
        /** The API rejected the request for another reason. */
        REJECTED,
        /** The answer of the API could not be read. */
        INVALID_RESPONSE
    }

    private final Reason reason;
    private final int httpStatus;

    public GeminiApiException(Reason reason, String message) {
        this(reason, 0, message);
    }

    public GeminiApiException(Reason reason, int httpStatus, String message) {
        super(message);
        this.reason = reason;
        this.httpStatus = httpStatus;
    }

    public GeminiApiException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
        this.httpStatus = 0;
    }

    public Reason getReason() {
        return reason;
    }

    /**
     * Returns the HTTP status of the failed response.
     *
     * @return the HTTP status, or 0 if no response was received
     */
    public int getHttpStatus() {
        return httpStatus;
    }
}
