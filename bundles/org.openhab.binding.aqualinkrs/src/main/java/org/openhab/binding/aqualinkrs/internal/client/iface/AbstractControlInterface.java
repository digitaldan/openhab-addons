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

import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.ack.AckMode;
import org.openhab.binding.aqualinkrs.internal.client.ack.KeypressQueue;
import org.openhab.binding.aqualinkrs.internal.client.ack.PendingNavigationCommand;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base class for {@link ControlInterface} implementations. It owns the shared response machinery - the
 * {@link KeypressQueue}, the {@link PendingNavigationCommand}, the programming-mode flag and the
 * {@link DisplayListener}
 * list - and implements {@link #computeResponse(BusFrame)} by selecting between the queue (normal mode) and the pending
 * slot (programming mode) and building the ack via the {@link #ackModeFor(BusFrame)} policy.
 * <p>
 * Subclasses implement only
 * {@link #onInboundFrame(BusFrame, org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink)}
 * (decode) and {@link #ackModeFor(BusFrame)} / {@link #isStatusFrame(BusFrame)} (the ack policy), and may publish
 * decoded display content via {@link #publishDisplay(DisplaySnapshot)}.
 * <p>
 * This mirrors the AllButton path in AqualinkD: {@code caculate_ack_packet} chooses the ack type from the inbound
 * command and calls {@code pop_allb_cmd}, which itself selects between {@code _allb_pgm_command} (programming) and the
 * {@code _allb_commands} queue (normal), only ever consuming on {@code CMD_STATUS}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public abstract class AbstractControlInterface implements ControlInterface {

    /** The {@code CMD_STATUS} command code from {@code aq_serial.h}. */
    protected static final int CMD_STATUS = 0x02;
    /** The {@code CMD_MSG} command code from {@code aq_serial.h}. */
    protected static final int CMD_MSG = 0x03;
    /** The {@code CMD_MSG_LONG} command code from {@code aq_serial.h}. */
    protected static final int CMD_MSG_LONG = 0x04;
    /** The {@code CMD_MSG_LOOP_ST} command code from {@code aq_serial.h}. */
    protected static final int CMD_MSG_LOOP_ST = 0x08;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    /** Sentinel meaning "answer for the whole address range" (no single bound address). */
    public static final int NO_BOUND_ADDRESS = -1;

    private final InterfaceKind kind;
    private final AddressRange addressRange;
    private final int boundAddress;
    private final KeypressQueue keypressQueue = new KeypressQueue();
    private final PendingNavigationCommand pendingNavigation = new PendingNavigationCommand();
    private final AtomicBoolean programming = new AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicLong programmingKeysSent = new java.util.concurrent.atomic.AtomicLong();
    private final List<DisplayListener> displayListeners = new CopyOnWriteArrayList<>();

    /**
     * Outstanding {@link #awaitKeySent(long)} waiters, each completed once {@link #programmingKeysSent} rises above its
     * threshold. Registered from sequence threads and completed inline from the reader thread in
     * {@link #bumpKeysSent()}
     * (a {@link ConcurrentLinkedQueue} so both sides are lock-free and no lock is held across a future completion).
     */
    private final ConcurrentLinkedQueue<KeySentWaiter> keySentWaiters = new ConcurrentLinkedQueue<>();

    /**
     * @param kind the interface kind
     * @param addressRange the address range this interface answers for
     */
    protected AbstractControlInterface(InterfaceKind kind, AddressRange addressRange) {
        this(kind, addressRange, NO_BOUND_ADDRESS);
    }

    /**
     * @param kind the interface kind
     * @param addressRange the address range this interface answers for
     * @param boundAddress a single address to answer for (must be within {@code addressRange}), or
     *            {@link #NO_BOUND_ADDRESS} to answer for the whole range. Binding to one address is required when a
     *            real
     *            device already occupies another address in the range (e.g. a physical AqualinkTouch at 0x33), so we
     *            only ever ack an unused slot and never collide with it.
     */
    protected AbstractControlInterface(InterfaceKind kind, AddressRange addressRange, int boundAddress) {
        this.kind = kind;
        this.addressRange = addressRange;
        this.boundAddress = boundAddress;
    }

    @Override
    public final InterfaceKind kind() {
        return kind;
    }

    @Override
    public boolean ownsAddress(int destination) {
        if (boundAddress != NO_BOUND_ADDRESS) {
            return destination == boundAddress;
        }
        return addressRange.contains(destination);
    }

    @Override
    public final void press(int keyCode) {
        keypressQueue.offer(keyCode);
    }

    /**
     * @return the number of normal-mode keys queued but not yet sent
     */
    public final int pendingPresses() {
        return keypressQueue.size();
    }

    /**
     * Drops normal-mode keys that have not been sent yet.
     */
    public final void clearPresses() {
        keypressQueue.clear();
    }

    @Override
    public final void beginProgramming() {
        // A key that timed out in an earlier session must not be sent in this one.
        pendingNavigation.clear();
        programming.set(true);
    }

    @Override
    public final void endProgramming() {
        programming.set(false);
    }

    @Override
    public final boolean inProgramming() {
        return programming.get();
    }

    @Override
    public final void armNavigation(int keyCode) {
        pendingNavigation.arm(keyCode);
    }

    @Override
    public final void addDisplayListener(DisplayListener listener) {
        displayListeners.add(listener);
    }

    @Override
    public final long programmingKeysSent() {
        return programmingKeysSent.get();
    }

    @Override
    public final CompletableFuture<@Nullable Void> awaitKeySent(long previousCount) {
        CompletableFuture<@Nullable Void> future = new CompletableFuture<>();
        if (programmingKeysSent.get() > previousCount) {
            future.complete(null);
            return future;
        }
        KeySentWaiter waiter = new KeySentWaiter(previousCount, future);
        keySentWaiters.add(waiter);
        // Recheck after registering: a bump could have happened between the fast-path read and add(), so we must not
        // miss it (the bump traversal and this add are both on the lock-free queue).
        if (programmingKeysSent.get() > previousCount && keySentWaiters.remove(waiter)) {
            future.complete(null);
        }
        return future;
    }

    /**
     * Increments the transmitted-key counter and completes every {@link #awaitKeySent(long)} waiter whose threshold has
     * now been crossed. Called only from {@link #computeResponse(BusFrame)} on the reader thread; completions are run
     * outside any lock (the queue is lock-free) so a waiter's continuation never executes under a held monitor.
     */
    private void bumpKeysSent() {
        long now = programmingKeysSent.incrementAndGet();
        for (Iterator<KeySentWaiter> it = keySentWaiters.iterator(); it.hasNext();) {
            KeySentWaiter waiter = it.next();
            if (now > waiter.threshold) {
                it.remove();
                waiter.future.complete(null);
            }
        }
    }

    /** One outstanding {@link #awaitKeySent(long)} request: completes when the counter exceeds {@link #threshold}. */
    private static final class KeySentWaiter {
        private final long threshold;
        private final CompletableFuture<@Nullable Void> future;

        private KeySentWaiter(long threshold, CompletableFuture<@Nullable Void> future) {
            this.threshold = threshold;
            this.future = future;
        }
    }

    @Override
    public OutboundResponse computeResponse(BusFrame frame) {
        boolean status = isStatusFrame(frame);

        if (programming.get()) {
            // Programming mode: advance the resend watchdog, reset it on the expected message replies, and otherwise
            // emit the single pending navigation key (only on STATUS). Mirrors the programming branch of pop_allb_cmd.
            if (isMessageFrame(frame)) {
                pendingNavigation.noteExpectedReply();
            }
            int resend = pendingNavigation.resendIfStalled();
            if (resend != KeypressQueue.NO_KEY) {
                bumpKeysSent();
                return new OutboundResponse.Ack(ackTypeByte(frame), resend);
            }
            int key = pendingNavigation.takeOnStatus(status);
            if (key != KeypressQueue.NO_KEY) {
                bumpKeysSent();
            }
            return new OutboundResponse.Ack(ackTypeByte(frame), key);
        }

        // Normal mode: pop the next queued key, but only on STATUS frames. Bump the transmitted-key counter when a key
        // actually goes out so an awaitKeySent(...) waiter can observe it (mirrors waitfor_iaqt_queue2empty seeing the
        // panel pop the key on its CMD_IAQ_POLL); the touchscreen drives setpoint writes through this normal-mode path.
        int key = keypressQueue.pollOnStatus(status);
        if (key != KeypressQueue.NO_KEY) {
            bumpKeysSent();
        }
        return new OutboundResponse.Ack(ackTypeByte(frame), key);
    }

    /**
     * Publishes a display snapshot to every registered {@link DisplayListener}. Listener exceptions are logged and
     * swallowed so one bad listener cannot break decoding.
     *
     * @param snapshot the snapshot to publish
     */
    protected final void publishDisplay(DisplaySnapshot snapshot) {
        for (DisplayListener listener : displayListeners) {
            try {
                listener.onDisplay(snapshot);
            } catch (RuntimeException e) {
                logger.warn("Display listener threw", e);
            }
        }
    }

    /**
     * Convenience to publish a single-line display snapshot stamped now.
     *
     * @param line the display line
     */
    protected final void publishDisplayLine(String line) {
        publishDisplay(new DisplaySnapshot(List.of(line), Instant.now()));
    }

    /**
     * @param frame the inbound frame
     * @return {@code true} if {@code frame} is a {@code CMD_STATUS} frame (the only type that consumes a queued key)
     */
    protected boolean isStatusFrame(BusFrame frame) {
        return frame.command() == CMD_STATUS;
    }

    /**
     * @param frame the inbound frame
     * @return {@code true} if {@code frame} is a message frame ({@code CMD_MSG}/{@code CMD_MSG_LONG}/
     *         {@code CMD_MSG_LOOP_ST}) that satisfies the programming-mode resend watchdog
     */
    protected boolean isMessageFrame(BusFrame frame) {
        int cmd = frame.command();
        return cmd == CMD_MSG || cmd == CMD_MSG_LONG || cmd == CMD_MSG_LOOP_ST;
    }

    /**
     * The ack-type policy for a given inbound frame, mirroring the per-interface ack-type selection in
     * {@code caculate_ack_packet}.
     *
     * @param frame the inbound frame
     * @return the ack mode to reply with
     */
    protected abstract AckMode ackModeFor(BusFrame frame);

    /**
     * The raw ack-type byte to reply with. Defaults to the {@link #ackModeFor(BusFrame)} mode's byte (the 0x8x family
     * used by the keypad/OneTouch interfaces). Interfaces whose base ack type is outside that family - the touchscreen
     * (0x00) and the handheld/PDA (0x40) - override this to return their own base byte (optionally OR-ing in the
     * screen-busy bits from {@link #ackModeFor(BusFrame)} where the blueprint does).
     *
     * @param frame the inbound frame
     * @return the ack-type byte to place in the reply
     */
    protected int ackTypeByte(BusFrame frame) {
        return ackModeFor(frame).typeByte();
    }
}
