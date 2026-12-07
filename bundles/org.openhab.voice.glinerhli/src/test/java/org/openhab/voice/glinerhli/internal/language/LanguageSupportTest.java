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
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ShortCommand;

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
        assertTrue(english.synonyms("light", false).contains(List.of("lightbulb")));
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

    @Test
    void recognizesShortCommandsOnlyAsTheWholeUtterance() {
        assertEquals(new ShortCommand(Intent.TOGGLE, "light"), english.shortCommand("Lights"));
        assertEquals(new ShortCommand(Intent.TURN_OFF, "light"), english.shortCommand("Lights off, please."));
        assertEquals(new ShortCommand(Intent.PAUSE, null), english.shortCommand("Stop!"));
        assertEquals(new ShortCommand(Intent.INCREASE, "temperature"), english.shortCommand("Make it warmer"));
        assertEquals(new ShortCommand(Intent.INCREASE, "light"), english.shortCommand("Make it brighter."));
        assertEquals(new ShortCommand(Intent.DECREASE, "light"), english.shortCommand("Dim the lights"));
        assertNull(english.shortCommand("Turn off the lights"));
        assertNull(english.shortCommand("Stop the music"));
        // Numbers and values are part of the utterance
        assertNull(english.shortCommand("Light 2 off"));
        assertNull(english.shortCommand("Lights 2"));
        assertNull(english.shortCommand("Lights 2 50%"));

        assertEquals(new ShortCommand(Intent.SET_VALUE, "light", "50%"), english.shortCommand("Lights 50%."));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "light", "30 %"),
                english.shortCommand("Lights thirty percent, please"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "light", "100 %"),
                english.shortCommand("Set the lights to one hundred percent"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "volume", "25 %"),
                english.shortCommand("Volume twenty-five percent"));

        assertEquals(new ShortCommand(Intent.TURN_ON, "licht"), german.shortCommand("Licht an"));
        assertEquals(new ShortCommand(Intent.NEXT, null), german.shortCommand("Nächster, bitte"));
        assertEquals(new ShortCommand(Intent.NEXT, null), german.shortCommand("Naechster"));
        assertEquals(new ShortCommand(Intent.DECREASE, "lautstärke"), german.shortCommand("Leiser"));
        assertEquals(new ShortCommand(Intent.INCREASE, "licht"), german.shortCommand("Mach das Licht heller"));
        assertEquals(new ShortCommand(Intent.DECREASE, "licht"), german.shortCommand("Licht dimmen"));
        assertNull(german.shortCommand("Licht im Bad an"));
        assertNull(german.shortCommand("Licht 1 aus"));

        assertEquals(new ShortCommand(Intent.SET_VALUE, "licht", "30 %"), german.shortCommand("Licht 30 Prozent"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "licht", "35 %"),
                german.shortCommand("Licht auf fünfunddreißig Prozent"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "lautstärke", "50%"),
                german.shortCommand("Stell die Lautstärke auf 50%"));
    }

    @Test
    void recognizesOpeningAndClosingWhatTheUtteranceNames() {
        assertEquals(new ShortCommand(Intent.CLOSE, "blinds"), english.openCloseCommand("Close the blinds."));
        assertEquals(new ShortCommand(Intent.OPEN, "shades"), english.openCloseCommand("Open shades, please"));
        assertEquals(new ShortCommand(Intent.CLOSE, "garage door"), english.openCloseCommand("Shut the garage door"));
        assertEquals(new ShortCommand(Intent.OPEN, "kitchen blinds"),
                english.openCloseCommand("Raise the kitchen blinds"));
        assertEquals(new ShortCommand(Intent.CLOSE, "blinds"), english.openCloseCommand("Closed blinds."));
        assertEquals(new ShortCommand(Intent.OPEN, "shades"), english.openCloseCommand("Opened the shades"));
        assertNull(english.openCloseCommand("Close all the blinds"));
        assertNull(english.openCloseCommand("Close blinds 2"));
        assertNull(english.openCloseCommand("Open the blinds to 50%"));
        assertNull(english.openCloseCommand("Is the garage door open?"));
        assertNull(english.openCloseCommand("Close"));

        assertEquals(new ShortCommand(Intent.CLOSE, "rollläden"), german.openCloseCommand("Rollläden runter"));
        assertEquals(new ShortCommand(Intent.OPEN, "jalousien"), german.openCloseCommand("Mach die Jalousien auf"));
        assertEquals(new ShortCommand(Intent.OPEN, "rollläden im wohnzimmer"),
                german.openCloseCommand("Fahr die Rollläden im Wohnzimmer hoch"));
        assertEquals(new ShortCommand(Intent.CLOSE, "garagentor"), german.openCloseCommand("Schließe das Garagentor"));
        assertEquals(new ShortCommand(Intent.CLOSE, "rollos"), german.openCloseCommand("Macht die Rollos zu"));
        assertEquals(new ShortCommand(Intent.CLOSE, "rollläden"), german.openCloseCommand("Rollläden runterfahren"));
        assertEquals(new ShortCommand(Intent.OPEN, "jalousien"), german.openCloseCommand("Öffnet die Jalousien"));
        assertNull(german.openCloseCommand("Sind die Rollläden zu"));
        assertNull(german.openCloseCommand("Alle Rollläden runter"));
        assertNull(german.openCloseCommand("Rollladen 2 hoch"));
        assertNull(german.openCloseCommand("Schließ das Garagentor auf"));
        assertNull(german.openCloseCommand("Das Garagentor ist auf"));
        assertNull(german.openCloseCommand("Die Rollläden sind noch auf"));
    }

    @Test
    void readsSpelledOutNumbers() {
        assertEquals("0 %", english.normalizeValue("zero percent"));
        assertEquals("7", english.normalizeValue("Seven"));
        assertEquals("19 °C", english.normalizeValue("nineteen degrees celsius"));
        assertEquals("40 %", english.normalizeValue("forty percent"));
        assertEquals("99", english.normalizeValue("ninety nine"));
        assertEquals("100 %", english.normalizeValue("a hundred percent"));

        assertEquals("1", german.normalizeValue("eins"));
        assertEquals("12 %", german.normalizeValue("zwölf Prozent"));
        assertEquals("21 °C", german.normalizeValue("einundzwanzig Grad Celsius"));
        assertEquals("30", german.normalizeValue("dreissig"));
        assertEquals("100 %", german.normalizeValue("einhundert Prozent"));
        // "ein" alone is an article
        assertEquals("ein", german.normalizeValue("ein"));
    }

    @Test
    void recognizesColorTemperatureLabels() {
        assertTrue(english.namesColorTemperature("Color Temperature"));
        assertTrue(english.namesColorTemperature("Ceiling Light Colour Temp"));
        assertFalse(english.namesColorTemperature("Temperature Setpoint"));
        assertTrue(english.namesTemperature("Hue Lamp 1 Temp"));
        assertFalse(english.namesTemperature("Floor Lamp"));

        assertTrue(german.namesColorTemperature("Farbtemperatur"));
        assertTrue(german.namesColorTemperature("Color Temperature"));
        assertFalse(german.namesColorTemperature("Solltemperatur"));
        assertTrue(german.namesTemperature("Solltemperatur"));
    }
}
