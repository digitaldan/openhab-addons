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

import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightMode;

/**
 * Describes what a discovered panel can do: its physical {@link PanelModel} plus the set of optional
 * {@link PanelFeature}s derived from its firmware revision, with convenience predicates for the most common control
 * decisions.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface CapabilityProfile {

    /**
     * @return the physical model (size/topology/revision) of the panel.
     */
    PanelModel model();

    /**
     * @param feature the feature to test
     * @return {@code true} if the panel supports the given feature.
     */
    boolean supports(PanelFeature feature);

    /**
     * @return the immutable set of features the panel supports.
     */
    Set<PanelFeature> features();

    /**
     * @return {@code true} if a salt chlorinator (salt water generator) can be controlled.
     */
    boolean canControlChlorinator();

    /**
     * @return {@code true} if a variable-speed pump speed can be set.
     */
    boolean canSetVariableSpeed();

    /**
     * @return {@code true} if a light color/show can be selected (color lights, possibly over the serial adapter).
     */
    boolean canSelectLightColor();

    /**
     * @return {@code true} if a heat-pump chiller setpoint can be set.
     */
    boolean canSetChillerSetpoint();

    /**
     * Returns the catalog of light modes for the given family, filtered to those the discovered revision can actually
     * select.
     *
     * @param family the light family
     * @return the effective, ordered list of selectable modes.
     */
    List<LightMode> effectiveModes(LightFamily family);
}
