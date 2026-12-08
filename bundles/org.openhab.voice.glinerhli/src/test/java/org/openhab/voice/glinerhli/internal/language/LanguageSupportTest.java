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
package org.openhab.voice.glinerhli.internal.language;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for the {@link LanguageSupport} rules used to distrust statements and to ground utterances on item metadata.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class LanguageSupportTest {

    private final LanguageSupport english = LanguageRegistry.forLocale(Locale.ENGLISH);
    private final LanguageSupport german = LanguageRegistry.forLocale(Locale.GERMAN);

    @Test
    void distinguishesQuestionsFromStatements() {
        assertTrue(english.isQuestion("What is the humidity"));
        assertTrue(english.isQuestion("Is the front door open"));
        assertTrue(english.isQuestion("Can you turn on the light?"));
        assertFalse(english.isQuestion("It is too dark in the kitchen"));
        assertFalse(english.isQuestion("The kitchen light is broken"));

        assertTrue(german.isQuestion("Wie warm ist es im Wohnzimmer"));
        assertTrue(german.isQuestion("Ist das Fenster offen"));
        assertFalse(german.isQuestion("Es ist zu dunkel in der Küche"));
        assertFalse(german.isQuestion("Mir ist kalt"));
        assertTrue(german.isQuestion("Ist es im Büro warm"));
        assertFalse(german.isQuestion("Im Büro ist es zu warm"));
    }

    @Test
    void recognizesActionWordsButNotTargets() {
        assertTrue(english.isActionWord("on"));
        assertTrue(english.isActionWord("open"));
        assertTrue(english.isActionWord("warmer"));
        assertTrue(english.isActionWord("all"));
        assertFalse(english.isActionWord("light"));
        assertFalse(english.isActionWord("playback"));

        assertTrue(german.isActionWord("aus"));
        assertTrue(german.isActionWord("öffne"));
        assertFalse(german.isActionWord("licht"));
    }

    @Test
    void recognizesRequestsForInformation() {
        assertTrue(english.asksForState("What is the electricity tariff"));
        assertTrue(english.asksForState("Is the kitchen window closed"));
        assertFalse(english.asksForState("Can you turn on the light?"));
        assertTrue(german.asksForState("Wie laut ist der Lautsprecher in der Küche"));
        assertFalse(german.asksForState("Schalte das Licht ein"));
    }

    @Test
    void recognizesTheSpeakerRoom() {
        assertTrue(english.namesSpeakerRoom("room", "Turn off the heating in this room"));
        assertTrue(english.namesSpeakerRoom("This  Room", "Turn off the heating in this room"));
        assertTrue(english.namesSpeakerRoom("here", "Is it warm here?"));
        assertFalse(english.namesSpeakerRoom("room", "Turn on the light in Oliver's room"));
        assertFalse(english.namesSpeakerRoom("living room", "Turn on the living room light in this room"));
        assertFalse(english.namesSpeakerRoom("there", "Is it warm there?"));

        assertTrue(german.namesSpeakerRoom("hier", "Schalte die Heizung hier aus"));
        assertTrue(german.namesSpeakerRoom("Zimmer", "Schalte die Heizung in diesem Zimmer aus"));
        assertFalse(german.namesSpeakerRoom("Wohnzimmer", "Schalte die Heizung im Wohnzimmer aus"));
    }

    @Test
    void resolvesSynonymPhrasesComparativesAndCompoundNouns() {
        assertTrue(english.synonyms("music", false).contains(List.of("playback")));
        assertTrue(english.synonyms("warmer", false).contains(List.of("temperature")));
        assertTrue(german.synonyms("wohnzimmer", false).contains(List.of("living", "room")));
        assertTrue(german.synonyms("deckenlicht", false).contains(List.of("ceiling", "light")));
        assertTrue(german.synonyms("luftfeuchtigkeit", false).contains(List.of("humidity")));
        // Compound qualifiers are resolved too, including linking elements ("Küche" + "n" + "fenster")
        Set<List<String>> cellarLight = german.synonyms("kellerlicht", false);
        assertTrue(cellarLight.contains(List.of("light")) && cellarLight.contains(List.of("cellar")),
                cellarLight.toString());
        Set<List<String>> kitchenWindow = german.synonyms("küchenfenster", false);
        assertTrue(kitchenWindow.contains(List.of("window")) && kitchenWindow.contains(List.of("kitchen")),
                kitchenWindow.toString());
        // Explicit entries take precedence over compound parts ("Waschküche" is no kitchen)
        assertEquals(Set.of(List.of("laundry", "room")), german.synonyms("waschküche", false));
        // Short keys such as "bad" (bathroom) must not match as compound parts
        assertFalse(german.synonyms("sonnenbad", false).contains(List.of("bathroom")));
    }

    @Test
    void resolvesPropertyAdjectivesOnlyForStateQueries() {
        assertTrue(english.synonyms("warm", false).isEmpty());
        assertTrue(english.synonyms("warm", true).contains(List.of("temperature")));
        assertTrue(german.synonyms("kalt", true).contains(List.of("temperature")));
        assertTrue(english.expandSemanticTokens(Set.of("music")).contains("speaker"));
    }
}
