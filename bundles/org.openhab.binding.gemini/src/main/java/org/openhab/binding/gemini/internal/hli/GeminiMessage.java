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
package org.openhab.binding.gemini.internal.hli;

import java.util.Locale;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.i18n.TranslationProvider;
import org.osgi.framework.Bundle;

/**
 * The {@link GeminiMessage} enum lists the messages the interpreter gives when it cannot answer.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
enum GeminiMessage {
    MISSING_CONFIGURATION("hli.error.missing-configuration", "Cannot interpret due to missing configuration."),
    UNAVAILABLE("hli.error.unavailable", "Gemini cannot be reached right now."),
    AUTHENTICATION("hli.error.authentication", "Gemini rejected the API key."),
    RATE_LIMITED("hli.error.rate-limited", "The Gemini rate limit or quota has been exceeded."),
    MODEL_NOT_FOUND("hli.error.model-not-found", "The configured Gemini model was not found."),
    THINKING_LEVEL("hli.error.thinking-level", "The Gemini model does not support the configured thinking level."),
    REQUEST_FAILED("hli.error.request-failed", "Gemini could not process the request."),
    BLOCKED("hli.error.blocked", "Gemini blocked the answer."),
    LANGUAGE("hli.error.language", "Gemini does not support this language."),
    ACCOUNT_LIMITED("hli.error.account-limited", "Google has limited or disabled the Gemini account."),
    TRUNCATED("hli.error.truncated", "The answer of Gemini was cut off at the maximum output tokens."),
    INVALID_TOOL_CALL("hli.error.invalid-tool-call", "Gemini made an invalid tool call."),
    NO_ANSWER("hli.error.no-answer", "Gemini did not answer.");

    private final String key;
    private final String defaultText;

    GeminiMessage(String key, String defaultText) {
        this.key = key;
        this.defaultText = defaultText;
    }

    String text(TranslationProvider i18nProvider, @Nullable Bundle bundle, Locale locale) {
        return Objects.requireNonNullElse(i18nProvider.getText(bundle, key, defaultText, locale), defaultText);
    }

    String defaultText() {
        return defaultText;
    }
}
