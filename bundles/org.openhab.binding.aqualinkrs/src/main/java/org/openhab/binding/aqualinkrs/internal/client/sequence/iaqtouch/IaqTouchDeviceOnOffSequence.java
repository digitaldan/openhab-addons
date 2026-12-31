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
 * iAqualinkTouch navigation that toggles an equipment device on or off, the clean re-expression of
 * {@code set_aqualink_iaqtouch_device_on_off} from AqualinkD's {@code iaqtouch_aq_programmer.c}.
 * <p>
 * On the touchscreen a device is toggled by pressing its button on the Devices page (there is no separate on / off key,
 * matching the panel's own behaviour):
 * <ol>
 * <li>navigate {@code HOME -> DEVICES} so the per-device buttons (and their keycodes) are known;</li>
 * <li>press the keycode of the button whose label is the device, which toggles it;</li>
 * <li>return to the Home page so the panel settles and any confirmation popup is dismissed.</li>
 * </ol>
 * Because the press toggles, callers honour an explicit on / off only by pressing when the requested state differs from
 * the current one; the facade applies that gate before running this sequence.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchDeviceOnOffSequence {

    private final IaqTouchNavigator navigator;
    private final String deviceLabel;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     * @param deviceLabel the device's button label as shown on the Devices page (e.g. {@code "Aux1"}, {@code "Spa"})
     */
    public IaqTouchDeviceOnOffSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler,
            String deviceLabel) {
        this.navigator = new IaqTouchNavigator(touch, scheduler);
        this.deviceLabel = deviceLabel;
    }

    /**
     * Runs the toggle.
     *
     * @return a future completing once the device button has been pressed and the panel returned home, or exceptionally
     *         if the device button cannot be found or a page does not arrive in time
     */
    public CompletableFuture<@Nullable Void> run() {
        // goto_iaqt_page(IAQ_PAGE_DEVICES) first ensures we are on Home, then opens Devices via HOMEP_KEY08, walking
        // the
        // multi-page Devices list so devices beyond the first page (e.g. lights, higher aux circuits) are reachable.
        return navigator.openDevicePageContaining(deviceLabel)
                .thenCompose(button -> pressDeviceButton(button.keycode()));
    }

    private CompletableFuture<@Nullable Void> pressDeviceButton(int keycode) {
        // Pressing the device button toggles it. This is fire-and-forget: the panel does not reliably serve a follow-up
        // page after a toggle (it reflects the new state in its next status/home re-stream), so we complete once the
        // key is transmitted rather than awaiting a page that may never come.
        //
        // Deliberately NO "return HOME" press here: KEY_HOME shares keycode 0x01 with KEY_OK, and toggling a colour
        // light off opens a 5-second "press Ok now to change colours" window during which the panel reads a 0x01 as OK
        // and cancels the turn-off (opening the colour picker instead). The panel idles back to its home/status loop on
        // its own, and every sequence already begins by navigating HOME, so the housekeeping press is unnecessary and
        // actively harmful for colour lights.
        return navigator.pressAwaitingSent(keycode);
    }
}
