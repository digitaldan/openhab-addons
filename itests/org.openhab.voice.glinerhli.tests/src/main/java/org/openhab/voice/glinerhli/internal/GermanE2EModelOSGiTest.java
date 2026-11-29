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

import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;

/**
 * Real-model end-to-end evaluation of German utterances against the {@code demo.openhab.org} item snapshot.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class GermanE2EModelOSGiTest extends AbstractE2EModelOSGiTest {

    @Override
    protected String readinessQuery() {
        return "Wie ist die Temperatur im Büro?";
    }

    @Override
    protected Locale locale() {
        return Locale.GERMAN;
    }

    @Override
    protected List<CommandCase> commandCases() {
        return List.of( //
                // Lights
                command("Schalte das Licht im Schlafzimmer ein", "Bedroom_Light", OnOffType.ON), //
                command("Schalte das Licht in der Garage ein", "Garage_Light", OnOffType.ON), //
                command("Schalte das Licht in der Waschküche ein", "LaundryRoom_Light", OnOffType.ON), //
                command("Schalte die Schreibtischlampe im Büro ein", "Office_DeskLight", OnOffType.ON), //
                command("Schalte das Deckenlicht im Wohnzimmer ein", "LivingRoom_CeilingLight", OnOffType.ON), //
                command("Schalte das Flurlicht im Erdgeschoss aus", "GroundFloor_Corridor_Light", OnOffType.OFF), //
                command("Schalte das Kellerlicht aus", "Cellar_Light", OnOffType.OFF), //
                command("Schalte das Licht im Keller aus", "Cellar_Light", OnOffType.OFF), //
                command("Schalte das Licht im Hauswirtschaftsraum ein", "UtilityRoom_Light", OnOffType.ON), //
                command("Schalte das Spiegellicht in der Toilette ein", "Toilet_MirrorLight", OnOffType.ON), //
                command("Schalte das Regallicht in der Küche aus", "Kitchen_ShelfLight", OnOffType.OFF), //
                command("Schalte alle Lichter aus", "gLights", OnOffType.OFF), //
                // Brightness and colors
                command("Dimme das Licht im Schlafzimmer auf 25 Prozent", "Bedroom_Light", new PercentType(25)), //
                command("Dimme das Licht im Bad auf 50 Prozent", "Bathroom_Light", new PercentType(50)), //
                command("Mach das Licht im Gästezimmer dunkler", "Guestroom_Light", IncreaseDecreaseType.DECREASE), //
                command("Mach das Licht im Gästezimmer heller", "Guestroom_Light", IncreaseDecreaseType.INCREASE), //
                command("Dimme das Deckenlicht im Büro auf 70 Prozent", "Office_CeilingLight", new PercentType(70)), //
                command("Stell den Lichtstreifen von Oliver auf grün", "Child1_LightStripe", HSBType.GREEN), //
                command("Stell die Lampe im Wohnzimmer auf rot", "LivingRoom_FloorLamp", HSBType.RED), //
                command("Stell die Stehlampe im Wohnzimmer auf blau", "LivingRoom_FloorLamp", HSBType.BLUE), //
                // Shutters
                command("Öffne den Rollladen im Schlafzimmer", "Bedroom_Shutter", UpDownType.UP), //
                command("Öffne den Rollladen in der Küche", "Kitchen_Shutter", UpDownType.UP), //
                command("Fahre den Rollladen im Büro herunter", "Office_Shutter", UpDownType.DOWN), //
                command("Öffne den Rollladen im Gästezimmer", "Guestroom_Shutter", UpDownType.UP), //
                command("Schließe den Rollladen im Bad", "Bathroom_Shutter", UpDownType.DOWN), //
                command("Stell den Rollladen in der Küche auf 50 Prozent", "Kitchen_Shutter", new PercentType(50)), //
                command("Schließe alle Rollläden", "gShutters", UpDownType.DOWN), //
                command("Öffne alle Rollläden", "gShutters", UpDownType.UP), //
                // Climate
                command("Stell die Heizung im Wohnzimmer auf 21,5 Grad", "LivingRoom_HVAC_TemperatureSet",
                        QuantityType.valueOf("21.5 °C")), //
                command("Stell die Temperatur im Gästezimmer auf 19 Grad", "Guestroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("19 °C")), //
                command("Mach es wärmer im Schlafzimmer", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("21.5 °C")), //
                command("Erhöhe die Temperatur im Büro", "Office_HVAC_TemperatureSet", QuantityType.valueOf("22 °C")), //
                command("Mach die Heizung im Bad aus", "Bathroom_HVAC_Heating", OnOffType.OFF), //
                command("Schalte die Heizung im Flur im Erdgeschoss ein", "GroundFloor_Corridor_HVAC_Heating",
                        OnOffType.ON), //
                command("Schalte die Klimaanlage im Gästezimmer ein", "Guestroom_HVAC_AC", OnOffType.ON), //
                command("Schalte die Klimaanlage im Büro aus", "Office_HVAC_AC", OnOffType.OFF), //
                command("Schalte alle Klimaanlagen aus", "gAC", OnOffType.OFF), //
                // Media
                command("Pausiere die Musik in der Küche", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Nächster Titel im Büro", "Office_Speaker_Playback", NextPreviousType.NEXT), //
                command("Vorheriger Titel im Wohnzimmer", "LivingRoom_Receiver_Playback", NextPreviousType.PREVIOUS), //
                command("Stell die Lautstärke in der Küche auf 40 Prozent", "Kitchen_Speaker_Volume",
                        QuantityType.valueOf("40 %")), //
                command("Mach die Musik in der Küche leiser", "Kitchen_Speaker_Volume", QuantityType.valueOf("24 %")), //
                command("Mach den Lautsprecher im Büro lauter", "Office_Speaker_Volume", QuantityType.valueOf("26 %")), //
                command("Stell die Lautstärke im Wohnzimmer auf 30 Prozent", "LivingRoom_Receiver_Volume",
                        QuantityType.valueOf("30 %")), //
                command("Schalte den Lautsprecher in der Küche aus", "Kitchen_Speaker_Power", OnOffType.OFF), //
                command("Schalte den Receiver im Wohnzimmer aus", "LivingRoom_Receiver_Power", OnOffType.OFF), //
                command("Stell den Eingang des Receivers im Wohnzimmer auf TV", "LivingRoom_Receiver_Input",
                        new StringType("TV")), //
                command("Stell den Eingang des Lautsprechers im Büro auf Radio", "Office_Speaker_Input",
                        new StringType("FM")), //
                // Locks
                command("Schalte das Schloss der Garagentür ein", "Garage_BackDoor_Lock", OnOffType.ON));
    }

    @Override
    protected List<QueryCase> queryCases() {
        return List.of( //
                // Climate
                query("Wie ist die Temperatur im Büro?", "19,6 °C"), //
                query("Wie ist die Temperatur im Schlafzimmer?", "21,0 °C"), //
                query("Wie warm ist es im Wohnzimmer?", "20,3 °C"), //
                query("Wie warm ist es in der Küche?", "20,7 °C"), //
                query("Wie ist die Temperatur draußen?", "8,7 °C"), //
                query("Wie hoch ist die Luftfeuchtigkeit?", "95 %"), //
                query("Wie hoch ist die Außentemperatur?", "8,7 °C"), //
                query("Wie hoch ist die Windgeschwindigkeit?", "Windspeed is"), //
                query("Ist die Heizung im Bad an?", "Heating is on"), //
                // Windows and doors
                query("Ist das Fenster im Gästezimmer offen?", "Guestroom Window is open"), //
                query("Ist das Fenster im Büro offen?", "Office Window is open"), //
                query("Ist das Küchenfenster geschlossen?", "Kitchen Window is closed"), //
                query("Ist die Haustür geschlossen?", "Front Door is closed"), //
                query("Ist die Garagentür offen?", "Garage Door is open"), //
                query("Ist die Haustür abgeschlossen?", "Front Door Lock is unlocked"), //
                // Media
                query("Wie laut ist der Lautsprecher in der Küche?", "25 %"), //
                query("Welches Lied läuft in der Küche?", "Can' Hold Us"), //
                query("Wer ist der Interpret im Büro?", "Alan Walker"), //
                // Energy and moon
                // The test runtime lacks a currency provider, so the tariff state stays unavailable
                query("Wie hoch ist der Stromtarif?", "Electricity Tariff is"), //
                query("Wie ist der Ladestand der Batterie?", "0 %"), //
                query("Wie hoch ist die Netzleistung?", "Grid Power is 365 W"), //
                query("Wie hoch ist die Tagesproduktion?", "6,94 kWh"), //
                query("Wann ist Sonnenuntergang?", "Sunset Time is"), //
                query("Welche Mondphase haben wir?", "Waxing gibbous"));
    }

    @Override
    protected List<RejectCase> rejectCases() {
        return List.of( //
                // Statements about a condition instead of a request
                reject("Es ist zu dunkel in der Küche"), //
                reject("Mir ist kalt im Wohnzimmer"), //
                reject("Das Licht in der Küche ist kaputt"), //
                reject("Die Musik ist zu laut"), //
                reject("Im Schlafzimmer ist es zu hell"), //
                reject("Ich gehe jetzt schlafen"), //
                reject("Es wird kalt"), //
                // Requests outside the smart home domain
                reject("Erzähl mir einen Witz"), //
                reject("Wie spät ist es?"), //
                reject("Wie spät ist es in New York?"), //
                reject("Bestelle eine Pizza"), //
                reject("Wer ist der Präsident von Frankreich?"), //
                reject("Ich habe Hunger"), //
                reject("Mach mir einen Kaffee"), //
                reject("Ruf Mama an"), //
                reject("Wie wird das Wetter morgen?"), //
                reject("Guten Morgen"), //
                reject("Was ist die Hauptstadt von Deutschland?"), //
                reject("Wie ist der Verkehr zur Arbeit?"), //
                reject("Schließe das Auto ab"), //
                // General knowledge questions about people, buildings, places, and nature
                reject("Wie hoch ist der Eiffelturm?"), //
                reject("Wann wurde die Berliner Mauer gebaut?"), //
                reject("Wer hat die Glühbirne erfunden?"), //
                reject("Wie viele Menschen leben in Berlin?"), //
                reject("Wie warm ist die Sonne?"), //
                reject("Wie hoch ist die Temperatur auf dem Mars?"), //
                reject("Wie alt ist der Mond?"), //
                reject("Wie schnell ist das Licht?"), //
                reject("Wer ist der Bundeskanzler?"), //
                reject("Wie viel Strom erzeugt ein Atomkraftwerk?"), //
                reject("Welcher Planet ist der Sonne am nächsten?"), //
                reject("Wann öffnet das Museum?"), //
                reject("Ist der Kölner Dom offen?"), //
                reject("Wer wohnt im Weißen Haus?"), //
                reject("Wie lang ist der Rhein?"), //
                reject("Wer hat Faust geschrieben?"), //
                reject("Wie viel Energie produziert die Sonne?"), //
                reject("Wie hoch ist die Luftfeuchtigkeit in der Sahara?"), //
                reject("Wie warm ist es in der Wüste?"), //
                reject("Wie stark ist der Wind auf dem Mount Everest?"), //
                // General knowledge with an "all" quantifier
                reject("Wie warm sind alle Planeten?"), //
                reject("Wie viel Strom erzeugen alle Kraftwerke?"), //
                // Devices that do not exist
                reject("Schalte den Fernseher ein"), //
                reject("Schalte den Fernseher im Schlafzimmer ein"), //
                reject("Was kommt heute im Fernsehen?"), //
                reject("Schalte die Spülmaschine ein"), //
                reject("Spiele Bohemian Rhapsody"), //
                reject("Starte den Staubsauger"), //
                reject("Stell den Backofen auf 200 Grad"), //
                reject("Öffne die Garagentür"), //
                reject("Schalte das Licht auf dem Dachboden ein"), //
                // Missing targets
                reject("Hallo"), //
                reject("Danke"), //
                reject("Licht"), //
                reject("Schalte es aus"), //
                reject("Erhöhe die Helligkeit"), //
                // Ambiguous targets
                reject("Mach das Licht in der Küche an"), //
                reject("Mach das Licht im Büro an"), //
                reject("Schalte die Heizung im Flur aus"), //
                reject("Schalte die Heizung aus"));
    }
}
