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

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;

/**
 * iAqualinkTouch navigation that sets a variable-speed pump's speed (RPM / GPM), the clean re-expression of
 * {@code set_aqualink_iaqtouch_pump_rpm} from AqualinkD's {@code iaqtouch_aq_programmer.c}.
 * <p>
 * The pump's speed is edited from a {@code "* Spd ADJ"} button on the Devices page; pressing it opens a dedicated
 * speed-edit page on which the new value is committed as a numeric control command - the same proven
 * button-then-control-command dance as the heater setpoint write (see {@link IaqTouchSetSetpointSequence}):
 * <ol>
 * <li>navigate {@code HOME -> DEVICES} so the per-pump buttons (and their keycodes) are known;</li>
 * <li>find the pump's {@code "VSPn Spd ADJ"} (by index) or {@code "<pumpName> ADJ"} (by name) button, press it and wait
 * for the speed-edit page ({@code IAQ_PAGE_SET_VSP}) to load;</li>
 * <li>queue the new speed as a numeric control command - which also presses the {@code ACK_CMD_READY_CTRL} request key
 * ({@code 0x80}) prompting the panel's {@code CMD_IAQ_CTRL_READY} poll - then wait for the full Jandy {@code 0x24}
 * command to be emitted ({@code queue_iaqt_control_command} + {@code waitfor_iaqt_ctrl_queue2empty});</li>
 * <li>wait for the panel to serve the next page back ({@code waitfor_iaqt_nextPage}).</li>
 * </ol>
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchSetSpeedSequence {

    /** Wait for the ADJ button key to reach the wire; the panel pops it on its next poll. */
    private static final Duration CONTROL_SENT_TIMEOUT = Duration.ofSeconds(5);

    private final IaqTouchInterface touch;
    private final IaqTouchNavigator navigator;
    private final ScheduledExecutorService scheduler;
    private final List<String> buttonLabelCandidates;
    private final int speed;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     * @param buttonLabelCandidates the speed-adjust button labels to try in order (e.g. {@code "VSP1 Spd ADJ"} then
     *            {@code "Filter Pump ADJ"}); the first one present on the Devices page is pressed
     * @param speed the requested speed value (RPM / GPM) in the pump's units
     */
    public IaqTouchSetSpeedSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler,
            List<String> buttonLabelCandidates, int speed) {
        this.touch = touch;
        this.navigator = new IaqTouchNavigator(touch, scheduler);
        this.scheduler = scheduler;
        this.buttonLabelCandidates = List.copyOf(buttonLabelCandidates);
        this.speed = speed;
    }

    /**
     * Runs the speed write.
     *
     * @return a future completing when the panel has accepted the command, or exceptionally if the speed-adjust button
     *         cannot be found, a page does not arrive in time, or the command is not emitted
     */
    public CompletableFuture<@Nullable Void> run() {
        return navigator.press(IaqTouchInterface.KEY_HOME, IaqTouchInterface.PAGE_HOME)
                .thenCompose(ignored -> navigator.pressForAny(IaqTouchInterface.KEY_DEVICES,
                        IaqTouchInterface.PAGE_DEVICES, IaqTouchInterface.PAGE_DEVICES_ALT))
                .thenCompose(ignored -> pressAdjustButton()).thenCompose(ignored -> sendValue());
    }

    private CompletableFuture<@Nullable Void> pressAdjustButton() {
        int keycode = locateAdjustButton();
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "iAqualinkTouch Devices page has no speed-adjust button " + buttonLabelCandidates));
        }
        // Press the ADJ button; it opens the speed-edit page, so wait for that page to load.
        return navigator.pressForAny(keycode, IaqTouchInterface.PAGE_SET_VSP).thenApply(ignored -> null);
    }

    private int locateAdjustButton() {
        for (String label : buttonLabelCandidates) {
            int keycode = touch.findButtonKeycode(label);
            if (keycode != IaqTouchInterface.NO_BUTTON) {
                return keycode;
            }
        }
        return IaqTouchInterface.NO_BUTTON;
    }

    private CompletableFuture<@Nullable Void> sendValue() {
        // Queue the numeric speed (mirrors queue_iaqt_control_command): the interface presses the ACK_CMD_READY_CTRL
        // request key (0x80), then emits the full Jandy 0x24 command on the CTRL_READY poll. Arm the "control sent"
        // wait
        // AFTER queueing so it observes the real emission (waitfor_iaqt_ctrl_queue2empty), then absorb the page the
        // panel serves back (waitfor_iaqt_nextPage).
        touch.queueControlNumber(speed);
        return touch.awaitControlSent(CONTROL_SENT_TIMEOUT, scheduler).thenCompose(ignored -> navigator.awaitNextPage())
                .thenApply(ignored -> null);
    }
}
