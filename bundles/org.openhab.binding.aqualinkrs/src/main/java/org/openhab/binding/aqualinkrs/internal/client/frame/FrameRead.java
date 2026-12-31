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
package org.openhab.binding.aqualinkrs.internal.client.frame;

import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The outcome of a single {@link FrameReader#next()} call: exactly one decoded frame, an idle (quiet-bus) signal, or a
 * malformed-frame report.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public sealed interface FrameRead permits FrameRead.Decoded, FrameRead.Idle, FrameRead.Malformed {

    /**
     * A successfully decoded frame.
     *
     * @param frame the decoded frame
     */
    record Decoded(BusFrame frame) implements FrameRead {
    }

    /**
     * The bus was quiet: the read timed out between frames. This is normal, not an error.
     */
    record Idle() implements FrameRead {
    }

    /**
     * A frame could not be decoded.
     *
     * @param reason why decoding failed
     * @param partial the partial bytes collected (best effort), for logging
     */
    record Malformed(MalformedReason reason, byte[] partial) implements FrameRead {

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            return obj instanceof Malformed other && reason == other.reason && Arrays.equals(partial, other.partial);
        }

        @Override
        public int hashCode() {
            return 31 * reason.hashCode() + Arrays.hashCode(partial);
        }

        @Override
        public String toString() {
            return "Malformed[" + reason + ", partial=" + Arrays.toString(partial) + "]";
        }
    }
}
