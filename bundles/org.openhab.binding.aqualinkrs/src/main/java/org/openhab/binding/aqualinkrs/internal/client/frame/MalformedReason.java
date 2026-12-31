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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Why a read attempt produced a {@link Malformed} outcome.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public enum MalformedReason {
    /** The checksum did not match (and was not one of the tolerated quirks). */
    BAD_CHECKSUM,
    /** The frame exceeded the maximum accepted length. */
    TOO_LARGE,
    /** The frame was shorter than the minimum accepted length. */
    TOO_SMALL,
    /** The underlying link reported an error or end of stream mid-frame. */
    LINK_ERROR
}
