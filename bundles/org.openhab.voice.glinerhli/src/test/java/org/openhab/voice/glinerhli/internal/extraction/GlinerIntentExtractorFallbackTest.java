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

import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.Intent;

/**
 * Unit tests for deterministic keyword and stem fallback intent resolution in {@link GlinerIntentExtractor}
 * (used in {@code GLINER_NER_ONLY} mode and when classifier confidence is below threshold).
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GlinerIntentExtractorFallbackTest {

    @Test
    void resolvesTurnOnOff() {
        assertEquals(Intent.TURN_ON, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "schalte ein", null,
                "Schalte das Licht ein"));
        assertEquals(Intent.TURN_ON, GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "turn on", null,
                "Turn on the kitchen light"));
        assertEquals(Intent.TURN_OFF, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "ausschalten", null,
                "Alle Lampen ausschalten"));
        assertEquals(Intent.TURN_OFF,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "off", null, "Switch off the TV"));
    }

    @Test
    void resolvesIncreaseAndDecreaseInEnglishAndGerman() {
        assertEquals(Intent.INCREASE, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "heller", null,
                "Mach das Licht im Wohnzimmer heller"));
        assertEquals(Intent.INCREASE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "wärmer", null, "Es soll wärmer werden"));
        assertEquals(Intent.INCREASE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "brighter", null, "Make it brighter"));
        assertEquals(Intent.DECREASE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "dunkler", null, "Licht dunkler machen"));
        assertEquals(Intent.DECREASE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "kälter", null, "Heizung kälter"));
        assertEquals(Intent.DECREASE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "dim", null, "Dim the bedroom lamp"));
    }

    @Test
    void resolvesOpenAndClose() {
        assertEquals(Intent.OPEN,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "öffne", null, "Öffne die Rollläden"));
        assertEquals(Intent.OPEN,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "open", null, "Open the garage door"));
        assertEquals(Intent.CLOSE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "schließe", null, "Schließe die Rollläden"));
        assertEquals(Intent.CLOSE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "close", null, "Close the blinds"));
    }

    @Test
    void resolvesQueryState() {
        assertEquals(Intent.QUERY_STATE, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "wie ist", null,
                "Wie ist die Temperatur im Wohnzimmer?"));
        assertEquals(Intent.QUERY_STATE, GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "check", null,
                "Check living room temperature"));
    }

    @Test
    void prefersSetValueWhenNumericValuePresentEvenWithGermanAuf() {
        assertEquals(Intent.SET_VALUE, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "stell auf",
                "21,5 Grad", "Stell die Heizung im Wohnzimmer auf 21,5 Grad"));
        assertEquals(Intent.SET_VALUE, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "dimme auf",
                "40 Prozent", "Dimme das Licht auf 40 Prozent"));
        assertEquals(Intent.SET_VALUE, GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "dim to", "40%",
                "Dim the bedroom light to 40%"));
    }

    @Test
    void resolvesRelativeChangeByAmountAsIncrease() {
        // A value does not imply setting it when the action is relative
        // TODO: The value should be increased by the given value, not generally increased
        assertEquals(Intent.INCREASE, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "wärmer", "2 Grad",
                "Mach die Heizung 2 Grad wärmer"));
    }

    @Test
    void detectsEnglishAndGermanAllScopeQuantifiers() {
        assertTrue(GlinerIntentExtractor.isAllQuantifier(Locale.ENGLISH, "all"));
        assertTrue(GlinerIntentExtractor.isAllQuantifier(Locale.ENGLISH, "every"));
        assertTrue(GlinerIntentExtractor.isAllQuantifier(Locale.GERMAN, "alle"));
        assertTrue(GlinerIntentExtractor.isAllQuantifier(Locale.GERMAN, "sämtliche"));
        assertFalse(GlinerIntentExtractor.isAllQuantifier(Locale.ENGLISH, null));
        assertFalse(GlinerIntentExtractor.isAllQuantifier(Locale.ENGLISH, "the"));
    }

    @Test
    void respectsLocaleBoundariesForFallbackAndQuantifiers() {
        assertNull(GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "schalte ein", null,
                "Schalte das Licht ein"));
        assertNull(GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "turn on", null,
                "Turn on the kitchen light"));
        assertFalse(GlinerIntentExtractor.isAllQuantifier(Locale.ENGLISH, "alle"));
        assertFalse(GlinerIntentExtractor.isAllQuantifier(Locale.GERMAN, "all"));
    }

    @Test
    void resolvesStop() {
        assertEquals(Intent.STOP, GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "stop", null,
                "Stop the living room blinds"));
        assertEquals(Intent.STOP, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "anhalten", null,
                "Rollladen im Wohnzimmer anhalten"));
    }

    @Test
    void resolvesToggle() {
        assertEquals(Intent.TOGGLE, GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "toggle", null,
                "Toggle the hallway light"));
        assertEquals(Intent.TOGGLE,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "umschalten", null, "Flurlicht umschalten"));
    }

    @Test
    void resolvesPlayAndPause() {
        assertEquals(Intent.PLAY,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "play", null, "Play music in the kitchen"));
        assertEquals(Intent.PLAY, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "abspielen", null,
                "Musik in der Küche abspielen"));
        assertEquals(Intent.PAUSE, GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "pause", null,
                "Pause the living room speaker"));
        assertEquals(Intent.PAUSE, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "pausieren", null,
                "Lautsprecher pausieren"));
    }

    @Test
    void resolvesNextAndPrevious() {
        assertEquals(Intent.NEXT,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "next", null, "Next track"));
        assertEquals(Intent.NEXT,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "weiter", null, "Nächster Titel"));
        assertEquals(Intent.PREVIOUS,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.ENGLISH, "previous", null, "Previous song"));
        assertEquals(Intent.PREVIOUS,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, "zurück", null, "Vorheriger Titel"));
    }

    @Test
    void splitsWordsAndDecodesNonOverlappingBoundaryCandidates() {
        String text = "Turn on the Kitchen Light";
        List<GlinerIntentExtractor.WordSpan> words = GlinerIntentExtractor.splitWords(text);
        assertEquals(5, words.size());
        assertEquals("kitchen", words.get(3).lowerText());
        assertEquals("Kitchen Light", text.substring(words.get(3).startChar(), words.get(4).endChar()));

        // Candidate 0: [3, 5) score sigmoid(2.0)=~0.88 (kept)
        // Candidate 1: [4, 5) score sigmoid(1.0)=~0.73 (overlaps [3, 5) -> dropped)
        // Candidate 2: [0, 2) score sigmoid(-2.0)=~0.12 (below 0.30 threshold -> dropped)
        // Candidate 3: [1, 2) score sigmoid(3.0)=~0.95 (invalid flag -> dropped)
        float[] pairLogits = new float[] { 2.0f, 1.0f, -2.0f, 3.0f };
        long[][] indices = new long[][] { { 3, 5 }, { 4, 5 }, { 0, 2 }, { 1, 2 } };
        boolean[] valid = new boolean[] { true, true, true, false };

        List<GlinerIntentExtractor.CandidateSpan> decoded = GlinerIntentExtractor.decodeBoundaryCandidates(pairLogits,
                0, 4, indices, valid, words.size(), 0.30f);
        assertEquals(1, decoded.size());
        assertEquals(3, decoded.getFirst().startWord());
        assertEquals(5, decoded.getFirst().endWord());
        assertTrue(decoded.getFirst().score() > 0.85f);
    }

    @Test
    void explicitKeywordsOverrideContradictingClassifications() {
        assertTrue(GlinerIntentExtractor.contradictsKeyword(Intent.TURN_ON, Intent.TURN_OFF));
        assertTrue(GlinerIntentExtractor.contradictsKeyword(Intent.TOGGLE, Intent.TURN_OFF));
        assertTrue(GlinerIntentExtractor.contradictsKeyword(Intent.CLOSE, Intent.TURN_ON));
        assertTrue(GlinerIntentExtractor.contradictsKeyword(Intent.PLAY, Intent.PAUSE));
        // Keywords that may also be prepositions ("auf" in "stell die Lampe auf rot") must not override other intents
        assertTrue(GlinerIntentExtractor.contradictsKeyword(Intent.INCREASE, Intent.TURN_OFF));
        assertFalse(GlinerIntentExtractor.contradictsKeyword(Intent.SET_VALUE, Intent.OPEN));
        assertFalse(GlinerIntentExtractor.contradictsKeyword(Intent.SET_VALUE, Intent.TURN_ON));
        assertFalse(GlinerIntentExtractor.contradictsKeyword(Intent.QUERY_STATE, Intent.TURN_ON));
        assertFalse(GlinerIntentExtractor.contradictsKeyword(Intent.NEXT, Intent.OPEN));
    }

    @Test
    void resolvesSetValueBeforePrepositionKeywords() {
        assertEquals(Intent.SET_VALUE, GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, null, "blau",
                "Stell die Stehlampe im Wohnzimmer auf blau"));
    }

    @Test
    void resolvesGermanAufWithoutValueAsOpen() {
        assertEquals(Intent.OPEN,
                GlinerIntentExtractor.resolveFallbackIntent(Locale.GERMAN, null, null, "Schalte den Rollladen auf"));
    }
}
