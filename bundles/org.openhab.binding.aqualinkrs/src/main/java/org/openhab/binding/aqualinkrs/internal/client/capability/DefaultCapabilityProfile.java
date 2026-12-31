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
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * Immutable {@link CapabilityProfile} backed by a {@link PanelModel} and an {@link EnumSet} of features.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
final class DefaultCapabilityProfile implements CapabilityProfile {

    private final PanelModel model;
    private final Set<PanelFeature> features;

    DefaultCapabilityProfile(PanelModel model, Set<PanelFeature> features) {
        this.model = model;
        // Defensive immutable copy.
        this.features = features.isEmpty() ? EnumSet.noneOf(PanelFeature.class) : EnumSet.copyOf(features);
    }

    @Override
    public PanelModel model() {
        return model;
    }

    @Override
    public boolean supports(PanelFeature feature) {
        return features.contains(feature);
    }

    @Override
    public Set<PanelFeature> features() {
        return EnumSet.copyOf(features.isEmpty() ? EnumSet.noneOf(PanelFeature.class) : features);
    }

    @Override
    public boolean canControlChlorinator() {
        return supports(PanelFeature.SALT_CHLORINATOR);
    }

    @Override
    public boolean canSetVariableSpeed() {
        return supports(PanelFeature.VARIABLE_SPEED_PUMP);
    }

    @Override
    public boolean canSelectLightColor() {
        return supports(PanelFeature.COLOR_LIGHTS) || supports(PanelFeature.COLOR_LIGHTS_OVER_ADAPTER);
    }

    @Override
    public boolean canSetChillerSetpoint() {
        return supports(PanelFeature.HEAT_PUMP_CHILLER);
    }

    @Override
    public List<LightMode> effectiveModes(LightFamily family) {
        // Older panels support fewer Color Logic modes, but which revisions is not known, so all are offered.
        return family.modes();
    }
}
