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

import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuContext;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuSequence;

/**
 * AllButton menu sequence that sets the salt-water chlorine generator (SWG / AquaPure) output percent, ported from
 * {@code set_allbutton_SWG} in AqualinkD's {@code allbutton_aq_programmer.c}.
 * <p>
 * Path: {@code SET AQUAPURE} &rarr; either {@code SET SPA SP} (when the spa is on) or {@code SET POOL SP} (otherwise),
 * then step the {@code SPA SP} / {@code POOL SP} field by <b>five</b> per RIGHT/LEFT press to the target percent
 * ({@code setAqualinkNumericField_new(..., 5)}), and confirm with {@code "SET TO"} (matching e.g.
 * {@code "POOL SP IS SET TO 20%"}).
 * <p>
 * Which sub-menu/field is used depends on the spa state at the time of programming, exactly as the C code branches on
 * the spa LED. The caller supplies that as {@code spaActive}; the gateway reads it from the current device snapshot.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypadSetChlorinatorSequence implements MenuSequence<@Nullable Void> {

    private static final String MENU = "SET AQUAPURE";
    private static final String CONFIRMATION = "SET TO";

    private final int percent;
    private final boolean spaActive;

    /**
     * @param percent the target SWG output percent, rounded to the nearest 5 because the panel only steps by 5
     * @param spaActive {@code true} if the spa is currently on (programs the SPA setpoint), else the pool setpoint
     */
    public KeypadSetChlorinatorSequence(int percent, boolean spaActive) {
        this.percent = Math.round(percent / 5f) * 5;
        this.spaActive = spaActive;
    }

    @Override
    public String name() {
        return "keypad-set-swg(" + percent + "%, spa=" + spaActive + ")";
    }

    @Override
    public CompletableFuture<@Nullable Void> run(MenuContext ctx) {
        String subMenu = spaActive ? "SET SPA SP" : "SET POOL SP";
        String fieldLabel = spaActive ? "SPA SP" : "POOL SP";
        return KeypadMenu.selectMenuItem(ctx, MENU).thenCompose(ignored -> KeypadMenu.selectSubMenuItem(ctx, subMenu))
                .thenCompose(ignored -> NumericFieldStepper.byFive(fieldLabel).stepTo(ctx, percent))
                .thenCompose(ignored -> ctx.awaitDisplay(KeypadMenu.containsIgnoreCase(CONFIRMATION),
                        KeypadMenu.STEP_TIMEOUT))
                .thenApply(snapshot -> null);
    }
}
