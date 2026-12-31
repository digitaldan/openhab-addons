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
package org.openhab.binding.aqualinkrs.internal.client.sequence;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.iface.ControlInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplayListener;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplaySnapshot;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.iface.OutboundResponse;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * Test double for {@link ControlInterface} that records {@code press}/{@code armNavigation}/programming-bracket calls
 * and
 * lets a test push {@link DisplaySnapshot}s into registered {@link DisplayListener}s, simulating the reader thread.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
final class FakeControlInterface implements ControlInterface {

    final List<Integer> pressed = new CopyOnWriteArrayList<>();
    final List<Integer> armed = new CopyOnWriteArrayList<>();
    final AtomicInteger beginCount = new AtomicInteger();
    final AtomicInteger endCount = new AtomicInteger();
    /** Ordered log of programming-bracket events ("begin"/"end") so tests can assert pairing and non-overlap. */
    final List<String> bracketEvents = new CopyOnWriteArrayList<>();
    private final List<DisplayListener> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean programming;

    /** Simulates the reader thread decoding a display frame and notifying listeners. */
    void pushDisplay(String line) {
        DisplaySnapshot snapshot = DisplaySnapshot.ofLine(line);
        for (DisplayListener listener : listeners) {
            listener.onDisplay(snapshot);
        }
    }

    @Override
    public InterfaceKind kind() {
        return InterfaceKind.KEYPAD;
    }

    @Override
    public boolean ownsAddress(int destination) {
        return false;
    }

    @Override
    public void onInboundFrame(BusFrame frame, PanelUpdateSink sink) {
    }

    @Override
    public OutboundResponse computeResponse(BusFrame frame) {
        return new OutboundResponse.Silent();
    }

    @Override
    public void press(int keyCode) {
        pressed.add(keyCode);
    }

    @Override
    public void beginProgramming() {
        programming = true;
        beginCount.incrementAndGet();
        bracketEvents.add("begin");
    }

    @Override
    public void endProgramming() {
        programming = false;
        endCount.incrementAndGet();
        bracketEvents.add("end");
    }

    @Override
    public boolean inProgramming() {
        return programming;
    }

    @Override
    public void armNavigation(int keyCode) {
        armed.add(keyCode);
    }

    @Override
    public void addDisplayListener(DisplayListener listener) {
        listeners.add(listener);
    }

    @Override
    public long programmingKeysSent() {
        // The fake treats every armed navigation key as immediately "sent".
        return armed.size();
    }

    @Override
    public CompletableFuture<@Nullable Void> awaitKeySent(long previousCount) {
        // Keys are "sent" as soon as they are armed, so the signal resolves whenever enough keys have been armed.
        if (armed.size() > previousCount) {
            return CompletableFuture.completedFuture(null);
        }
        // Not yet sent: complete on the next armNavigation. Simplest deterministic behaviour for the runner tests is to
        // resolve immediately, since the fake never actually drives a reader thread.
        return CompletableFuture.completedFuture(null);
    }
}
