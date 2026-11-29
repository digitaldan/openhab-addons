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
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;

/**
 * Real-model end-to-end evaluation of English utterances against the {@code demo.openhab.org} item snapshot.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class EnglishE2EModelOSGiTest extends AbstractE2EModelOSGiTest {

    @Override
    protected String readinessQuery() {
        return "What is the humidity?";
    }

    @Override
    protected Locale locale() {
        return Locale.ENGLISH;
    }

    @Override
    protected List<CommandCase> commandCases() {
        return List.of( //
                // Lights
                command("Turn on the garage light", "Garage_Light", OnOffType.ON), //
                command("Turn off the ground floor corridor light", "GroundFloor_Corridor_Light", OnOffType.OFF), //
                command("Turn on the office desk light", "Office_DeskLight", OnOffType.ON), //
                command("Switch off the kitchen shelf light", "Kitchen_ShelfLight", OnOffType.OFF), //
                command("Turn on the toilet mirror light", "Toilet_MirrorLight", OnOffType.ON), //
                command("Turn on the laundry room light", "LaundryRoom_Light", OnOffType.ON), //
                command("Turn off the cellar light", "Cellar_Light", OnOffType.OFF), //
                command("Turn on the basement corridor light", "Basement_Corridor_Light", OnOffType.ON), //
                command("Turn off the living room floor lamp", "LivingRoom_FloorLamp", OnOffType.OFF), //
                command("Switch on the lamp in the living room", "LivingRoom_FloorLamp", OnOffType.ON), //
                command("Turn off all lights", "gLights", OnOffType.OFF), //
                // Brightness and colors
                command("Dim the master bedroom light to 40%", "Bedroom_Light", new PercentType(40)), //
                command("Dim the living room floor lamp to 60%", "LivingRoom_FloorLamp", new PercentType(60)), //
                command("Set the office ceiling light to 70%", "Office_CeilingLight", new PercentType(70)), //
                command("Dim the bathroom light to 20 percent", "Bathroom_Light", new PercentType(20)), //
                command("Increase the guestroom light", "Guestroom_Light", IncreaseDecreaseType.INCREASE), //
                command("Brighten the kitchen ceiling light", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                command("Make it brighter in the kitchen", "Kitchen_CeilingLight", IncreaseDecreaseType.INCREASE), //
                command("Set the living room floor lamp to blue", "LivingRoom_FloorLamp", HSBType.BLUE), //
                command("Set Oliver's light stripe to green", "Child1_LightStripe", HSBType.GREEN), //
                // Shutters
                command("Close the living room shutter", "LivingRoom_Shutter", UpDownType.DOWN), //
                command("Stop the living room shutter", "LivingRoom_Shutter", StopMoveType.STOP), //
                command("Open the office shutter", "Office_Shutter", UpDownType.UP), //
                command("Open the guestroom shutter", "Guestroom_Shutter", UpDownType.UP), //
                command("Close the bathroom shutter", "Bathroom_Shutter", UpDownType.DOWN), //
                command("Set the kitchen shutter to 50%", "Kitchen_Shutter", new PercentType(50)), //
                command("Lower the blinds in the office", "Office_Shutter", UpDownType.DOWN), //
                command("Close all shutters", "gShutters", UpDownType.DOWN), //
                command("Open all shutters", "gShutters", UpDownType.UP), //
                // Climate
                command("Set living room temperature setpoint to 22 °C", "LivingRoom_HVAC_TemperatureSet",
                        QuantityType.valueOf("22 °C")), //
                command("Set the guestroom temperature to 19 degrees", "Guestroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("19 °C")), //
                command("Increase the office temperature setpoint", "Office_HVAC_TemperatureSet",
                        QuantityType.valueOf("22 °C")), //
                command("Make it warmer in the bedroom", "Bedroom_HVAC_TemperatureSet",
                        QuantityType.valueOf("21.5 °C")), //
                command("Turn on the heating in the ground floor corridor", "GroundFloor_Corridor_HVAC_Heating",
                        OnOffType.ON), //
                command("Turn off the heating in the bathroom", "Bathroom_HVAC_Heating", OnOffType.OFF), //
                command("Turn on the heater in the bathroom", "Bathroom_HVAC_Heating", OnOffType.ON), //
                command("Turn on the office AC", "Office_HVAC_AC", OnOffType.ON), //
                command("Turn off the master bedroom AC", "Bedroom_HVAC_AC", OnOffType.OFF), //
                command("Turn on the air conditioning in the guestroom", "Guestroom_HVAC_AC", OnOffType.ON), //
                command("Turn off all air conditioners", "gAC", OnOffType.OFF), //
                // Media
                command("Pause the kitchen speaker", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Play the kitchen speaker", "Kitchen_Speaker_Playback", PlayPauseType.PLAY), //
                command("Pause the music in the kitchen", "Kitchen_Speaker_Playback", PlayPauseType.PAUSE), //
                command("Next song on the living room receiver", "LivingRoom_Receiver_Playback", NextPreviousType.NEXT), //
                command("Previous song on the office speaker", "Office_Speaker_Playback", NextPreviousType.PREVIOUS), //
                command("Skip this song on the kitchen speaker", "Kitchen_Speaker_Playback", NextPreviousType.NEXT), //
                command("Set kitchen speaker volume to 35%", "Kitchen_Speaker_Volume", QuantityType.valueOf("35 %")), //
                command("Set the living room receiver volume to 40%", "LivingRoom_Receiver_Volume",
                        QuantityType.valueOf("40 %")), //
                command("Turn up the volume in the kitchen", "Kitchen_Speaker_Volume", QuantityType.valueOf("26 %")), //
                command("Turn up the office speaker volume", "Office_Speaker_Volume", QuantityType.valueOf("26 %")), //
                command("Toggle the office speaker power", "Office_Speaker_Power", OnOffType.OFF), //
                command("Turn off the living room receiver", "LivingRoom_Receiver_Power", OnOffType.OFF), //
                command("Set the living room receiver input to TV", "LivingRoom_Receiver_Input", new StringType("TV")), //
                command("Set the office speaker input to Radio", "Office_Speaker_Input", new StringType("FM")), //
                command("Set the kitchen speaker input to Media Server", "Kitchen_Speaker_Input",
                        new StringType("Server")), //
                // Locks
                command("Turn on the garage door lock", "Garage_BackDoor_Lock", OnOffType.ON));
    }

    @Override
    protected List<QueryCase> queryCases() {
        return List.of( //
                // Climate
                query("What is the current temperature in the bathroom?", "19.0 °C"), //
                query("What is the temperature in the kitchen?", "20.7 °C"), //
                query("How warm is it in the living room?", "20.3 °C"), //
                query("How warm is it in the office?", "19.6 °C"), //
                query("What's the temperature outside?", "8.7 °C"), //
                query("What is the humidity?", "Humidity is 95 %"), //
                query("What is the windspeed?", "Windspeed is"), //
                query("What is the current weather condition?", "scattered clouds"), //
                query("Is the heating in the living room on?", "Heating is on"), //
                // Windows, doors, and locks
                query("Is the guestroom window open?", "Guestroom Window is open"), //
                query("Is the office window open?", "Office Window is open"), //
                query("Is the kitchen window closed?", "Kitchen Window is closed"), //
                query("Is the front door open?", "Front Door is closed"), //
                query("Is the garage door open?", "Garage Door is open"), //
                query("Is the front door locked?", "Front Door Lock is unlocked"), //
                query("What is the garage door lock state?", "Garage Door Lock is unlocked"), //
                // Media
                query("What song is playing on the living room receiver?", "In the Air Tonight"), //
                query("What song is playing in the kitchen?", "Can' Hold Us"), //
                query("Who is the artist on the office speaker?", "Alan Walker"), //
                query("What is the kitchen speaker volume?", "25 %"), //
                // Energy, sun, and moon
                query("What is the grid power?", "Grid Power is 365 W"), //
                query("What is today's energy forecast?", "6.8"), //
                query("What is the daily solar production?", "6.94 kWh"), //
                // The test runtime lacks a currency provider, so the tariff state stays unavailable
                query("What is the electricity tariff?", "Electricity Tariff is"), //
                query("What is the battery SoC?", "0 %"), //
                query("What is the moon phase?", "Waxing gibbous"), //
                query("When is sunset?", "Sunset Time is"));
    }

    @Override
    protected List<RejectCase> rejectCases() {
        return List.of( //
                // Statements about a condition instead of a request
                reject("It is too dark in the kitchen"), //
                reject("It's too cold in the living room"), //
                reject("It is too warm in the kitchen"), //
                reject("Is it too dark in the kitchen?"), //
                reject("It is getting cold"), //
                reject("The music is too loud"), //
                reject("The kitchen light is broken"), //
                reject("My office is a mess"), //
                reject("I love my garage"), //
                reject("The weather is nice today"), //
                // Requests outside the smart home domain
                reject("I'm hungry"), //
                reject("Tell me a joke"), //
                reject("Who is the president of France?"), //
                reject("What's the capital of Germany?"), //
                reject("How is the traffic to work?"), //
                reject("Thank you"), //
                reject("Order a pizza"), //
                reject("Call my mom"), //
                reject("Set an alarm for 7 am"), //
                reject("Book a flight to Berlin"), //
                reject("What time is it?"), //
                reject("Remind me to buy milk"), //
                reject("How old are you?"), //
                reject("Lock the car"), //
                // Lock verbs are not mapped to commands, so security-relevant requests escalate
                reject("Lock the front door"), //
                // General knowledge questions about people, buildings, places, and nature
                reject("How tall is the Eiffel Tower?"), //
                reject("When was the Berlin Wall built?"), //
                reject("Who built the Empire State Building?"), //
                reject("How many people live in Berlin?"), //
                reject("What is the population of Munich?"), //
                reject("What is the temperature on Mars?"), //
                reject("How warm is the sun?"), //
                reject("What is the speed of light?"), //
                reject("How much power does a nuclear power plant produce?"), //
                reject("Who invented the light bulb?"), //
                reject("How old is the moon?"), //
                reject("What is the height of Mount Everest?"), //
                reject("Who is the lead singer of Coldplay?"), //
                reject("What is the boiling point of water?"), //
                reject("Which planet is closest to the sun?"), //
                reject("When does the Louvre open?"), //
                reject("Is the Golden Gate Bridge open?"), //
                reject("Who lives in the White House?"), //
                reject("What is the temperature of the sun?"), //
                reject("How much energy does the sun produce?"), //
                reject("What is the humidity in the Amazon rainforest?"), //
                reject("How fast is the wind on Jupiter?"), //
                // General knowledge with an "all" quantifier
                reject("How warm are all the planets?"), //
                reject("How much power do all power plants produce?"), //
                reject("What is the humidity of all clouds?"), //
                // Devices or content that do not exist
                reject("Turn on the TV"), //
                reject("Turn on the TV in the bedroom"), //
                reject("What's on TV tonight?"), //
                reject("Turn on the dishwasher"), //
                reject("Start the vacuum cleaner"), //
                reject("Set the oven to 200 degrees"), //
                reject("Open the pod bay doors"), //
                reject("Open the garage door"), //
                reject("Play some jazz"), //
                reject("Play Bohemian Rhapsody"), //
                reject("Turn on the lights in the attic"), //
                // Missing targets
                reject("Hello"), //
                reject("Lights"), //
                reject("Stop"), //
                reject("Turn it off"), //
                reject("Increase the brightness"), //
                // Ambiguous targets
                reject("Turn on the light in the office"), //
                reject("Turn off the heating"));
    }
}
