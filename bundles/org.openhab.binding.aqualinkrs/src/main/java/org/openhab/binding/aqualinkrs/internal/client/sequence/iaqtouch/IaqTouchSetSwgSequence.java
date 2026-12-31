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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;

/**
 * iAqualinkTouch navigation that writes the salt-water-generator (SWG / Aquapure) output percentage, the clean
 * re-expression of {@code set_aqualink_iaqtouch_swg_percent} / {@code set_aqualink_iaqtouch_aquapure} from AqualinkD's
 * {@code iaqtouch_aq_programmer.c}.
 * <p>
 * The Set Aquapure page carries a {@code "Pool"} and a {@code "Spa"} button selecting which body's SWG output to edit.
 * Setting the percent follows the same proven button-then-control-command dance as the heater setpoint write (see
 * {@link IaqTouchSetSetpointSequence}), mirroring the {@code !boost} branch of {@code set_aqualink_iaqtouch_aquapure}:
 * <ol>
 * <li>navigate {@code MENU -> SET AQUAPURE} so the page's buttons (and their keycodes) are known;</li>
 * <li>press the {@code "Pool"} (or {@code "Spa"}) body button and wait until that key is on the wire
 * ({@code send_aqt_cmd(b_pool)} + {@code waitfor_iaqt_queue2empty});</li>
 * <li>queue the new percent as a numeric control command - which also presses the {@code ACK_CMD_READY_CTRL} request
 * key
 * ({@code 0x80}) prompting the panel's {@code CMD_IAQ_CTRL_READY} poll - then wait for the full Jandy {@code 0x24}
 * command to actually be emitted ({@code queue_iaqt_control_command} + {@code waitfor_iaqt_ctrl_queue2empty});</li>
 * <li>wait for the panel to re-stream a page button acknowledging the command
 * ({@code waitfor_iaqt_nextMessage(CMD_IAQ_PAGE_BUTTON)}).</li>
 * </ol>
 * The C selects the Spa button when the spa is on and the Pool button otherwise; this client carries the body in the
 * intent's target, defaulting to Pool.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchSetSwgSequence {

    /** Which body's SWG output to edit; selects the button label pressed on the Set Aquapure page. */
    public enum Body {
        POOL("Pool"),
        SPA("Spa");

        private final String label;

        Body(String label) {
            this.label = label;
        }
    }

    /** Wait for the body button key to reach the wire; the panel pops it on its next poll, normally within a second. */
    private static final Duration KEY_SENT_TIMEOUT = Duration.ofSeconds(5);
    /** Wait for the panel to poll CTRL_READY and for us to emit the full command; a couple of poll cycles. */
    private static final Duration CONTROL_SENT_TIMEOUT = Duration.ofSeconds(5);
    /** Wait for the panel to re-stream a page button after the commit. */
    private static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(5);

    private final IaqTouchInterface touch;
    private final IaqTouchNavigator navigator;
    private final ScheduledExecutorService scheduler;
    private final Body body;
    private final int percent;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     * @param body which body's SWG output to set
     * @param percent the requested output percentage
     */
    public IaqTouchSetSwgSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler, Body body, int percent) {
        this.touch = touch;
        this.navigator = new IaqTouchNavigator(touch, scheduler);
        this.scheduler = scheduler;
        this.body = body;
        this.percent = percent;
    }

    /**
     * Runs the SWG-percent write.
     *
     * @return a future completing when the panel has acknowledged the command, or exceptionally if the body button
     *         cannot be found, a page does not arrive in time, or the command is not emitted
     */
    public CompletableFuture<@Nullable Void> run() {
        return navigator.press(IaqTouchInterface.KEY_MENU, IaqTouchInterface.PAGE_MENU)
                .thenCompose(
                        ignored -> navigator.press(IaqTouchInterface.KEY_SET_AQUAPURE, IaqTouchInterface.PAGE_SET_SWG))
                .thenCompose(ignored -> pressBodyButton()).thenCompose(ignored -> sendValue());
    }

    private CompletableFuture<@Nullable Void> pressBodyButton() {
        int keycode = touch.findButtonKeycode(body.label);
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("iAqualinkTouch Set Aquapure page has no '" + body.label + "' button"));
        }
        // Press the body button and wait until that key is on the wire (the panel pops it on its next poll), mirroring
        // send_aqt_cmd(b_pool) + waitfor_iaqt_queue2empty. The panel does not necessarily serve a fresh delimited page
        // in response, so wait for the key emission rather than a PAGE_END (the same fix proven for the setpoint
        // write).
        long keysBefore = touch.programmingKeysSent();
        touch.press(keycode);
        return touch.awaitKeySent(keysBefore, KEY_SENT_TIMEOUT, scheduler);
    }

    private CompletableFuture<@Nullable Void> sendValue() {
        // Queue the numeric control command (mirrors queue_iaqt_control_command): the interface presses the
        // ACK_CMD_READY_CTRL request key (0x80) to prompt a CTRL_READY poll, then emits the full Jandy 0x24 command on
        // that poll. Arm the "control sent" wait AFTER queueing so it observes the real emission
        // (waitfor_iaqt_ctrl_queue2empty), then wait for the panel to re-stream a page button acknowledging the command
        // (waitfor_iaqt_nextMessage(CMD_IAQ_PAGE_BUTTON)).
        touch.queueControlNumber(percent);
        return touch.awaitControlSent(CONTROL_SENT_TIMEOUT, scheduler)
                .thenCompose(ignored -> touch.awaitNextButton(CONFIRM_TIMEOUT, scheduler));
    }
}
