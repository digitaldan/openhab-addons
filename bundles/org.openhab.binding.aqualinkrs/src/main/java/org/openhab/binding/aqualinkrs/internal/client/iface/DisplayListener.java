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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Receives {@link DisplaySnapshot}s as the panel display is decoded. The menu-sequence runner subscribes to observe the
 * display while navigating menus.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface DisplayListener {

    /**
     * Called when a fresh display snapshot has been decoded.
     *
     * @param snapshot the new display snapshot
     */
    void onDisplay(DisplaySnapshot snapshot);
}
