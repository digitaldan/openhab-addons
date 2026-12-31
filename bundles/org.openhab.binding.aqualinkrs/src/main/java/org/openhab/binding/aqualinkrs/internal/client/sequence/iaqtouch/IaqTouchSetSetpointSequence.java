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
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;

/**
 * iAqualinkTouch navigation that <em>writes</em> a pool or spa heater setpoint, the clean re-expression of
 * {@code set_aqualink_iaqtouch_heater_setpoint} from AqualinkD's {@code iaqtouch_aq_programmer.c}.
 * <p>
 * The panel exposes the setpoints as labelled buttons on the Set Temp page. Setting one is a
 * button-then-control-command
 * dance:
 * <ol>
 * <li>navigate {@code MENU -> SET TEMP} so the page's buttons (and their keycodes) are known;</li>
 * <li>press the keycode of the target heater's button ({@code "Pool Heat"} / {@code "Spa Heat"} on a combo panel,
 * {@code "Temp1"} / {@code "Temp2"} on a single-body panel) to enter its edit context;</li>
 * <li>queue the new value as a numeric control command, which the interface sends as a full Jandy command on the
 * panel's
 * next {@code CMD_IAQ_CTRL_READY} poll (the {@code ACK_CMD_READY_CTRL} path);</li>
 * <li>wait for the panel to re-render the Set Temp page and confirm the button now shows the requested value.</li>
 * </ol>
 * The confirmation read mirrors the blueprint re-reading {@code button->name} after the command is acknowledged.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchSetSetpointSequence {

    /** Which heater body the setpoint targets; selects the button label searched on the Set Temp page. */
    public enum Body {
        POOL("Pool Heat", "Temp1"),
        SPA("Spa Heat", "Temp2");

        private final String comboLabel;
        private final String singleBodyLabel;

        Body(String comboLabel, String singleBodyLabel) {
            this.comboLabel = comboLabel;
            this.singleBodyLabel = singleBodyLabel;
        }
    }

    /**
     * Wait for the heater button key to reach the wire; the panel pops it on its next poll, normally within a second.
     */
    private static final Duration KEY_SENT_TIMEOUT = Duration.ofSeconds(5);
    /** Wait for the panel to poll CTRL_READY and for us to emit the full command; a couple of poll cycles. */
    private static final Duration CONTROL_SENT_TIMEOUT = Duration.ofSeconds(5);
    /** Wait for the panel to re-stream the edited button with its new value after the commit. */
    private static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(5);

    private final IaqTouchInterface touch;
    private final IaqTouchNavigator navigator;
    private final ScheduledExecutorService scheduler;
    private final Body body;
    private final int value;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     * @param body the heater body whose setpoint to set
     * @param value the requested setpoint in the panel's display unit
     */
    public IaqTouchSetSetpointSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler, Body body,
            int value) {
        this.touch = touch;
        this.navigator = new IaqTouchNavigator(touch, scheduler);
        this.scheduler = scheduler;
        this.body = body;
        this.value = value;
    }

    /**
     * Runs the setpoint write.
     *
     * @return a future completing when the requested value is confirmed on the Set Temp page, or exceptionally if the
     *         heater button cannot be found, a page does not arrive in time, or the panel does not confirm the value
     */
    public CompletableFuture<@Nullable Void> run() {
        return navigator.press(IaqTouchInterface.KEY_MENU, IaqTouchInterface.PAGE_MENU)
                .thenCompose(
                        ignored -> navigator.press(IaqTouchInterface.KEY_SET_TEMP, IaqTouchInterface.PAGE_SET_TEMP))
                .thenCompose(ignored -> pressHeaterButton()).thenCompose(ignored -> sendValueAndConfirm());
    }

    private CompletableFuture<@Nullable Void> pressHeaterButton() {
        int keycode = locateHeaterButton();
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "iAqualinkTouch Set Temp page has no '" + body.comboLabel + "' heater button"));
        }
        // Press the heater button and wait until that key is actually on the wire (the panel pops it on its next poll),
        // mirroring send_aqt_cmd(button->keycode) + waitfor_iaqt_queue2empty. The panel does NOT serve a fresh page in
        // response to the button press, so this step waits for the key emission, not a PAGE_END.
        long keysBefore = touch.programmingKeysSent();
        touch.press(keycode);
        return touch.awaitKeySent(keysBefore, KEY_SENT_TIMEOUT, scheduler);
    }

    /**
     * Looks up the heater button's keycode, trying the combo-panel label first and falling back to the single-body
     * label (mirrors {@code isCOMBO_PANEL ? "Pool Heat" : "Temp1"} in the blueprint).
     */
    private int locateHeaterButton() {
        int keycode = touch.findButtonKeycode(body.comboLabel);
        if (keycode != IaqTouchInterface.NO_BUTTON) {
            return keycode;
        }
        return touch.findButtonKeycode(body.singleBodyLabel);
    }

    private CompletableFuture<@Nullable Void> sendValueAndConfirm() {
        // Queue the numeric control command (mirrors queue_iaqt_control_command): the interface emits it as the full
        // Jandy 0x24 command on the panel's next CMD_IAQ_CTRL_READY poll. Arm the "control sent" wait AFTER queueing so
        // it observes the real emission (waitfor_iaqt_ctrl_queue2empty), then wait for the panel to re-stream the
        // edited
        // button with its new value (waitfor_iaqt_nextMessage(CMD_IAQ_PAGE_BUTTON)) and confirm the label.
        touch.queueControlNumber(value);
        return touch.awaitControlSent(CONTROL_SENT_TIMEOUT, scheduler)
                .thenCompose(ignored -> touch.awaitNextButton(CONFIRM_TIMEOUT, scheduler))
                .thenCompose(ignored -> confirm());
    }

    private CompletableFuture<@Nullable Void> confirm() {
        OptionalInt confirmed = readConfirmedValue();
        if (confirmed.isPresent() && confirmed.getAsInt() == value) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.failedFuture(new IllegalStateException("iAqualinkTouch did not confirm "
                + body.comboLabel + " setpoint " + value + " (read " + confirmed + ")"));
    }

    private OptionalInt readConfirmedValue() {
        OptionalInt combo = touch.readButtonValue(body.comboLabel);
        return combo.isPresent() ? combo : touch.readButtonValue(body.singleBodyLabel);
    }
}
