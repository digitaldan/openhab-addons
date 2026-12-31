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
import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * An immutable snapshot of the decoded panel display at a point in time, against which the menu-sequence runner matches
 * predicates while navigating panel menus.
 * <p>
 * Kept deliberately generic - a flat list of text lines plus a timestamp - so all four control interfaces can populate
 * it: the AllButton keypad emits a single 16-character line, while the touchscreen and PDA emit several.
 *
 * @param lines the display lines, top to bottom
 * @param timestamp when this snapshot was captured
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record DisplaySnapshot(List<String> lines, Instant timestamp) {

    public DisplaySnapshot {
        lines = List.copyOf(lines);
    }

    /**
     * Builds a single-line snapshot stamped at {@link Instant#now()}.
     *
     * @param line the only display line
     * @return a one-line snapshot
     */
    public static DisplaySnapshot ofLine(String line) {
        return new DisplaySnapshot(List.of(line), Instant.now());
    }

    /**
     * @param substring the text to search for
     * @return {@code true} if any line contains {@code substring}
     */
    public boolean contains(String substring) {
        return lines.stream().anyMatch(line -> line.contains(substring));
    }

    /**
     * @param index the zero-based line index
     * @return the line at {@code index}, or empty if out of range
     */
    public Optional<String> line(int index) {
        if (index < 0 || index >= lines.size()) {
            return Optional.empty();
        }
        return Optional.of(lines.get(index));
    }

    /**
     * @return all lines joined with newlines.
     */
    public String text() {
        return String.join("\n", lines);
    }
}
