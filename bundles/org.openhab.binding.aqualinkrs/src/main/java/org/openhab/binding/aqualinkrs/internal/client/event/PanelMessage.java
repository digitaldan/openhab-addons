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
package org.openhab.binding.aqualinkrs.internal.client.event;

import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Emitted when the panel displays a textual message.
 *
 * @param timestamp the instant the message was observed
 * @param text the message text
 * @param programming {@code true} if the panel is in a programming/menu interaction
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record PanelMessage(Instant timestamp, String text, boolean programming) implements PanelEvent {
}
