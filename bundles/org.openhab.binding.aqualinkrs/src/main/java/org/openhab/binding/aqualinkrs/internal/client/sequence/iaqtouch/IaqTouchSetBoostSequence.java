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
package org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;

/**
 * iAqualinkTouch navigation that starts or stops the salt-water-generator Quick Boost, the clean re-expression of the
 * {@code boost} branch of {@code set_aqualink_iaqtouch_aquapure} / {@code set_aqualink_iaqtouch_swg_boost} from
 * AqualinkD's {@code iaqtouch_aq_programmer.c}.
 * <p>
 * Boost is pure button navigation - no numeric control command - on the Set Aquapure page and its Quick Boost subpage:
 * <ol>
 * <li>navigate {@code MENU -> SET AQUAPURE} so the page's buttons (and their keycodes) are known;</li>
 * <li>press the {@code "Quick Boost"} button and wait for the Quick Boost page ({@code IAQ_PAGE_SET_QBOOST}) to
 * load;</li>
 * <li>press the {@code "Start"} (boost on) or {@code "Stop"} (boost off) button and wait for the panel to
 * re-render.</li>
 * </ol>
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchSetBoostSequence {

    private static final String QUICK_BOOST_LABEL = "Quick Boost";
    private static final String START_LABEL = "Start";
    private static final String STOP_LABEL = "Stop";

    private final IaqTouchInterface touch;
    private final IaqTouchNavigator navigator;
    private final boolean enabled;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     * @param enabled {@code true} to start boost, {@code false} to stop it
     */
    public IaqTouchSetBoostSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler, boolean enabled) {
        this.touch = touch;
        this.navigator = new IaqTouchNavigator(touch, scheduler);
        this.enabled = enabled;
    }

    /**
     * Runs the boost start / stop.
     *
     * @return a future completing once the Start / Stop button has been pressed and the panel re-rendered, or
     *         exceptionally if a required button is absent or a page does not arrive in time
     */
    public CompletableFuture<@Nullable Void> run() {
        return navigator.press(IaqTouchInterface.KEY_MENU, IaqTouchInterface.PAGE_MENU)
                .thenCompose(
                        ignored -> navigator.press(IaqTouchInterface.KEY_SET_AQUAPURE, IaqTouchInterface.PAGE_SET_SWG))
                .thenCompose(ignored -> pressQuickBoost()).thenCompose(ignored -> pressStartStop());
    }

    private CompletableFuture<@Nullable Void> pressQuickBoost() {
        int keycode = touch.findButtonKeycode(QUICK_BOOST_LABEL);
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "iAqualinkTouch Set Aquapure page has no '" + QUICK_BOOST_LABEL + "' button"));
        }
        return navigator.pressForAny(keycode, IaqTouchInterface.PAGE_SET_QBOOST).thenApply(ignored -> null);
    }

    private CompletableFuture<@Nullable Void> pressStartStop() {
        String label = enabled ? START_LABEL : STOP_LABEL;
        int keycode = touch.findButtonKeycode(label);
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("iAqualinkTouch Quick Boost page has no '" + label + "' button"));
        }
        // Pressing Start / Stop commits the boost change; absorb the panel's re-render acknowledging it.
        return navigator.pressAwaitingAnyPage(keycode).thenApply(ignored -> null);
    }
}
