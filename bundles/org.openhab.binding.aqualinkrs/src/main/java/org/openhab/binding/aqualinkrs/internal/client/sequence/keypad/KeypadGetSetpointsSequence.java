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
package org.openhab.binding.aqualinkrs.internal.client.sequence.keypad;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuContext;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuSequence;

/**
 * AllButton menu sequence that reads the pool and spa heater setpoints, ported from
 * {@code get_allbutton_pool_spa_heater_temps} in AqualinkD's {@code allbutton_aq_programmer.c}.
 * <p>
 * The panel does not broadcast setpoints in its idle display loop, so this navigates {@code REVIEW} &rarr;
 * {@code TEMP SET}, which causes the panel to emit {@code "POOL TEMP IS SET TO nn"}, {@code "SPA TEMP IS SET TO nn"}
 * and finally {@code "MAINTAIN TEMP IS ..."}. Those messages are decoded by the keypad interface as they arrive; this
 * sequence simply drives the menu and waits for the terminating {@code "MAINTAIN TEMP IS"} message.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypadGetSetpointsSequence implements MenuSequence<@Nullable Void> {

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(12);
    private static final String TERMINATING_MESSAGE = "MAINTAIN TEMP IS";

    @Override
    public String name() {
        return "get-setpoints";
    }

    @Override
    public CompletableFuture<@Nullable Void> run(MenuContext ctx) {
        return KeypadMenu.selectMenuItem(ctx, "REVIEW")
                .thenCompose(ignored -> KeypadMenu.selectSubMenuItem(ctx, "TEMP SET"))
                .thenCompose(
                        ignored -> ctx.awaitDisplay(KeypadMenu.containsIgnoreCase(TERMINATING_MESSAGE), READ_TIMEOUT))
                .thenApply(ignored -> null);
    }
}
