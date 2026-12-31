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
package org.openhab.binding.aqualinkrs.internal.client;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.ack.AckFactory;
import org.openhab.binding.aqualinkrs.internal.client.equipment.EquipmentDecoderRegistry;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.FrameRead;
import org.openhab.binding.aqualinkrs.internal.client.frame.FrameReader;
import org.openhab.binding.aqualinkrs.internal.client.iface.ControlInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.OutboundResponse;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The reader-thread engine that drives the RS485 bus.
 * <p>
 * This is the clean re-expression of AqualinkD's {@code main_loop} read/dispatch/reconnect cycle ({@code aqualinkd.c})
 * sitting on top of the {@code get_packet} state machine ({@code aq_serial.c}). One daemon thread owns the link and
 * loops:
 * <ol>
 * <li>{@link FrameReader#next()} reads the next outcome off the link.</li>
 * <li>For a {@link FrameRead.Decoded} frame addressed <em>to us</em> (the active interface
 * {@link ControlInterface#ownsAddress(int) owns} the destination), the engine decodes it
 * ({@link ControlInterface#onInboundFrame}) then synchronously computes and writes the reply
 * ({@link ControlInterface#computeResponse}). The panel master polls a control device and expects its acknowledgement
 * back on the same turn, so the reply is written from <em>this</em> reader thread immediately, exactly as the C code
 * sends its ack inside the read loop. An {@link OutboundResponse.Ack} is encoded via {@link AckFactory}; an
 * {@link OutboundResponse.FullCommand} is written verbatim; {@link OutboundResponse.Silent} writes nothing.</li>
 * <li>A decoded frame <em>not</em> addressed to us is offered to the passive
 * {@link EquipmentDecoderRegistry}, mirroring {@code processPacket}'s pass to {@code processJandyPacket} /
 * {@code processPentairPacket} for traffic between the panel and other equipment.</li>
 * <li>{@link FrameRead.Idle} (a quiet bus) is normal and skipped; {@link FrameRead.Malformed} is logged at debug and
 * skipped.</li>
 * </ol>
 *
 * <h2>Connection state</h2>
 * <p>
 * The engine starts {@link GatewayConnectionState#CONNECTING}; on the first successfully decoded frame it transitions
 * to {@link GatewayConnectionState#CONNECTED}. On an {@link IOException} or EOF (a {@code -1} read surfaced as a
 * {@link FrameRead.Malformed} link error) it reports {@link GatewayConnectionState#ERROR}, then attempts to reconnect.
 *
 * <h2>Reconnect</h2>
 * <p>
 * Reconnection is delegated to an optional {@link ReopenCallback}: after a link error the engine sleeps for the
 * configured backoff and asks the callback for a fresh {@link Rs485Link}; on success it resumes reading from the new
 * link (back to {@link GatewayConnectionState#CONNECTING}); on failure it backs off and retries until {@link #stop()}.
 * When no callback is supplied (e.g. tests over a
 * {@link org.openhab.binding.aqualinkrs.internal.client.transport.LoopbackLink}
 * that cannot be re-opened), the engine simply reports {@link GatewayConnectionState#DISCONNECTED} and exits cleanly,
 * leaving reconnection to the owner.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class BusEngine {

    /**
     * Reopens the underlying link after a link error. Implementations should return a fresh, open {@link Rs485Link} or
     * throw if the link cannot currently be opened (the engine then backs off and retries).
     */
    @FunctionalInterface
    public interface ReopenCallback {
        /**
         * @return a freshly opened replacement link
         * @throws IOException if the link cannot be opened right now
         */
        Rs485Link reopen() throws IOException;
    }

    /**
     * Optional diagnostic hook: observes every decoded inbound frame and every reply written to the bus. Intended for a
     * debug/monitor mode; it must be fast and non-throwing (it runs on the reader thread).
     */
    public interface FrameTap {
        /**
         * @param frame a decoded inbound frame
         * @param ownedByActiveInterface {@code true} if the frame is addressed to the emulated interface
         */
        void inbound(BusFrame frame, boolean ownedByActiveInterface);

        /**
         * @param bytes the raw reply bytes written to the bus
         */
        void outbound(byte[] bytes);
    }

    private final Logger logger = LoggerFactory.getLogger(BusEngine.class);

    /**
     * The emulated control interfaces, in priority order. A frame addressed to an address one of them
     * {@linkplain ControlInterface#ownsAddress(int) owns} is decoded and replied to by the first such owner; a frame
     * owned by none is offered to every interface that {@linkplain ControlInterface#eavesdrops(BusFrame) eavesdrops} it
     * (decode only, no reply). This models AqualinkD running several emulated devices at once (e.g. an AllButton keypad
     * for the passive LED/circuit read plus an extended OneTouch device for programming) alongside pure passive
     * eavesdrop of the iAqualink binary status a gateway elicits.
     */
    private final List<ControlInterface> interfaces;
    private final EquipmentDecoderRegistry registry;
    private final PanelUpdateSink sink;
    private final AckFactory ackFactory = new AckFactory();
    private final @Nullable ReopenCallback reopenCallback;
    private final Duration reconnectBackoff;

    private volatile Rs485Link link;
    private volatile boolean running;
    private @Nullable Thread readerThread;
    private volatile GatewayConnectionState state = GatewayConnectionState.DISCONNECTED;
    private volatile @Nullable FrameTap frameTap;

    /**
     * How many consecutive frame-handling {@link RuntimeException}s to suppress between periodic summaries, so a
     * decoder
     * bug throwing on every frame logs once with a stack trace and then only an occasional rolled-up count rather than
     * a
     * full stack trace many times a second forever.
     */
    private static final int FRAME_ERROR_SUMMARY_INTERVAL = 1000;
    /** Count of consecutive frame-handling errors since the last successful dispatch; reset to 0 on success. */
    private int consecutiveFrameErrors;

    /**
     * Installs (or clears with {@code null}) a diagnostic {@link FrameTap}.
     *
     * @param tap the tap, or {@code null} to remove it
     */
    public void setFrameTap(@Nullable FrameTap tap) {
        this.frameTap = tap;
    }

    /**
     * Creates an engine with no reconnect capability: on a link error it reports DISCONNECTED and the reader thread
     * exits.
     *
     * @param link the link to read from and write acks to
     * @param active the control interface emulated on the bus
     * @param registry the passive equipment decoder registry for traffic not addressed to us
     * @param sink the sink decoded updates and connection-state changes are pushed to
     */
    public BusEngine(Rs485Link link, ControlInterface active, EquipmentDecoderRegistry registry, PanelUpdateSink sink) {
        this(link, active, registry, sink, null, ClientSettings.DEFAULT_RECONNECT_BACKOFF);
    }

    /**
     * Creates an engine that reconnects via {@code reopenCallback} after a link error.
     *
     * @param link the initial link
     * @param active the control interface emulated on the bus
     * @param registry the passive equipment decoder registry
     * @param sink the sink decoded updates and connection-state changes are pushed to
     * @param reopenCallback the callback used to reopen the link after an error, or {@code null} for no reconnect
     * @param reconnectBackoff how long to wait between reconnect attempts
     */
    public BusEngine(Rs485Link link, ControlInterface active, EquipmentDecoderRegistry registry, PanelUpdateSink sink,
            @Nullable ReopenCallback reopenCallback, Duration reconnectBackoff) {
        this(link, List.of(active), registry, sink, reopenCallback, reconnectBackoff);
    }

    /**
     * Creates an engine emulating several control interfaces at once (see {@link #interfaces}).
     *
     * @param link the initial link
     * @param interfaces the control interfaces to emulate, in priority order (first owner of an address wins)
     * @param registry the passive equipment decoder registry
     * @param sink the sink decoded updates and connection-state changes are pushed to
     * @param reopenCallback the callback used to reopen the link after an error, or {@code null} for no reconnect
     * @param reconnectBackoff how long to wait between reconnect attempts
     */
    public BusEngine(Rs485Link link, List<ControlInterface> interfaces, EquipmentDecoderRegistry registry,
            PanelUpdateSink sink, @Nullable ReopenCallback reopenCallback, Duration reconnectBackoff) {
        this.link = link;
        this.interfaces = List.copyOf(interfaces);
        this.registry = registry;
        this.sink = sink;
        this.reopenCallback = reopenCallback;
        this.reconnectBackoff = reconnectBackoff;
    }

    /**
     * Launches the daemon reader thread. Idempotent: a second call while running is a no-op.
     */
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        setState(GatewayConnectionState.CONNECTING);
        Thread thread = new Thread(this::runLoop, "aqualinkrs-bus-reader");
        thread.setDaemon(true);
        this.readerThread = thread;
        thread.start();
    }

    /**
     * Signals the reader thread to stop and waits briefly for it to finish. The link is not closed here; the owner
     * ({@link ClientFacade}) closes it after stopping the engine.
     */
    public void stop() {
        Thread thread;
        synchronized (this) {
            running = false;
            thread = readerThread;
            readerThread = null;
        }
        if (thread != null && !thread.equals(Thread.currentThread())) {
            thread.interrupt();
            try {
                thread.join(Duration.ofSeconds(2).toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        setState(GatewayConnectionState.DISCONNECTED);
    }

    /**
     * @return the current connection state.
     */
    public GatewayConnectionState state() {
        return state;
    }

    private void runLoop() {
        FrameReader reader = new FrameReader(link);
        while (running) {
            try {
                FrameRead read = reader.next();
                if (read instanceof FrameRead.Decoded decoded) {
                    onConnectedIfNeeded();
                    dispatch(decoded.frame());
                    // A frame was handled without throwing: clear the error run so a later one-off blip logs in full
                    // again.
                    consecutiveFrameErrors = 0;
                } else if (read instanceof FrameRead.Malformed malformed) {
                    if (malformed
                            .reason() == org.openhab.binding.aqualinkrs.internal.client.frame.MalformedReason.LINK_ERROR) {
                        // A mid-frame quiet exhaustion or EOF: treat as a link error and reconnect.
                        reader = reconnect();
                        if (reader == null) {
                            return;
                        }
                    } else {
                        logger.debug("Discarding malformed frame: {}", malformed);
                    }
                }
                // Idle(): quiet bus, normal; loop again.
            } catch (IOException e) {
                if (!running) {
                    return;
                }
                logger.debug("Link error on bus reader thread", e);
                FrameReader fresh = reconnect();
                if (fresh == null) {
                    return;
                }
                reader = fresh;
            } catch (RuntimeException e) {
                // A decoder/interface bug must not kill the reader thread silently; log and keep the bus alive. But a
                // bug that throws on every frame would otherwise spam a full stack trace many times a second forever,
                // so
                // log the stack once, then only a rolled-up summary at a fixed interval until a frame succeeds again.
                logFrameError(e);
            }
        }
    }

    /**
     * Rate-limits frame-handling error logging: the first error in a run logs at warn with the full stack trace; every
     * {@value #FRAME_ERROR_SUMMARY_INTERVAL}th subsequent consecutive error logs a one-line summary of how many were
     * suppressed (without a stack). The run is reset by a successful dispatch in {@link #runLoop()}.
     */
    private void logFrameError(RuntimeException e) {
        consecutiveFrameErrors++;
        if (consecutiveFrameErrors == 1) {
            logger.warn("Unexpected error handling a bus frame; continuing", e);
        } else if (consecutiveFrameErrors % FRAME_ERROR_SUMMARY_INTERVAL == 0) {
            logger.warn("Still failing to handle bus frames ({} consecutive errors, stack suppressed): {}",
                    consecutiveFrameErrors, e.toString());
        }
    }

    private void dispatch(BusFrame frame) {
        ControlInterface owner = ownerFor(frame.destination());
        FrameTap tap = frameTap;
        if (tap != null) {
            tap.inbound(frame, owner != null);
        }
        if (owner != null) {
            owner.onInboundFrame(frame, sink);
            OutboundResponse response = owner.computeResponse(frame);
            writeResponse(response);
        } else {
            // No emulated device owns this address. Let every interface that eavesdrops this broadcast-style status
            // decode it (e.g. the iAqualink binary status streamed to whichever AqualinkTouch device requested it)
            // without replying, then run the equipment decoders.
            for (ControlInterface iface : interfaces) {
                if (iface.eavesdrops(frame)) {
                    iface.onInboundFrame(frame, sink);
                }
            }
            registry.onFrame(frame, sink);
        }
    }

    /**
     * @return the first emulated interface that {@linkplain ControlInterface#ownsAddress(int) owns} {@code destination}
     *         (the device the master is addressing), or {@code null} when no emulated device owns it (a frame bound for
     *         another device on the bus, decoded passively via {@link ControlInterface#eavesdrops(BusFrame)}).
     */
    private @Nullable ControlInterface ownerFor(int destination) {
        for (ControlInterface iface : interfaces) {
            if (iface.ownsAddress(destination)) {
                return iface;
            }
        }
        return null;
    }

    private void writeResponse(OutboundResponse response) {
        byte[] bytes;
        if (response instanceof OutboundResponse.Ack ack) {
            bytes = ackFactory.ack(ack.ackTypeByte(), ack.command());
        } else if (response instanceof OutboundResponse.FullCommand full) {
            bytes = full.frameBytes();
        } else {
            // Silent: nothing to write.
            return;
        }
        FrameTap tap = frameTap;
        if (tap != null) {
            tap.outbound(bytes);
        }
        try {
            link.write(bytes, 0, bytes.length);
        } catch (IOException e) {
            // The write half failed; the next read will surface the link error and trigger reconnect.
            logger.debug("Failed to write reply to the panel", e);
        }
    }

    private void onConnectedIfNeeded() {
        if (state != GatewayConnectionState.CONNECTED) {
            setState(GatewayConnectionState.CONNECTED);
        }
    }

    /**
     * Handles a link error: reports ERROR, then either reopens via the callback (returning a fresh reader) or, with no
     * callback, reports DISCONNECTED and returns {@code null} so the loop exits.
     *
     * @return a {@link FrameReader} over a freshly reopened link, or {@code null} to stop the loop
     */
    private @Nullable FrameReader reconnect() {
        setState(GatewayConnectionState.ERROR);
        ReopenCallback callback = reopenCallback;
        if (callback == null) {
            setState(GatewayConnectionState.DISCONNECTED);
            return null;
        }
        while (running) {
            if (!sleepBackoff()) {
                return null;
            }
            try {
                Rs485Link fresh = callback.reopen();
                this.link = fresh;
                setState(GatewayConnectionState.CONNECTING);
                logger.debug("Reconnected to the panel bus");
                return new FrameReader(fresh);
            } catch (IOException e) {
                logger.debug("Reconnect attempt failed; backing off", e);
            }
        }
        return null;
    }

    /**
     * Sleeps the reconnect backoff, returning {@code false} if interrupted/stopped so the caller bails out.
     */
    private boolean sleepBackoff() {
        try {
            Thread.sleep(reconnectBackoff.toMillis());
            return running;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void setState(GatewayConnectionState newState) {
        if (state != newState) {
            state = newState;
            sink.onConnectionState(newState);
        }
    }
}
