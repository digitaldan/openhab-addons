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

import java.util.EnumSet;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;

/**
 * Builds {@link CapabilityProfile}s from discovered panel information.
 * <p>
 * The revision-letter to feature mapping is translated faithfully from the AqualinkD blueprint
 * (aq_panel.c {@code setPanelSupport} for RS panels and {@code setPDAPanelSupport} for PDA panels), which compares the
 * ASCII value of the leading revision character against fixed thresholds.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class CapabilityProfileFactory {

    /**
     * Builds a profile from an already-discovered descriptor. The descriptor's feature set is trusted when populated;
     * when empty it is (re)derived from the revision so callers may pass a bare descriptor.
     *
     * @param descriptor the discovered panel descriptor
     * @return the capability profile.
     */
    public CapabilityProfile fromDescriptor(PanelDescriptor descriptor) {
        PanelModel model = new PanelModel(descriptor.size(), descriptor.topology(), descriptor.revision(),
                descriptor.cpuRevision(), descriptor.pdaPanel());
        Set<PanelFeature> features = descriptor.features();
        if (features.isEmpty()) {
            features = detectFeatures(descriptor.revision(), descriptor.pdaPanel());
        }
        return new DefaultCapabilityProfile(model, features);
    }

    /**
     * Derives the supported feature set from a panel revision string.
     * <p>
     * RS-panel mapping (translated from aq_panel.c {@code setPanelSupport}, which tests {@code panel_rev[0]} against
     * the
     * ASCII codes shown):
     * <ul>
     * <li>&gt;= 'I' (73): {@link PanelFeature#ONE_TOUCH}, {@link PanelFeature#SERIAL_ADAPTER},
     * {@link PanelFeature#SALT_CHLORINATOR}, {@link PanelFeature#DIMMER_LIGHTS} (dimmers shipped at REV F but are set
     * via
     * the serial adapter, so the blueprint gates them at I)</li>
     * <li>&gt;= 'L' (76): {@link PanelFeature#COLOR_LIGHTS}, {@link PanelFeature#PC_DOCK}</li>
     * <li>&gt;= 'N' (78): {@link PanelFeature#HEAT_PUMP_CHILLER}</li>
     * <li>&gt;= 'O' (79): {@link PanelFeature#VARIABLE_SPEED_PUMP}</li>
     * <li>&gt;= 'P' (80): {@link PanelFeature#CHEMICAL_FEEDER}</li>
     * <li>&gt;= 'Q' (81): {@link PanelFeature#AQUALINK_TOUCH}</li>
     * <li>&gt;= 'R' (82): {@link PanelFeature#IAQUALINK_WIFI}</li>
     * <li>&gt;= 'T' (84): {@link PanelFeature#COLOR_LIGHTS_OVER_ADAPTER} (RSP_SUP_CLIT_RSSA)</li>
     * <li>&gt;= 'W' (87): {@link PanelFeature#PUMP_BY_LABEL}, {@link PanelFeature#IAQUALINK_WIFI_V3}</li>
     * <li>&gt;= 'Yg' (first char &gt; 'Y', or == 'Y' and second char &gt;= 'g'): {@link PanelFeature#VIRTUAL_BUTTONS}
     * and {@link PanelFeature#CHEMISTRY_ANALYZER} (TrueSense), and PC_DOCK is removed. NOTE: the blueprint gates the
     * TrueSense chemistry analyzer together with virtual buttons at "Yg", not at a plain "Y", so this implementation
     * follows the actual code rather than the looser ">= Y" description.</li>
     * </ul>
     * PDA-panel mapping (translated from {@code setPDAPanelSupport}, which tests the leading numeric character):
     * <ul>
     * <li>&gt;= '3': {@link PanelFeature#HEAT_PUMP_CHILLER}</li>
     * <li>&gt;= '4': {@link PanelFeature#VARIABLE_SPEED_PUMP}</li>
     * <li>&gt;= '5': {@link PanelFeature#CHEMICAL_FEEDER}</li>
     * <li>&gt;= '6': {@link PanelFeature#AQUALINK_TOUCH}</li>
     * </ul>
     *
     * @param revision the panel revision string (e.g. {@code "T.2"}, {@code "Yg"} or {@code "7.1.0"} for PDA)
     * @param pdaPanel {@code true} when the panel is a PDA panel using the numeric revision scheme
     * @return the derived, mutable {@link EnumSet} of features.
     */
    public Set<PanelFeature> detectFeatures(String revision, boolean pdaPanel) {
        EnumSet<PanelFeature> features = EnumSet.noneOf(PanelFeature.class);
        if (revision.isEmpty()) {
            return features;
        }
        char first = revision.charAt(0);

        if (pdaPanel || !Character.isLetter(first)) {
            // PDA panels (and any panel whose revision does not start with a letter) use the numeric scheme.
            if (!Character.isDigit(first)) {
                return features;
            }
            if (first >= '3') {
                features.add(PanelFeature.HEAT_PUMP_CHILLER);
            }
            if (first >= '4') {
                features.add(PanelFeature.VARIABLE_SPEED_PUMP);
            }
            if (first >= '5') {
                features.add(PanelFeature.CHEMICAL_FEEDER);
            }
            if (first >= '6') {
                features.add(PanelFeature.AQUALINK_TOUCH);
            }
            return features;
        }

        // RS panel: letter-threshold mapping against the ASCII value of the leading revision character.
        if (first >= 'I') {
            features.add(PanelFeature.ONE_TOUCH);
            features.add(PanelFeature.SERIAL_ADAPTER);
            features.add(PanelFeature.SALT_CHLORINATOR);
            features.add(PanelFeature.DIMMER_LIGHTS);
        }
        if (first >= 'L') {
            features.add(PanelFeature.COLOR_LIGHTS);
            features.add(PanelFeature.PC_DOCK);
        }
        if (first >= 'N') {
            features.add(PanelFeature.HEAT_PUMP_CHILLER);
        }
        if (first >= 'O') {
            features.add(PanelFeature.VARIABLE_SPEED_PUMP);
        }
        if (first >= 'P') {
            features.add(PanelFeature.CHEMICAL_FEEDER);
        }
        if (first >= 'Q') {
            features.add(PanelFeature.AQUALINK_TOUCH);
        }
        if (first >= 'R') {
            features.add(PanelFeature.IAQUALINK_WIFI);
        }
        if (first >= 'T') {
            features.add(PanelFeature.COLOR_LIGHTS_OVER_ADAPTER);
        }
        if (first >= 'W') {
            features.add(PanelFeature.PUMP_BY_LABEL);
            features.add(PanelFeature.IAQUALINK_WIFI_V3);
        }
        // ">= Yg": leading char beyond 'Y', or exactly 'Y' with a second char of at least 'g'.
        boolean atLeastYg = first > 'Y' || (first == 'Y' && revision.length() > 1 && revision.charAt(1) >= 'g');
        if (atLeastYg) {
            features.add(PanelFeature.VIRTUAL_BUTTONS);
            features.add(PanelFeature.CHEMISTRY_ANALYZER);
            features.remove(PanelFeature.PC_DOCK);
        }
        return features;
    }

    /**
     * Parses a panel revision/identity string into a {@link PanelModel}.
     * <p>
     * The string may contain a CPU part number, a {@code REV} (or {@code PDA:}) revision token and an
     * {@code RS-&lt;n&gt; &lt;topology&gt;} (or {@code PD-/PDA-}) panel descriptor, in any combination, e.g.
     * {@code "B0029222 RS-8 Combo REV T.2"} or {@code "PDA-PS4 Combo  PDA: 7.1.0"}. Parsing mirrors the AqualinkD
     * helpers {@code find_rev_chars}, {@code find_letter_and_digits} and {@code getPanelBitmaskFromName} in aq_panel.c.
     *
     * @param panelRevisionMessage the raw panel identity message
     * @return the parsed model.
     */
    public PanelModel parseModel(String panelRevisionMessage) {
        String input = panelRevisionMessage;

        boolean pda = false;
        String revision = "";

        // Locate the revision token: prefer "REV", fall back to "PDA" (PDA panels report "PDA: 7.x.x").
        int revIdx = input.indexOf("REV");
        if (revIdx < 0) {
            int pdaIdx = input.indexOf("PDA:");
            if (pdaIdx >= 0) {
                pda = true;
                revision = parseRevAfter(input, pdaIdx + 4);
            }
        } else {
            revision = parseRevAfter(input, revIdx + 3);
        }

        String cpuRevision = parseCpu(input);
        PanelSize size = parseSize(input);
        EquipmentTopology topology = parseTopology(input);
        if (input.startsWith("PD") || input.contains("PDA-") || input.contains("PD-")) {
            pda = true;
        }

        return new PanelModel(size, topology, revision, cpuRevision, pda);
    }

    /**
     * Reads the revision characters that follow a {@code REV}/{@code PDA:} token, skipping intervening '.' and ' '
     * separators (see find_rev_chars).
     */
    private String parseRevAfter(String input, int start) {
        int i = start;
        while (i < input.length() && (input.charAt(i) == '.' || input.charAt(i) == ' ' || input.charAt(i) == ':')) {
            i++;
        }
        int begin = i;
        while (i < input.length() && (Character.isLetterOrDigit(input.charAt(i)) || input.charAt(i) == '.')) {
            i++;
        }
        return input.substring(begin, i);
    }

    /**
     * Extracts a CPU part number of the form {@code <letter><4+ digits>} (e.g. {@code B0029221}), per
     * find_letter_and_digits.
     */
    private String parseCpu(String input) {
        for (int i = 0; i + 1 < input.length(); i++) {
            if (Character.isLetter(input.charAt(i)) && Character.isDigit(input.charAt(i + 1))) {
                int j = i + 1;
                while (j < input.length() && Character.isDigit(input.charAt(j))) {
                    j++;
                }
                if (j - (i + 1) >= 4) {
                    return input.substring(i, j);
                }
            }
        }
        return "";
    }

    /**
     * Extracts the panel size from the first {@code RS-}/{@code PD}/{@code PDA-} descriptor, per
     * getPanelBitmaskFromName. Defaults to {@link PanelSize#RS8} when no size is found.
     */
    private PanelSize parseSize(String input) {
        int numeric = parseNumericSize(input);
        return switch (numeric) {
            case 4 -> PanelSize.RS4;
            case 6 -> PanelSize.RS6;
            case 8 -> PanelSize.RS8;
            case 10 -> PanelSize.RS10;
            case 12 -> PanelSize.RS12;
            case 14 -> PanelSize.RS14;
            case 16 -> PanelSize.RS16;
            default -> PanelSize.RS8;
        };
    }

    private int parseNumericSize(String input) {
        // Find the first "RS" or "PD" token, then read the first run of digits after it.
        int idx = -1;
        for (int i = 0; i + 1 < input.length(); i++) {
            char a = input.charAt(i);
            char b = input.charAt(i + 1);
            if ((a == 'R' && b == 'S') || (a == 'P' && b == 'D')) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return 0;
        }
        int i = idx;
        // Dual-equipment panels are written "RS-2/<size>" (e.g. "RS-2/14 Dual"); the true panel size is the number
        // after the '/'. Per getPanelBitmaskFromName, skip past the '/' so the leading "2" is not read as the size.
        int slash = input.indexOf('/', idx);
        if (slash >= 0 && slash - idx <= 5) {
            i = slash + 1;
        }
        int value = 0;
        boolean seen = false;
        while (i < input.length()) {
            char c = input.charAt(i);
            if (Character.isDigit(c)) {
                value = value * 10 + (c - '0');
                seen = true;
            } else if (seen) {
                break;
            }
            i++;
        }
        return value;
    }

    /**
     * Determines topology from the first word after the size token, per getPanelBitmaskFromName: 'O'nly -&gt; single,
     * 'C'ombo -&gt; combo, 'D'ual -&gt; dual. Defaults to {@link EquipmentTopology#COMBO}.
     */
    private EquipmentTopology parseTopology(String input) {
        String upper = input.toUpperCase();
        if (upper.contains("DUAL") || upper.contains("/")) {
            return EquipmentTopology.DUAL_EQUIPMENT;
        }
        if (upper.contains("ONLY")) {
            return EquipmentTopology.SINGLE;
        }
        if (upper.contains("COMBO")) {
            return EquipmentTopology.COMBO;
        }
        return EquipmentTopology.COMBO;
    }
}
