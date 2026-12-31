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

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;

/**
 * Shared iAqualinkTouch page-navigation primitive: presses a key and waits for an expected page to finish loading,
 * tolerating intervening page re-streams. This is the clean re-expression of the {@code send_aqt_cmd} +
 * {@code waitfor_iaqt_nextPage} idiom that every {@code goto_iaqt_page} branch in AqualinkD's
 * {@code iaqtouch_aq_programmer.c} is built from, factored out so the read ({@link IaqTouchGetSetpointsSequence}) and
 * write sequences share one implementation.
 * <p>
 * The panel does not switch pages atomically: when a key is pressed it may still be re-streaming the page it was
 * already
 * showing, so one or more intervening {@code PAGE_END} frames for other pages can arrive before the target page. Each
 * navigation step therefore consumes page-loads until the expected page id appears or an overall budget elapses, rather
 * than failing on the first non-matching page (the daemon tolerates the same churn).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class IaqTouchNavigator {

    /** Overall budget to reach a target page; the panel re-streams intervening pages, so allow several to pass. */
    private static final Duration PAGE_BUDGET = Duration.ofSeconds(10);
    /**
     * Longer budget for {@link #awaitPage} waits that follow an action which makes the panel go quiet for several
     * seconds before serving the target page - notably pressing an off colour light's button, which turns the light on
     * (a multi-second "cycling to colour" transient) before the colour-light page appears.
     */
    private static final Duration PAGE_BUDGET_LONG = Duration.ofSeconds(20);
    /** Per-page-load wait; one PAGE_END must arrive within this or navigation is considered stalled. */
    private static final Duration PAGE_TIMEOUT = Duration.ofSeconds(5);
    /** Budget for a fire-and-forget key to be transmitted on the panel's next poll. */
    private static final Duration KEY_SENT_TIMEOUT = Duration.ofSeconds(5);

    /**
     * Maximum number of page re-streams to inspect when searching the Devices list for a button. The panel
     * <em>auto-cycles</em> its device pages (e.g. the primary equipment page and the OneTouch-macros continuation)
     * while
     * the Devices view is open, so the search re-checks each page the panel serves as it cycles, rather than taking a
     * single (racy) snapshot. Generous enough to cover several full cycles; pages arrive sub-second so this is quick.
     */
    private static final int MAX_DEVICE_PAGE_VIEWS = 12;

    private final IaqTouchInterface touch;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;

    /**
     * @param touch the emulated touchscreen interface to drive
     * @param scheduler the scheduler used to bound each page-load wait
     */
    public IaqTouchNavigator(IaqTouchInterface touch, ScheduledExecutorService scheduler) {
        this(touch, scheduler, Clock.systemUTC());
    }

    IaqTouchNavigator(IaqTouchInterface touch, ScheduledExecutorService scheduler, Clock clock) {
        this.touch = touch;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    /**
     * Registers the page-arrival wait <em>before</em> queueing the key (so a fast PAGE_END cannot be missed), queues
     * the
     * key for the panel's next poll, then waits for the expected page to load (skipping any intervening pages).
     *
     * @param key the key to press (a {@code KEY_*} navigation key or a page button's keycode)
     * @param expectedPage the page id that must load for the step to succeed
     * @return a future completing when the expected page has loaded, or exceptionally on timeout
     */
    public CompletableFuture<@Nullable Void> press(int key, int expectedPage) {
        return pressForAny(key, expectedPage);
    }

    /**
     * As {@link #press(int, int)}, but succeeds when any of {@code acceptedPages} loads, accommodating pages with
     * revision-specific ids (e.g. the Devices page).
     *
     * @param key the key to press
     * @param acceptedPages the page ids any of which satisfies the step
     * @return a future completing when one of the accepted pages has loaded, or exceptionally on timeout
     */
    public CompletableFuture<@Nullable Void> pressForAny(int key, int... acceptedPages) {
        long deadlineMillis = clock.millis() + PAGE_BUDGET.toMillis();
        CompletableFuture<Integer> arrived = touch.awaitNextPage(PAGE_TIMEOUT, scheduler);
        touch.press(key);
        return awaitOneOf(arrived, acceptedPages, deadlineMillis);
    }

    /**
     * Presses {@code key} and waits for the next page (any id) to finish loading, returning its id. Used after pressing
     * a button on a page where the panel re-renders the same (or an edit) page rather than navigating to a distinct
     * one.
     *
     * @param key the key to press
     * @return a future completing with the id of the next page that loads, or exceptionally on timeout
     */
    public CompletableFuture<Integer> pressAwaitingAnyPage(int key) {
        CompletableFuture<Integer> arrived = touch.awaitNextPage(PAGE_TIMEOUT, scheduler);
        touch.press(key);
        return arrived;
    }

    /**
     * Waits for the next page (any id) to finish loading without pressing a key first, returning its id. Used to absorb
     * the panel's re-render after a queued control command is sent.
     *
     * @return a future completing with the id of the next page that loads, or exceptionally on timeout
     */
    public CompletableFuture<Integer> awaitNextPage() {
        return touch.awaitNextPage(PAGE_TIMEOUT, scheduler);
    }

    /**
     * Waits for one of {@code acceptedPages} to finish loading <em>without</em> pressing a key first, tolerating
     * intervening page re-streams until one of the targets arrives or the budget elapses. Used after a press whose
     * follow-on page the panel serves on its own (e.g. the colour-light page that appears after dismissing the
     * "change colour while on?" popup).
     *
     * @param acceptedPages the page ids any of which satisfies the wait
     * @return a future completing when one of the accepted pages has loaded, or exceptionally on timeout
     */
    public CompletableFuture<@Nullable Void> awaitPage(int... acceptedPages) {
        long deadlineMillis = clock.millis() + PAGE_BUDGET_LONG.toMillis();
        return awaitOneOf(touch.awaitNextPage(PAGE_TIMEOUT, scheduler), acceptedPages, deadlineMillis);
    }

    /**
     * Presses a key and completes once it has actually been transmitted to the panel (on its next poll),
     * <em>without</em>
     * waiting for any page. This is the correct primitive for a fire-and-forget device toggle: pressing the device's
     * button toggles it, but the panel does not reliably serve a follow-up page - it simply reflects the new state in
     * its
     * next status/home re-stream - so awaiting a page here would intermittently time out even though the toggle was
     * sent.
     *
     * @param key the key to press
     * @return a future completing when the key has been transmitted, or exceptionally if it is not sent within the
     *         budget
     */
    public CompletableFuture<@Nullable Void> pressAwaitingSent(int key) {
        long before = touch.programmingKeysSent();
        CompletableFuture<@Nullable Void> sent = touch.awaitKeySent(before);
        touch.press(key);
        CompletableFuture<@Nullable Void> timeout = new CompletableFuture<>();
        ScheduledFuture<?> task = scheduler.schedule(
                () -> timeout.completeExceptionally(new TimeoutException(
                        String.format("iAqualinkTouch key 0x%02x was not transmitted in time", key))),
                KEY_SENT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        return sent.applyToEither(timeout, x -> x).whenComplete((r, e) -> task.cancel(false));
    }

    /**
     * Navigates {@code HOME -> DEVICES} and walks the (possibly multi-page) Devices list until the button whose label
     * starts with {@code deviceLabel} is found, leaving that Devices page current so a follow-up
     * {@link IaqTouchInterface#findButtonKeycode(String)} / {@link IaqTouchInterface#isButtonOn(String)} reads it. This
     * is the clean re-expression of the blueprint's "go to Devices page, if button not found and a next-page arrow
     * exists, press {@code KEY_IAQTCH_NEXT_PAGE} and look again" loop. Large panels spill the device list across up to
     * {@link #MAX_DEVICE_PAGES} pages, so lights and aux circuits beyond the first page are only reachable this way.
     *
     * @param deviceLabel the device's button label prefix (e.g. {@code "Pool Light"})
     * @return a future yielding the keycode that presses the device's button, or failing if it is not on any Devices
     *         page
     */
    public CompletableFuture<DeviceButton> openDevicePageContaining(String deviceLabel) {
        // Land deterministically on the PRIMARY Devices page (0x36 / its revision alt), NOT the continuation pages: the
        // panel cycles its device-list pages while the view is open, so accepting any of them here would race and could
        // start the search on the wrong page (e.g. the OneTouch-macros continuation, which has no equipment buttons),
        // missing devices that are actually on the primary page. From the primary page searchDevicePages walks forward.
        return press(IaqTouchInterface.KEY_HOME, IaqTouchInterface.PAGE_HOME)
                .thenCompose(ignored -> pressForAny(IaqTouchInterface.KEY_DEVICES, IaqTouchInterface.PAGE_DEVICES,
                        IaqTouchInterface.PAGE_DEVICES_ALT))
                .thenCompose(ignored -> searchDevicePages(deviceLabel, MAX_DEVICE_PAGE_VIEWS));
    }

    /**
     * Navigates {@code HOME -> DEVICES} and walks through every Devices page so each one's buttons are decoded into
     * device on/off state. Used by the periodic state poll: this panel does not push device on/off passively (only the
     * home-status temps and the passively-decoded equipment frames), so the device states must be harvested by actively
     * visiting the Devices pages - mirroring AqualinkD's iAqTouch poll loop, which requests the device pages then
     * returns to status.
     *
     * @return a future completing once the Devices pages have been visited (best-effort; a quiet page is tolerated)
     */
    public CompletableFuture<@Nullable Void> visitDevicePages() {
        return press(IaqTouchInterface.KEY_HOME, IaqTouchInterface.PAGE_HOME)
                .thenCompose(ignored -> pressForAny(IaqTouchInterface.KEY_DEVICES, IaqTouchInterface.PAGE_DEVICES,
                        IaqTouchInterface.PAGE_DEVICES_ALT))
                .thenCompose(ignored -> walkDevicePages(MAX_DEVICE_PAGE_VIEWS));
    }

    private CompletableFuture<@Nullable Void> walkDevicePages(int remaining) {
        // The current page's buttons were already decoded on load (finishPage -> emitButtonState). Advance to the next
        // continuation page only while one exists, so every device page is visited and decoded.
        if (remaining <= 1 || !touch.hasNextDevicePage()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Integer> arrived = touch.awaitNextPage(PAGE_TIMEOUT, scheduler);
        touch.press(IaqTouchInterface.KEY_NEXT_PAGE);
        return arrived.handle((page, error) -> page).thenCompose(ignored -> walkDevicePages(remaining - 1));
    }

    /**
     * Reliably loads the OneTouch page so its scenes are (re)published, re-pressing
     * {@link IaqTouchInterface#KEY_ONETOUCH
     * KEY_ONETOUCH} until the page has actually rendered its scene buttons. Used to discover scenes and read back their
     * state - the panel never pushes them.
     *
     * @return a future completing once the OneTouch page's scenes have been decoded
     */
    public CompletableFuture<@Nullable Void> loadOneTouchPage() {
        return press(IaqTouchInterface.KEY_HOME, IaqTouchInterface.PAGE_HOME)
                .thenCompose(ignored -> pollOneTouchUntil(touch::hasOneTouchScenes, MAX_DEVICE_PAGE_VIEWS,
                        "iAqualinkTouch did not serve any OneTouch scenes"));
    }

    /**
     * Repeatedly shows the OneTouch page (re-pressing {@code KEY_ONETOUCH} when not on it) until {@code ready} holds or
     * the view budget is exhausted. Handles both a dropped nav keypress (re-press) and an early/partial OneTouch render
     * with no buttons yet (keep waiting until the scenes appear). The OneTouch page flips back to Home immediately, so
     * a
     * single press-and-check is unreliable.
     */
    private CompletableFuture<@Nullable Void> pollOneTouchUntil(java.util.function.BooleanSupplier ready,
            int viewsRemaining, String failureMessage) {
        if (ready.getAsBoolean()) {
            return CompletableFuture.completedFuture(null);
        }
        if (viewsRemaining <= 1) {
            return CompletableFuture.failedFuture(new IllegalStateException(failureMessage));
        }
        CompletableFuture<Integer> arrived = touch.awaitNextPage(PAGE_TIMEOUT, scheduler);
        if (touch.currentPageId() != IaqTouchInterface.PAGE_ONETOUCH) {
            touch.press(IaqTouchInterface.KEY_ONETOUCH);
        }
        return arrived.handle((page, error) -> page)
                .thenCompose(ignored -> pollOneTouchUntil(ready, viewsRemaining - 1, failureMessage));
    }

    /**
     * A device button located on the Devices list: its keycode and whether it is currently on. Both are captured from
     * the same page snapshot at the moment the button is found, so a caller (e.g. the colour-mode sequence, which must
     * know whether to dismiss the "change colour while on?" popup) gets a consistent reading rather than re-querying a
     * page that may have cycled.
     *
     * @param keycode the keycode that presses the button
     * @param on whether the button reports a non-off state
     */
    public record DeviceButton(int keycode, boolean on) {
    }

    private CompletableFuture<DeviceButton> searchDevicePages(String deviceLabel, int viewsRemaining) {
        int keycode = touch.findButtonKeycode(deviceLabel);
        if (keycode != IaqTouchInterface.NO_BUTTON) {
            // Read the on-state from the same page view that just yielded the keycode (back-to-back, no I/O between).
            return CompletableFuture.completedFuture(new DeviceButton(keycode, touch.isButtonOn(deviceLabel)));
        }
        if (viewsRemaining <= 1) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "iAqualinkTouch Devices list has no '" + deviceLabel + "' button on any page"));
        }
        // The button is not on the page currently in view. Register a wait for the next page-load first, then nudge the
        // list forward with NEXT_PAGE if this page advertises a "next page" arrow (manual pagination); on panels that
        // auto-cycle their device pages no nudge is needed and the next page arrives on its own. Re-check on each page
        // the panel serves until the button appears or the view budget is exhausted - this tolerates the panel cycling
        // pages underneath us (a single snapshot of "the Devices page" races with that cycling).
        CompletableFuture<Integer> arrived = touch.awaitNextPage(PAGE_TIMEOUT, scheduler);
        if (touch.hasNextDevicePage()) {
            touch.press(IaqTouchInterface.KEY_NEXT_PAGE);
        }
        // handle (not thenCompose) so a quiet gap - the panel can go silent for seconds while busy, e.g. mid
        // "cycling to colour" - is just another consumed view rather than a hard failure; we re-check the page on the
        // next iteration once streaming resumes, until the button appears or the view budget is exhausted.
        return arrived.handle((page, error) -> page)
                .thenCompose(ignored -> searchDevicePages(deviceLabel, viewsRemaining - 1));
    }

    private CompletableFuture<@Nullable Void> awaitOneOf(CompletableFuture<Integer> arrived, int[] acceptedPages,
            long deadlineMillis) {
        // Use handle (not thenCompose) so a single page-load that times out does NOT fail the whole step: the panel
        // goes quiet for several seconds during some transitions (e.g. turning a colour light on before serving its
        // colour page), longer than one PAGE_TIMEOUT. As long as the overall budget remains, keep waiting for the next
        // page; only give up when the budget is exhausted. A null page here means the inner wait timed out.
        return arrived.handle((page, error) -> page).thenCompose(page -> {
            if (page != null) {
                for (int accepted : acceptedPages) {
                    if (page == accepted) {
                        return CompletableFuture.completedFuture(null);
                    }
                }
            }
            if (clock.millis() >= deadlineMillis) {
                return CompletableFuture.failedFuture(new TimeoutException(
                        String.format("iAqualinkTouch did not reach an expected page within budget (last loaded %s)",
                                page == null ? "none" : String.format("0x%02x", page))));
            }
            // Wrong (intervening) page or a quiet gap; keep waiting for the next one until a target arrives or the
            // budget runs out.
            return awaitOneOf(touch.awaitNextPage(PAGE_TIMEOUT, scheduler), acceptedPages, deadlineMillis);
        });
    }
}
