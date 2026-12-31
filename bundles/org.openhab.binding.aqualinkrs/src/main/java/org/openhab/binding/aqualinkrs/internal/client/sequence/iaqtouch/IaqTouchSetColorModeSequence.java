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
 * iAqualinkTouch navigation that selects a colour/show mode for a colour light, the clean re-expression of
 * {@code set_aqualink_iaqtouch_light_colormode} from AqualinkD's {@code iaqtouch_aq_programmer.c}.
 * <p>
 * The flow is button navigation only (no numeric control command) across the Devices page and the colour-light mode
 * page:
 * <ol>
 * <li>navigate {@code HOME -> DEVICES} so the per-light buttons (label, keycode and on/off state) are known;</li>
 * <li>press the light's button keycode (this opens the colour-mode picker; if the light is already on, the panel first
 * raises a "change colour while on?" popup that must be dismissed with {@code OK});</li>
 * <li>wait for the colour-light page ({@link IaqTouchInterface#PAGE_COLOR_LIGHT}) whose buttons are the mode catalog
 * the panel actually serves for this light;</li>
 * <li>find the mode button whose label matches the requested mode name and press its grid keycode plus
 * {@link IaqTouchInterface#COLOR_LIGHT_KEY_OFFSET} (the blueprint's {@code pButton->keycode + IAQ_COLOR_LIGHT_OFFSET}),
 * then absorb the panel's "cycling to chosen colour" popup re-render.</li>
 * </ol>
 * Selecting by the mode's <em>display name</em> (rather than a positional index into a guessed family catalog) mirrors
 * the blueprint's {@code iaqtFindButtonByLabel(mode_name)} lookup and is robust to the panel ordering its colour
 * buttons
 * differently from any pre-baked catalog: the colour page is the authoritative source of the modes available for this
 * particular light. The panel does not report the current colour mode passively, so the current mode is unknown until
 * one is selected (consistent with AqualinkD over the touchscreen).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchSetColorModeSequence {

    private final IaqTouchInterface touch;
    private final IaqTouchNavigator navigator;
    private final String deviceLabel;
    private final String modeName;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     * @param deviceLabel the light's button label as shown on the Devices page (e.g. {@code "Pool Light"})
     * @param modeName the display name of the mode to select, matched against the colour page's button labels (empty
     *            when the sequence is used only to {@link #openColorPage() reach the colour page} for inspection)
     */
    public IaqTouchSetColorModeSequence(IaqTouchInterface touch, ScheduledExecutorService scheduler, String deviceLabel,
            String modeName) {
        this.touch = touch;
        this.navigator = new IaqTouchNavigator(touch, scheduler);
        this.deviceLabel = deviceLabel;
        this.modeName = modeName;
    }

    /**
     * Runs the colour-mode selection.
     *
     * @return a future completing once the mode button has been pressed (and the panel's popup re-render absorbed), or
     *         exceptionally if the light or mode button cannot be found or a page does not arrive in time
     */
    public CompletableFuture<@Nullable Void> run() {
        return openColorPage().thenCompose(ignored -> selectMode());
    }

    /**
     * Navigates {@code HOME -> DEVICES}, presses the light's Devices-page button to open the colour-mode picker
     * (dismissing the "change colour while on?" popup with {@code OK} when the light is already on), then waits for the
     * colour-light page to load. Exposed so a diagnostic can reach the page and read its catalog without selecting a
     * mode.
     *
     * @return a future completing when the colour-light page has loaded
     */
    public CompletableFuture<@Nullable Void> openColorPage() {
        return navigator.openDevicePageContaining(deviceLabel).thenCompose(this::pressLightButton);
    }

    private CompletableFuture<@Nullable Void> pressLightButton(IaqTouchNavigator.DeviceButton light) {
        CompletableFuture<@Nullable Void> pressed = navigator.pressAwaitingSent(light.keycode());
        if (light.on()) {
            // The light is already on, so the panel raises a confirmation popup ("change colour while on?") before
            // serving the colour page; press OK to dismiss it, mirroring the blueprint's extra
            // send_aqt_cmd(KEY_IAQTCH_OK). The on-state is captured atomically with the keycode (see DeviceButton) so
            // it
            // is not lost to the panel cycling its device pages.
            pressed = pressed.thenCompose(ignored -> navigator.pressAwaitingSent(IaqTouchInterface.KEY_OK));
        }
        return pressed.thenCompose(ignored -> navigator.awaitPage(IaqTouchInterface.PAGE_COLOR_LIGHT));
    }

    /**
     * Finds the colour-page button whose label matches the requested mode name and presses it (grid keycode offset by
     * {@link IaqTouchInterface#COLOR_LIGHT_KEY_OFFSET} as the panel requires for colour-page selections), then absorbs
     * the panel's popup re-render acknowledging it.
     */
    private CompletableFuture<@Nullable Void> selectMode() {
        int keycode = touch.findButtonKeycode(modeName);
        if (keycode == IaqTouchInterface.NO_BUTTON) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "iAqualinkTouch colour-light page has no '" + modeName + "' mode button"));
        }
        // The colour-page mode buttons are pressed with the grid keycode plus the colour offset.
        return navigator.pressAwaitingSent(keycode + IaqTouchInterface.COLOR_LIGHT_KEY_OFFSET);
    }
}
