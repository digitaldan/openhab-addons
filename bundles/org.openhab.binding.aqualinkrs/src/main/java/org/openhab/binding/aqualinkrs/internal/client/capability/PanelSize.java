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
package org.openhab.binding.aqualinkrs.internal.client.capability;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The size of an Aqualink RS panel. The numeric suffix is the number of auxiliary devices; the total panel button count
 * adds the four fixed buttons (filter pump, spa, plus two extras).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum PanelSize {
    RS4(8),
    RS6(10),
    RS8(12),
    RS10(14),
    RS12(16),
    RS14(18),
    RS16(20);

    private final int buttonCount;

    PanelSize(int buttonCount) {
        this.buttonCount = buttonCount;
    }

    /**
     * @return the total number of panel buttons for this size.
     */
    public int buttonCount() {
        return buttonCount;
    }
}
