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
package org.openhab.voice.glinerhli.internal.extraction;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for reading {@code gliner2_config.json} into {@link Gliner2Config}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class Gliner2ConfigTest {

    @TempDir
    @NonNullByDefault({})
    Path tempDir;

    @Test
    void readsVariantsAndSpecialTokensIgnoringUnknownProperties() throws IOException {
        Path configPath = write("""
                {"model_type": "gliner2", "special_tokens": {"[SEP_TEXT]": 42, "[E]": 7},
                 "onnx_files": {"int4": {"encoder": "onnx/encoder_int4.onnx", "boundary": "onnx/boundary.onnx",
                 "classifier": "onnx/classifier.onnx", "size_mb": 233}}}""");

        Gliner2Config config = Gliner2Config.read(configPath);
        Gliner2Config.OnnxFiles files = config.variant("int4", configPath);
        assertEquals("onnx/encoder_int4.onnx", files.encoder());
        assertEquals("onnx/boundary.onnx", files.boundary());
        assertEquals("onnx/classifier.onnx", files.classifier());

        GlinerIntentExtractor.SpecialTokens tokens = GlinerIntentExtractor.parseSpecialTokens(config);
        assertEquals(42L, tokens.sepText());
        assertEquals(7L, tokens.entityLabel());
        // Tokens missing from the configuration fall back to the GLiNER 2.5 defaults
        assertEquals(250102L, tokens.sepStruct());
    }

    @Test
    void rejectsMissingVariant() throws IOException {
        Path configPath = write("""
                {"onnx_files": {"fp32": {"encoder": "onnx/encoder.onnx", "boundary": "onnx/boundary.onnx"}}}""");

        Gliner2Config config = Gliner2Config.read(configPath);
        IOException e = assertThrows(IOException.class, () -> config.variant("int4", configPath));
        assertTrue(String.valueOf(e.getMessage()).contains("Variant 'int4' not found"), e.getMessage());
        assertNull(config.variant("fp32", configPath).classifier());
    }

    private Path write(String json) throws IOException {
        return Files.writeString(tempDir.resolve("gliner2_config.json"), json);
    }
}
