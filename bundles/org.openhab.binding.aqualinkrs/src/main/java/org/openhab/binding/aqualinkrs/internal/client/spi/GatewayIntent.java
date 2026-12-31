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
package org.openhab.binding.aqualinkrs.internal.client.spi;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A command intent dispatched from the domain layer to the gateway. Each permitted implementation is an immutable
 * record
 * carrying the data needed to perform one panel action.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public sealed interface GatewayIntent permits SetPowerIntent, SetSpeedIntent, SetBrightnessIntent, SetColorModeIntent,
        SetSetpointIntent, AdjustSetpointIntent, SetChlorinatorOutputIntent, SetBoostIntent, SetTimerIntent,
        SetClockIntent, RunMacroIntent {
}
