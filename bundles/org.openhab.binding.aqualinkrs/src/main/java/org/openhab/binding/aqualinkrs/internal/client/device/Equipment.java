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
package org.openhab.binding.aqualinkrs.internal.client.device;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Auxiliary equipment attached to the panel that is richer than a simple button circuit (pumps, chlorinators, heat
 * units, chemistry devices, lights).
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public sealed interface Equipment extends Device permits VariableSpeedPump, Chlorinator, JandyHeaterUnit,
        ChemistryMonitor, ChemicalFeeder, ColorLight, DimmableLight {
}
