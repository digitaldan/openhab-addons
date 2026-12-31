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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.aqualinkrs.internal.client.transport.HexLogParser;
import org.openhab.binding.aqualinkrs.internal.client.transport.RecordedLink;

/**
 * Parses the AqualinkD-format capture fixtures with {@link HexLogParser} and asserts every frame decodes cleanly.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class CaptureFixtureTest {

    private String loadResource(String name) throws IOException {
        try (@Nullable
        InputStream in = getClass().getResourceAsStream(name)) {
            assertNotNull(in, () -> "missing capture resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void jandyCaptureDecodes() throws IOException {
        List<byte[]> frames = HexLogParser.parseLog(loadResource("/captures/jandy-sample.hexlog"));
        assertFalse(frames.isEmpty());
        FrameReader reader = new FrameReader(new RecordedLink(frames));
        int decoded = 0;
        for (int i = 0; i < frames.size(); i++) {
            FrameRead read = reader.next();
            assertInstanceOf(FrameRead.Decoded.class, read, () -> "frame should decode: " + read);
            assertEquals(BusProtocol.JANDY, ((FrameRead.Decoded) read).frame().protocol());
            decoded++;
        }
        assertEquals(frames.size(), decoded);
        assertInstanceOf(FrameRead.Idle.class, reader.next());
    }

    @Test
    void pentairCaptureDecodes() throws IOException {
        List<byte[]> frames = HexLogParser.parseLog(loadResource("/captures/pentair-sample.hexlog"));
        assertFalse(frames.isEmpty());
        FrameReader reader = new FrameReader(new RecordedLink(frames));
        for (int i = 0; i < frames.size(); i++) {
            FrameRead read = reader.next();
            assertInstanceOf(FrameRead.Decoded.class, read, () -> "frame should decode: " + read);
            assertEquals(BusProtocol.PENTAIR, ((FrameRead.Decoded) read).frame().protocol());
        }
        assertInstanceOf(FrameRead.Idle.class, reader.next());
    }
}
