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
 * iAqualinkTouch navigation that reads the pool and spa heater setpoints and the freeze-protection setpoint, the clean
 * re-expression of {@code get_aqualink_iaqtouch_setpoints} / {@code goto_iaqt_page(IAQ_PAGE_SET_TEMP)} +
 * {@code goto_iaqt_page(IAQ_PAGE_FREEZE_PROTECT)} from AqualinkD's {@code iaqtouch_aq_programmer.c}.
 * <p>
 * Unlike the AllButton keypad - whose setpoints are decoded from broadcast display <em>messages</em> driven by the
 * shared {@link org.openhab.binding.aqualinkrs.internal.client.sequence.SequenceRunner} - the touchscreen exposes the
 * setpoints on dedicated pages, which have no message lines for the display-await machinery to match on. This navigator
 * therefore drives the panel directly through the interface's queued-key path:
 * <ol>
 * <li>queue {@code KEY_MENU} and wait for the Menu page ({@code IAQ_PAGE_MENU}) to load;</li>
 * <li>queue {@code KEY_SET_TEMP} and wait for the Set Temp page ({@code IAQ_PAGE_SET_TEMP}) to load - its
 * {@code "Pool Heat NN"} / {@code "Spa Heat NN"} buttons are decoded into heater setpoint updates;</li>
 * <li>queue {@code KEY_MENU} again, then {@code KEY_SYSTEM_SETUP} for the System Setup page, press its
 * {@code "Freeze Protection"} button and wait for the Freeze Protection page ({@code IAQ_PAGE_FREEZE_PROTECT}) to load
 * -
 * its message line 0 is decoded into the freeze setpoint.</li>
 * </ol>
 * Each page completing makes {@link IaqTouchInterface} decode its values into updates (pushed through the panel update
 * sink); this navigator simply drives there and completes once the freeze page has arrived. The freeze leg is
 * best-effort: if the System Setup page has no Freeze Protection button (panels without freeze protection), the heater
 * setpoints already decoded stand and the sequence completes rather than failing.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchGetSetpointsSequence {

    /** The System Setup menu label whose button opens the Freeze Protection page (mirrors the blueprint's menuText). */
    private static final String FREEZE_PROTECT_LABEL = "Freeze Protection";

    private final IaqTouchInterface touch;
    private final IaqTouchNavigator navigator;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     */
    public IaqTouchGetSetpointsSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler) {
        this.touch = touch;
        this.navigator = new IaqTouchNavigator(touch, scheduler);
    }

    /**
     * Navigates to the Set Temp page (triggering the heater-setpoint decode), then to the Freeze Protection page
     * (triggering the freeze-setpoint decode).
     *
     * @return a future completing once both pages have been visited, or exceptionally if a required page does not
     *         arrive
     *         in time
     */
    public CompletableFuture<@Nullable Void> run() {
        return navigator.press(IaqTouchInterface.KEY_MENU, IaqTouchInterface.PAGE_MENU)
                .thenCompose(
                        ignored -> navigator.press(IaqTouchInterface.KEY_SET_TEMP, IaqTouchInterface.PAGE_SET_TEMP))
                .thenCompose(ignored -> readFreezeProtect());
    }

    /**
     * Drives MENU -&gt; System Setup -&gt; Freeze Protection, mirroring the freeze leg of
     * {@code get_aqualink_iaqtouch_setpoints}. The Freeze Protection button's keycode is read off the System Setup page
     * (its position can vary by panel, so it is looked up by label rather than a fixed key).
     */
    private CompletableFuture<@Nullable Void> readFreezeProtect() {
        return navigator.press(IaqTouchInterface.KEY_MENU, IaqTouchInterface.PAGE_MENU).thenCompose(
                ignored -> navigator.press(IaqTouchInterface.KEY_SYSTEM_SETUP, IaqTouchInterface.PAGE_SYSTEM_SETUP))
                .thenCompose(ignored -> pressFreezeProtectButton());
    }

    private CompletableFuture<@Nullable Void> pressFreezeProtectButton() {
        int keycode = touch.findButtonKeycode(FREEZE_PROTECT_LABEL);
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            // No Freeze Protection button on the System Setup page (panels without freeze protection, or a sparse
            // page);
            // the heater setpoints already decoded from the Set Temp page stand, so the read completes successfully
            // rather than failing the whole setpoint poll on its best-effort final leg.
            return CompletableFuture.completedFuture(null);
        }
        return navigator.pressForAny(keycode, IaqTouchInterface.PAGE_FREEZE_PROTECT).thenApply(ignored -> null);
    }
}
