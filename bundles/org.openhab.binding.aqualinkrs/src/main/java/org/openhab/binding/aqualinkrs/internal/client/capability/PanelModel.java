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
 * Immutable description of the physical/topological shape of a panel: its size, equipment topology, firmware revision
 * and CPU revision.
 *
 * @param size the panel size (number of auxiliary devices is encoded in the {@link PanelSize})
 * @param topology the equipment topology (combo, single or dual-equipment)
 * @param revision the panel firmware revision string (e.g. {@code "T.2"} or {@code "Yg"})
 * @param cpuRevision the CPU/PCB part number (e.g. {@code "B0029221"}), or empty when unknown
 * @param pdaPanel {@code true} when this is a PDA (limited display) panel using a numeric revision scheme
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record PanelModel(PanelSize size, EquipmentTopology topology, String revision, String cpuRevision,
        boolean pdaPanel) {

    /**
     * The number of controllable auxiliary load circuits ("AUX" buttons) this panel exposes.
     * <p>
     * Derivation from the AqualinkD button-layout blueprint (aq_panel.c {@code initPanelButtons}): the panel always
     * reserves fixed buttons for the filter pump, the pool/temp1 heater, the spa/temp2 heater and an extra-aux output;
     * combo panels additionally reserve a spa button. None of those fixed buttons are auxiliary load circuits. The AUX
     * buttons are added incrementally by panel size:
     * <ul>
     * <li>AUX1-AUX3 are always present (3)</li>
     * <li>AUX4-AUX5 are added when size &gt;= 6 (+2)</li>
     * <li>AUX6-AUX7 are added when size &gt;= 8 (+2)</li>
     * <li>AUXB1-AUXB4 are added when size &gt;= 12 (+4)</li>
     * <li>AUXB5-AUXB8 are added when size &gt;= 14 (+4)</li>
     * </ul>
     * which yields RS4=3, RS6=5, RS8/RS10=7, RS12=11, RS14/RS16=15. The {@code size >= 14} block in the blueprint is
     * gated on the panel-string numeric size (14 or 16), so an RS10 panel (numeric 10, below the 12 threshold) keeps
     * the
     * 7 auxiliaries it shares with RS8.
     * <p>
     * For a {@link EquipmentTopology#DUAL_EQUIPMENT} panel the blueprint collapses one AUX slot (2/10 and 2/14 panels
     * go
     * straight from AUX6 to AUXB1, dropping AUX7), so the auxiliary count is reduced by one for sizes above 6.
     *
     * @return the number of auxiliary load circuits.
     */
    public int auxiliaryCircuitCount() {
        int numeric = numericSize();
        int aux = 3;
        if (numeric >= 6) {
            aux += 2;
        }
        if (numeric >= 8) {
            aux += 2;
        }
        if (numeric >= 12) {
            aux += 4;
        }
        if (numeric >= 14) {
            aux += 4;
        }
        // Dual-equipment panels drop one AUX slot for everything bigger than 2/6 (see initPanelButtons dual handling).
        if (topology == EquipmentTopology.DUAL_EQUIPMENT && numeric > 6) {
            aux -= 1;
        }
        return aux;
    }

    private int numericSize() {
        return switch (size) {
            case RS4 -> 4;
            case RS6 -> 6;
            case RS8 -> 8;
            case RS10 -> 10;
            case RS12 -> 12;
            case RS14 -> 14;
            case RS16 -> 16;
        };
    }
}
