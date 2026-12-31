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

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.capability.EquipmentTopology;
import org.openhab.binding.aqualinkrs.internal.client.capability.PanelFeature;
import org.openhab.binding.aqualinkrs.internal.client.capability.PanelSize;

/**
 * An immutable description of a discovered panel.
 *
 * @param size the panel size
 * @param topology the equipment topology
 * @param revision the panel firmware revision string
 * @param cpuRevision the CPU/PCB revision string
 * @param pdaPanel {@code true} when the panel is a PDA (limited display) panel
 * @param features the set of supported {@link PanelFeature}s
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record PanelDescriptor(PanelSize size, EquipmentTopology topology, String revision, String cpuRevision,
        boolean pdaPanel, Set<PanelFeature> features) {
}
