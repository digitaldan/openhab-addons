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
package org.openhab.voice.glinerhli.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.voice.glinerhli.internal.extraction.GlinerMode;
import org.openhab.voice.glinerhli.internal.retrieval.EmbeddingPooling;

/**
 * Tests for {@link GlinerHliConfiguration}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerHliConfigurationTest {

    @Test
    void mapsOsgiConfigurationStringsToEnums() {
        GlinerHliConfiguration parsed = new Configuration(
                Map.of("glinerMode", "GLINER_NER_ONLY", "embeddingPooling", "MEAN")).as(GlinerHliConfiguration.class);

        assertEquals(GlinerMode.GLINER_NER_ONLY, parsed.glinerMode);
        assertEquals(EmbeddingPooling.MEAN, parsed.embeddingPooling);
    }

    @Test
    void reloadsModelsOnlyForModelSettings() {
        GlinerHliConfiguration base = new GlinerHliConfiguration();
        GlinerHliConfiguration thresholds = new Configuration(Map.of("confidenceThreshold", 0.8))
                .as(GlinerHliConfiguration.class);
        GlinerHliConfiguration modelPath = new Configuration(Map.of("modelBasePath", "/models"))
                .as(GlinerHliConfiguration.class);

        assertFalse(base.requiresModelReload(thresholds));
        assertTrue(base.requiresModelReload(modelPath));
    }
}
