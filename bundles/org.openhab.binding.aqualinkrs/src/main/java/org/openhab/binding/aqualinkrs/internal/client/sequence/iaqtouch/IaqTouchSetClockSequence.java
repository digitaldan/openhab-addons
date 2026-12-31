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

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;

/**
 * iAqualinkTouch navigation that sets the panel clock (date and 12-hour time), the clean re-expression of
 * {@code set_aqualink_iaqtouch_time} from AqualinkD's {@code iaqtouch_aq_programmer.c}.
 * <p>
 * The Set Time / Date page exposes the date as button 0 and the time as button 1, plus a message line carrying the
 * AM/PM half of the time. The flow is:
 * <ol>
 * <li>navigate {@code MENU -> SET TIME/DATE} so the page's buttons and message lines are known;</li>
 * <li>press the date button (slot 0) and queue the {@code MM/DD/YY} date as a control command;</li>
 * <li>press the time button (slot 1), then press the AM/PM toggle key until message line 2 shows the desired half
 * (bounded to a few attempts, as the blueprint does), and queue the {@code HH:MM} time as the special
 * {@code icct_settime} control command;</li>
 * <li>return Home.</li>
 * </ol>
 * The date / time buttons are addressed positionally (slot 0 / slot 1) via
 * {@link IaqTouchInterface#findButtonKeycodeAt(int)},
 * matching the blueprint's {@code iaqtFindButtonByIndex(0)} / {@code (1)}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchSetClockSequence {

    /** The button slot carrying the date on the Set Time / Date page (blueprint {@code iaqtFindButtonByIndex(0)}). */
    private static final int DATE_BUTTON_INDEX = 0;
    /** The button slot carrying the time on the Set Time / Date page (blueprint {@code iaqtFindButtonByIndex(1)}). */
    private static final int TIME_BUTTON_INDEX = 1;
    /** The message line carrying the AM/PM half of the time (blueprint {@code iaqtGetMessageLine(2)}). */
    private static final int AMPM_MESSAGE_LINE = 2;
    /** The key that toggles the AM/PM half of the time (blueprint {@code send_aqt_cmd(0x13)}). */
    private static final int AMPM_TOGGLE_KEY = 0x13;
    /** Maximum AM/PM toggle attempts, matching the blueprint's {@code i < 3} bound. */
    private static final int MAX_AMPM_TOGGLES = 3;

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("MM/dd/yy", Locale.US);
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("hh:mm", Locale.US);
    private static final DateTimeFormatter AMPM_FORMAT = DateTimeFormatter.ofPattern("a", Locale.US);

    private final IaqTouchInterface touch;
    private final IaqTouchNavigator navigator;
    private final LocalDateTime when;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load / key wait
     * @param when the local date and time to set on the panel
     */
    public IaqTouchSetClockSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler, LocalDateTime when) {
        this.touch = touch;
        this.navigator = new IaqTouchNavigator(touch, scheduler);
        this.when = when;
    }

    /**
     * Runs the clock set.
     *
     * @return a future completing once the date and time have been queued and the panel returned home, or exceptionally
     *         if a required button / page is absent or does not arrive in time
     */
    public CompletableFuture<@Nullable Void> run() {
        return navigator.press(IaqTouchInterface.KEY_MENU, IaqTouchInterface.PAGE_MENU)
                .thenCompose(
                        ignored -> navigator.press(IaqTouchInterface.KEY_SET_DATETIME, IaqTouchInterface.PAGE_SET_TIME))
                .thenCompose(ignored -> setDate()).thenCompose(ignored -> setTime()).thenCompose(ignored -> goHome());
    }

    private CompletableFuture<@Nullable Void> setDate() {
        int keycode = touch.findButtonKeycodeAt(DATE_BUTTON_INDEX);
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("iAqualinkTouch Set Time page has no date button"));
        }
        return navigator.pressAwaitingSent(keycode).thenCompose(ignored -> {
            touch.queueControlCommand(when.format(DATE_FORMAT));
            return navigator.awaitNextPage().handle((page, error) -> null);
        });
    }

    private CompletableFuture<@Nullable Void> setTime() {
        int keycode = touch.findButtonKeycodeAt(TIME_BUTTON_INDEX);
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("iAqualinkTouch Set Time page has no time button"));
        }
        return navigator.pressAwaitingSent(keycode).thenCompose(ignored -> toggleAmPm(0)).thenCompose(ignored -> {
            touch.queueTimeControlCommand(when.format(TIME_FORMAT));
            return navigator.awaitNextPage().handle((page, error) -> null);
        });
    }

    /**
     * Presses the AM/PM toggle key until message line 2 shows the desired half, bounded to {@link #MAX_AMPM_TOGGLES}
     * attempts (the blueprint cannot read the initial AM/PM state - the line starts blank - so it toggles and
     * re-reads).
     */
    private CompletableFuture<@Nullable Void> toggleAmPm(int attempt) {
        String wanted = when.format(AMPM_FORMAT);
        String current = touch.currentMessageLine(AMPM_MESSAGE_LINE);
        if (current != null && wanted.equalsIgnoreCase(current.trim()) || attempt >= MAX_AMPM_TOGGLES) {
            return CompletableFuture.completedFuture(null);
        }
        return navigator.pressAwaitingSent(AMPM_TOGGLE_KEY).thenCompose(ignored -> {
            // After the toggle the panel re-streams the page message lines; absorb that re-render before re-reading.
            return navigator.awaitNextPage().handle((page, error) -> null);
        }).thenCompose(ignored -> toggleAmPm(attempt + 1));
    }

    private CompletableFuture<@Nullable Void> goHome() {
        // Returning Home is best-effort housekeeping and must not fail the command if its page does not arrive.
        return navigator.press(IaqTouchInterface.KEY_HOME, IaqTouchInterface.PAGE_HOME).handle((page, error) -> null);
    }
}
