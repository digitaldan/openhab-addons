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
package org.openhab.binding.aqualinkrs.internal.client.iface;

import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * The strategy each emulated control interface (keypad, three-button, touchscreen, handheld) implements to participate
 * on the RS485 bus as a panel-side device.
 * <p>
 * The implementation has two halves driven by the reader thread:
 * <ol>
 * <li>{@link #onInboundFrame(BusFrame, PanelUpdateSink)} decodes a frame addressed to this interface into domain
 * updates
 * (pushed through the {@link PanelUpdateSink}) and publishes a {@link DisplaySnapshot} to registered
 * {@link DisplayListener}s.</li>
 * <li>{@link #computeResponse(BusFrame)} synchronously computes the reply (an ack with the next queued key, or the
 * pending navigation key in programming mode). It runs on the reader thread and must be fast and non-blocking.</li>
 * </ol>
 * Keypresses are submitted from other threads via {@link #press(int)} (normal mode) or {@link #armNavigation(int)}
 * (programming mode); the synchronous {@code computeResponse} drains them as the panel polls.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface ControlInterface {

    /**
     * @return the kind of interface this is.
     */
    InterfaceKind kind();

    /**
     * @param destination the destination address of an inbound frame
     * @return {@code true} if this interface answers for {@code destination}
     */
    boolean ownsAddress(int destination);

    /**
     * Whether this interface wants to passively DECODE a frame that is <em>not</em> addressed to it (it is not
     * {@link #ownsAddress(int) owned}), without sending any reply. This lets an interface eavesdrop broadcast-style
     * status another device elicited - e.g. the iAqualink binary status the panel streams to whichever AqualinkTouch
     * device requested it - so we still see the full state even when bound to a single address that is not the one the
     * status is delivered to. Defaults to {@code false} (only owned frames are decoded).
     *
     * @param frame a frame not addressed to this interface
     * @return {@code true} to also pass it to {@link #onInboundFrame} for decoding (no response is sent)
     */
    default boolean eavesdrops(BusFrame frame) {
        return false;
    }

    /**
     * Decodes an inbound frame addressed to this interface, pushing domain updates through {@code sink} and publishing
     * a
     * {@link DisplaySnapshot} to registered {@link DisplayListener}s when the frame carries display content.
     *
     * @param frame the inbound frame (already verified to be addressed to this interface)
     * @param sink the sink to push decoded device/system updates into
     */
    void onInboundFrame(BusFrame frame, PanelUpdateSink sink);

    /**
     * Synchronously computes the reply to an inbound frame. Pops the next key from the keypress queue on a STATUS frame
     * in normal mode, or the single pending navigation key in programming mode.
     * <p>
     * Called on the reader thread immediately after the frame is received; implementations must be fast and
     * non-blocking.
     *
     * @param frame the inbound frame
     * @return the response to send (possibly {@link OutboundResponse.Silent})
     */
    OutboundResponse computeResponse(BusFrame frame);

    /**
     * Enqueues a one-shot keypress to be sent in normal mode on the next STATUS poll.
     *
     * @param keyCode the key code to send
     */
    void press(int keyCode);

    /**
     * Enters programming mode. While in programming mode the single pending-navigation slot is used instead of the
     * keypress queue.
     */
    void beginProgramming();

    /**
     * Leaves programming mode.
     */
    void endProgramming();

    /**
     * @return {@code true} if currently in programming mode.
     */
    boolean inProgramming();

    /**
     * Arms the single pending navigation key (programming mode), to be sent on the next STATUS poll.
     *
     * @param keyCode the navigation key code
     */
    void armNavigation(int keyCode);

    /**
     * Registers a listener to receive {@link DisplaySnapshot}s.
     *
     * @param listener the listener to add
     */
    void addDisplayListener(DisplayListener listener);

    /**
     * A monotonically increasing count of programming-mode navigation keys that have actually been transmitted to the
     * panel (emitted in an ack reply). A menu sequence uses this to wait until a key it armed has truly been sent
     * before
     * looking at the panel's next message - the analogue of AqualinkD's {@code waitfor_queue2empty()}. Returns 0 for
     * interfaces that do not implement programming.
     *
     * @return the number of programming keys transmitted so far
     */
    long programmingKeysSent();

    /**
     * Returns a future that completes (with {@code null}) as soon as {@link #programmingKeysSent()} rises strictly
     * above
     * {@code previousCount} - i.e. once an armed programming key has actually been transmitted to the panel. This is
     * the
     * event-driven analogue of polling {@link #programmingKeysSent()}: the future is completed inline when
     * {@link #computeResponse(BusFrame)} (on the reader thread) increments the counter, so a waiter wakes immediately
     * rather than re-checking on a timer.
     * <p>
     * If the counter is already above {@code previousCount} the returned future is already completed. Callers remain
     * responsible for their own timeout (they may attach one with {@code orTimeout}/{@code completeOnTimeout} or race a
     * scheduled task against the returned future). Interfaces without programming complete immediately.
     *
     * @param previousCount the count to wait to exceed
     * @return a future completing when {@code programmingKeysSent() > previousCount}
     */
    CompletableFuture<@Nullable Void> awaitKeySent(long previousCount);
}
