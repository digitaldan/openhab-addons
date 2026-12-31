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
package org.openhab.binding.aqualinkrs.internal.client.iface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Tests {@link IaqTouchInterface}: the paged menu protocol assembly, the binary MAIN status decode, the
 * CTRL_READY full-command path and the {@code 0x00} touchscreen ack on the poll command, against the {@code iaqtouch.c}
 * blueprint.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class IaqTouchInterfaceTest {

    private static final int TOUCH_DEST = 0x33;

    private static final int CMD_PAGE_START = 0x23;
    private static final int CMD_PAGE_BUTTON = 0x24;
    private static final int CMD_PAGE_MSG = 0x25;
    private static final int CMD_PAGE_END = 0x28;
    private static final int CMD_POLL = 0x30;
    private static final int CMD_CTRL_READY = 0x31;
    private static final int CMD_MAIN_STATUS = 0x70;

    private final IaqTouchInterface touch = new IaqTouchInterface();

    @Test
    void ownsAqualinkTouchRange() {
        assertTrue(touch.ownsAddress(0x30));
        assertTrue(touch.ownsAddress(0x33));
        assertFalse(touch.ownsAddress(0x2F));
        assertFalse(touch.ownsAddress(0x08));
    }

    @Test
    void assemblesPagedMenuIntoDisplaySnapshot() {
        RecordingSink sink = new RecordingSink();
        RecordingDisplay display = new RecordingDisplay();
        touch.addDisplayListener(display);

        // PAGE_START (page type 0x36 = devices), then a message line, two buttons, then PAGE_END.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
        touch.onInboundFrame(messageLine(1, "Pool Temp"), sink);
        touch.onInboundFrame(messageLine(0, "72"), sink);
        touch.onInboundFrame(button(0, 0x01, "Filter\0Pump\0"), sink); // ON
        touch.onInboundFrame(button(1, 0x00, "Spa\0"), sink); // OFF
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // One snapshot published at PAGE_END with the assembled, index-ordered message lines.
        assertEquals(1, display.snapshots.size());
        List<String> lines = display.snapshots.get(0).lines();
        assertEquals(List.of("72", "Pool Temp"), lines);

        // The buttons drive equipment on/off device updates.
        DecodedDeviceUpdate filter = deviceUpdate(sink, "Filter Pump").orElseThrow();
        assertEquals(IndicatorState.ON, filter.indicator().orElseThrow());
        DecodedDeviceUpdate spa = deviceUpdate(sink, "Spa").orElseThrow();
        assertEquals(IndicatorState.OFF, spa.indicator().orElseThrow());
    }

    @Test
    void devicesPageStateSuffixedLabelMapsToSameDeviceAsHomePage() {
        RecordingSink sink = new RecordingSink();

        // Home page (0x01): bare "Pool Light" label, ON.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) 0x01 }), sink);
        touch.onInboundFrame(button(0, 0x01, "Pool\0Light\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Devices page (0x36): state-suffixed "Pool Light OFF" label, state byte 0x00 (OFF).
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
        touch.onInboundFrame(button(0, 0x00, "Pool\0Light\0OFF\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Both pages produced updates for the SAME device id "Pool Light" - no phantom "Pool Light OFF".
        List<DecodedDeviceUpdate> poolLight = sink.deviceUpdates.stream()
                .filter(u -> "Pool Light".equals(u.deviceId().value())).toList();
        assertEquals(2, poolLight.size(), "home + devices page both update the one 'Pool Light' device");
        assertTrue(sink.deviceUpdates.stream().noneMatch(u -> u.deviceId().value().contains("OFF")),
                "no phantom '<name> OFF' device id");

        // Power comes from the state byte: ON on the home page, OFF on the devices page.
        assertEquals(IndicatorState.ON, poolLight.get(0).indicator().orElseThrow());
        assertEquals(IndicatorState.OFF, poolLight.get(1).indicator().orElseThrow());

        // A light label maps to the COLOR_LIGHT kind, not the old hardcoded AUXILIARY.
        assertEquals(DeviceKind.COLOR_LIGHT, poolLight.get(0).kind());
    }

    @Test
    void devicesPageKindsAreMappedFromLabel() {
        RecordingSink sink = new RecordingSink();

        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
        touch.onInboundFrame(button(0, 0x01, "Filter\0Pump\0OFF\0"), sink); // -> FILTER_PUMP
        touch.onInboundFrame(button(1, 0x01, "Spa\0OFF\0"), sink); // -> SPA
        touch.onInboundFrame(button(2, 0x01, "Booster\0Pump\0OFF\0"), sink); // -> VARIABLE_SPEED_PUMP
        touch.onInboundFrame(button(3, 0x01, "Spa\0Light\0OFF\0"), sink); // -> COLOR_LIGHT
        touch.onInboundFrame(button(4, 0x01, "Vanshng\0Edge\0OFF\0"), sink); // -> AUXILIARY
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertEquals(DeviceKind.FILTER_PUMP, kindOf(sink, "Filter Pump"));
        assertEquals(DeviceKind.SPA, kindOf(sink, "Spa"));
        assertEquals(DeviceKind.VARIABLE_SPEED_PUMP, kindOf(sink, "Booster Pump"));
        assertEquals(DeviceKind.COLOR_LIGHT, kindOf(sink, "Spa Light"));
        assertEquals(DeviceKind.AUXILIARY, kindOf(sink, "Vanshng Edge"));
    }

    @Test
    void heaterButtonsMapToStableHeaterIds() {
        RecordingSink sink = new RecordingSink();

        // The home-page "Pool Heat" / "Spa Heat" power buttons route to the same stable ids the Set Temp page uses, so
        // power and setpoint merge onto one heater device rather than a phantom "Pool Heat" beside "pool-heater".
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) 0x01 }), sink);
        touch.onInboundFrame(button(0, 0x01, "Pool\0Heat\0"), sink);
        touch.onInboundFrame(button(1, 0x00, "Spa\0Heat\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        DecodedDeviceUpdate pool = deviceUpdateById(sink, "pool-heater").orElseThrow();
        assertEquals(DeviceKind.POOL_HEATER, pool.kind());
        assertEquals(IndicatorState.ON, pool.indicator().orElseThrow());
        DecodedDeviceUpdate spa = deviceUpdateById(sink, "spa-heater").orElseThrow();
        assertEquals(DeviceKind.SPA_HEATER, spa.kind());
        assertEquals(IndicatorState.OFF, spa.indicator().orElseThrow());
    }

    @Test
    void speedAdjustButtonsAreNotDevices() {
        RecordingSink sink = new RecordingSink();

        // The "VSPn Spd ADJ" navigation buttons on the Devices page open the speed editor; they are not on/off devices.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
        touch.onInboundFrame(button(0, 0x00, "VSP1\0Spd\0ADJ\0"), sink);
        touch.onInboundFrame(button(1, 0x00, "VSP2\0Spd\0ADJ\0"), sink);
        touch.onInboundFrame(button(2, 0x01, "Filter\0Pump\0OFF\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertTrue(sink.deviceUpdates.stream().noneMatch(u -> u.deviceId().value().contains("ADJ")),
                "speed-adjust buttons must not become devices");
        assertTrue(deviceUpdate(sink, "Filter Pump").isPresent(), "real device buttons still decode");
    }

    @Test
    @Timeout(10)
    void awaitNextPageCancelsTimeoutTaskWhenPageArrives() throws Exception {
        RecordingSink sink = new RecordingSink();
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1);
        // With remove-on-cancel, a cancelled task is purged from the work queue, so the queue size reflects whether the
        // timeout task is still pending.
        scheduler.setRemoveOnCancelPolicy(true);
        try {
            CompletableFuture<Integer> waiter = touch.awaitNextPage(Duration.ofSeconds(30), scheduler);
            assertFalse(waiter.isDone());
            assertEquals(1, scheduler.getQueue().size(), "timeout task should be scheduled while waiting");

            // The page arrives normally; the waiter completes and its timeout task must be cancelled, not left pending.
            touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
            touch.onInboundFrame(messageLine(0, "Ready"), sink);
            touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

            assertEquals(0x36, waiter.get(1, TimeUnit.SECONDS));
            assertEquals(0, scheduler.getQueue().size(), "timeout task should be cancelled when the page arrives");
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void colorPageCompletesOnManualEndButtonWithoutPageEnd() throws Exception {
        RecordingSink sink = new RecordingSink();
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1);
        try {
            CompletableFuture<Integer> waiter = touch.awaitNextPage(Duration.ofSeconds(5), scheduler);

            // Colour-light page (0x48): a few mode buttons, then the terminating button (index 14, type 0x00) that the
            // panel uses INSTEAD of a PAGE_END to finish this page. No CMD_PAGE_END is sent.
            touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_COLOR_LIGHT }), sink);
            touch.onInboundFrame(button(0, 0x00, "SAm"), sink);
            touch.onInboundFrame(button(1, 0x00, "Party"), sink);
            touch.onInboundFrame(button(2, 0x00, "Royal"), sink);
            touch.onInboundFrame(buttonTyped(14, 0x00, 0x00, ""), sink); // manual page end

            // The page is considered complete: the navigation waiter is released with the colour page id, and the mode
            // buttons are queryable, even though no PAGE_END arrived.
            assertEquals(IaqTouchInterface.PAGE_COLOR_LIGHT, waiter.get(1, TimeUnit.SECONDS));
            assertEquals(IaqTouchInterface.PAGE_COLOR_LIGHT, touch.currentPageId());
            assertEquals(0x13, touch.findButtonKeycode("Royal")); // grid key for slot 2
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void decodesOneTouchPageButtonsAsVirtualButtonScenes() {
        RecordingSink sink = new RecordingSink();

        // OneTouch page (0x4d): scene buttons with on/off state.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_ONETOUCH }), sink);
        touch.onInboundFrame(button(0, 0x01, "Clean\0Mode\0ON\0"), sink); // ON
        touch.onInboundFrame(button(1, 0x00, "All\0OFF\0OFF\0"), sink); // OFF
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertEquals(DeviceKind.VIRTUAL_BUTTON, kindOf(sink, "Clean Mode"));
        assertEquals(DeviceKind.VIRTUAL_BUTTON, kindOf(sink, "All OFF"));
        assertEquals(IndicatorState.ON, deviceUpdate(sink, "Clean Mode").orElseThrow().indicator().orElseThrow());
        assertEquals(IndicatorState.OFF, deviceUpdate(sink, "All OFF").orElseThrow().indicator().orElseThrow());
    }

    @Test
    void learnedMacroLabelIsClassifiedAsSceneOnTheDevicesPageToo() {
        RecordingSink sink = new RecordingSink();

        // First learn "Clean Mode" is a scene from the OneTouch page.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_ONETOUCH }), sink);
        touch.onInboundFrame(button(0, 0x00, "Clean\0Mode\0OFF\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // The same label later appearing as a button on the Devices continuation page is still a scene, not an aux.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x35 }), sink);
        touch.onInboundFrame(button(0, 0x01, "Clean\0Mode\0ON\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertEquals(DeviceKind.VIRTUAL_BUTTON, kindOf(sink, "Clean Mode"));
    }

    @Test
    void decodes1TouchStatusScenesAsVirtualButtons() {
        // Real 0x71 (CMD_IAQ_1TOUCH_STATUS) scene list from the live panel: 5 OneTouch macros, Clean Mode ON. They must
        // decode as VIRTUAL_BUTTON (scene channel groups) with their names intact, not AUXILIARY.
        RecordingSink sink = new RecordingSink();
        byte[] payload = oneTouchStatus(new int[] { 0x00, 0x00, 0x01, 0x00, 0x00 },
                new String[] { "All OFF", "Spa Mode", "Clean Mode", "Pool Mode", "Clean Hi" });
        touch.onInboundFrame(BusFrame.jandy(TOUCH_DEST, 0x71, payload), sink);

        assertEquals(DeviceKind.VIRTUAL_BUTTON, kindOf(sink, "Clean Mode"));
        assertEquals(DeviceKind.VIRTUAL_BUTTON, kindOf(sink, "Pool Mode"));
        assertEquals(DeviceKind.VIRTUAL_BUTTON, kindOf(sink, "All OFF"),
                "scene name kept as-is, not stripped to 'All'");
        assertEquals(IndicatorState.ON, deviceUpdate(sink, "Clean Mode").orElseThrow().indicator().orElseThrow());
        assertEquals(IndicatorState.OFF, deviceUpdate(sink, "Clean Hi").orElseThrow().indicator().orElseThrow());
    }

    /** Builds a 0x71 CMD_IAQ_1TOUCH_STATUS payload: numLabels, a diagnostic type block, then status+len+label each. */
    private static byte[] oneTouchStatus(int[] statuses, String[] names) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write(names.length);
        for (int i = 0; i < names.length; i++) {
            out.write(i + 1);
        }
        for (int i = 0; i < names.length; i++) {
            byte[] name = names[i].getBytes(StandardCharsets.US_ASCII);
            out.write(statuses[i]);
            out.write(name.length);
            out.writeBytes(name);
        }
        return out.toByteArray();
    }

    @Test
    void hasNextDevicePageDetectsNextPageArrowButton() {
        RecordingSink sink = new RecordingSink();

        // A Devices page whose slot 16 carries a type-0x03 "next page" arrow.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
        touch.onInboundFrame(button(0, 0x00, "Filter\0Pump\0OFF\0"), sink);
        touch.onInboundFrame(buttonTyped(IaqTouchInterface.NEXT_PAGE_BUTTON_INDEX, 0x00,
                IaqTouchInterface.NEXT_PAGE_BUTTON_TYPE, ""), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);
        assertTrue(touch.hasNextDevicePage(), "next-page arrow should be detected");

        // A Devices page without that arrow.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
        touch.onInboundFrame(button(0, 0x00, "Filter\0Pump\0OFF\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);
        assertFalse(touch.hasNextDevicePage(), "no next-page arrow should be reported when slot 16 is empty");
    }

    @Test
    void decodesSetTempPageHeaterSetpointsFromButtons() {
        RecordingSink sink = new RecordingSink();

        // Set Temp page (0x39): button "Pool Heat 80" and button "Spa Heat 102".
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) 0x39 }), sink);
        touch.onInboundFrame(button(0, 0x00, "Pool\0Heat\0" + "80"), sink);
        touch.onInboundFrame(button(2, 0x00, "Spa\0Heat\0" + "102"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        DecodedDeviceUpdate pool = deviceUpdateById(sink, "pool-heater").orElseThrow();
        assertEquals(80.0, pool.setpoint().orElseThrow().value());
        assertEquals(TemperatureUnit.FAHRENHEIT, pool.setpoint().orElseThrow().unit());

        DecodedDeviceUpdate spa = deviceUpdateById(sink, "spa-heater").orElseThrow();
        assertEquals(102.0, spa.setpoint().orElseThrow().value());

        assertEquals(0x39, touch.currentPageId());
    }

    @Test
    void decodesHomeTemperaturesFromStatusLinesAndLeavesUnavailableUnknown() {
        RecordingSink sink = new RecordingSink();

        // Home page (0x01): status line 0 = pool value ("--" = unavailable), line 1 = air value, lines 4/5 = labels.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) 0x01 }), sink);
        touch.onInboundFrame(messageLine(0, "--"), sink);
        touch.onInboundFrame(messageLine(1, "89"), sink);
        touch.onInboundFrame(messageLine(4, "Pool Temp"), sink);
        touch.onInboundFrame(messageLine(5, "Air Temp"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        DecodedSystemUpdate temps = sink.systemUpdates.stream().filter(u -> u.airTemp().isPresent()).findFirst()
                .orElseThrow();
        assertEquals(89.0, temps.airTemp().orElseThrow().value());
        assertEquals(TemperatureUnit.FAHRENHEIT, temps.airTemp().orElseThrow().unit());
        assertTrue(temps.poolTemp().isEmpty(), "a '--' pool reading must stay unknown, not 0");
    }

    @Test
    void decodesSingleBodyTemp1Temp2SetpointButtons() {
        RecordingSink sink = new RecordingSink();

        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) 0x39 }), sink);
        touch.onInboundFrame(button(0, 0x00, "Temp1\0" + "55"), sink);
        touch.onInboundFrame(button(1, 0x00, "Temp2\0" + "60"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertEquals(55.0, deviceUpdateById(sink, "pool-heater").orElseThrow().setpoint().orElseThrow().value());
        assertEquals(60.0, deviceUpdateById(sink, "spa-heater").orElseThrow().setpoint().orElseThrow().value());
    }

    @Test
    void decodesMainStatusTemperaturesAndPower() {
        RecordingSink sink = new RecordingSink();

        // numberBytes = 11; types at payload[1..12] (i=0..11); values at payload[13..24].
        int numberBytes = 11;
        byte[] payload = new byte[1 + (numberBytes + 1) * 2];
        payload[0] = (byte) numberBytes;
        int valueBase = 1 + numberBytes;
        for (int i = 0; i <= numberBytes; i++) {
            payload[1 + i] = (byte) i; // type matches slot, all "in order".
            payload[valueBase + i] = (byte) 0xff; // default "not present".
        }
        payload[valueBase + 0] = 0x01; // Filter Pump ON
        payload[valueBase + 9] = (byte) 75; // Air Temp
        payload[valueBase + 11] = (byte) 80; // Water Temp

        touch.onInboundFrame(BusFrame.jandy(TOUCH_DEST, CMD_MAIN_STATUS, payload), sink);

        DecodedSystemUpdate system = sink.systemUpdates.get(sink.systemUpdates.size() - 1);
        Temperature air = system.airTemp().orElseThrow();
        assertEquals(75.0, air.value());
        assertEquals(TemperatureUnit.FAHRENHEIT, air.unit());
        assertEquals(80.0, system.poolTemp().orElseThrow().value());
        assertTrue(system.spaTemp().isEmpty(), "spa off -> water temp routes to pool only");

        DecodedDeviceUpdate filter = deviceUpdate(sink, "Filter Pump").orElseThrow();
        assertEquals(IndicatorState.ON, filter.indicator().orElseThrow());
    }

    @Test
    void decodesRealMainStatusCaptureFromRs4Combo() {
        // Real 0x70 (CMD_IAQ_MAIN_STATUS) payload captured passively from the live RS-4 Combo panel (busmap), the
        // packet the panel streams to the AqualinkTouch address without any navigation. Guards the passive decode of
        // setpoints and the pool/spa WATER temperature (which the page-scrape path failed to provide).
        // numberBytes=0x0b; i0 FilterPump=01(on), i5 PoolSP=0x57(87), i7 SpaSP=0x68(104), i9 Air=0x62(98),
        // i11 Water=0x53(83).
        byte[] payload = { 0x0b, 0x00, 0x01, 0x02, 0x03, 0x05, 0x06, 0x07, 0x08, 0x0e, 0x0f, 0x1a, 0x01, 0x00, 0x00,
                0x00, 0x00, 0x57, 0x00, 0x68, 0x00, 0x62, 0x00, 0x53, 0x00, 0x00, 0x00 };
        RecordingSink sink = new RecordingSink();

        touch.onInboundFrame(BusFrame.jandy(TOUCH_DEST, CMD_MAIN_STATUS, payload), sink);

        DecodedSystemUpdate system = sink.systemUpdates.get(sink.systemUpdates.size() - 1);
        assertEquals(98.0, system.airTemp().orElseThrow().value());
        assertEquals(83.0, system.poolTemp().orElseThrow().value()); // spa off -> water temp routes to pool
        assertTrue(system.spaTemp().isEmpty(), "spa off -> spa water temp not set from this packet");
        assertEquals(IndicatorState.ON, deviceUpdate(sink, "Filter Pump").orElseThrow().indicator().orElseThrow());
        assertEquals(87.0, deviceUpdateById(sink, "pool-heater").orElseThrow().setpoint().orElseThrow().value());
        assertEquals(104.0, deviceUpdateById(sink, "spa-heater").orElseThrow().setpoint().orElseThrow().value());
        // Heater on/off is decoded from positions 1/3 (both off in this capture).
        assertTrue(hasIndicator(sink, "pool-heater", IndicatorState.OFF), "pool heater on/off decoded");
        assertTrue(hasIndicator(sink, "spa-heater", IndicatorState.OFF), "spa heater on/off decoded");
    }

    @Test
    void mainStatusRoutesWaterTempToActiveBody() {
        // The single water sensor reads the circulating body: with the spa ON, position-11 water temp must land on the
        // spa channel, not the pool (the dual-body bug we fixed).
        RecordingSink sink = new RecordingSink();
        int numberBytes = 11;
        byte[] payload = new byte[1 + (numberBytes + 1) * 2];
        payload[0] = (byte) numberBytes;
        int valueBase = 1 + numberBytes;
        for (int i = 0; i <= numberBytes; i++) {
            payload[1 + i] = (byte) i;
            payload[valueBase + i] = (byte) 0xff;
        }
        payload[valueBase + 2] = 0x01; // Spa ON
        payload[valueBase + 11] = (byte) 102; // Water Temp

        touch.onInboundFrame(BusFrame.jandy(TOUCH_DEST, CMD_MAIN_STATUS, payload), sink);

        DecodedSystemUpdate system = sink.systemUpdates.get(sink.systemUpdates.size() - 1);
        assertEquals(102.0, system.spaTemp().orElseThrow().value());
        assertTrue(system.poolTemp().isEmpty(), "spa on -> water temp routes to spa, not pool");
    }

    private static boolean hasIndicator(RecordingSink sink, String id, IndicatorState state) {
        return sink.deviceUpdates.stream().filter(u -> id.equals(u.deviceId().value()))
                .anyMatch(u -> u.indicator().map(state::equals).orElse(false));
    }

    @Test
    void neverClaimsTheIaqualinkRange() {
        // We must NEVER answer for any 0xa0-0xa3 (iAqualink2/Jandy Link) address - that range belongs to the iAqualink
        // web-connect gateway, and claiming it knocks the real gateway offline. We coexist by passively eavesdropping
        // the status it elicits (see eavesdropsBinaryStatusForAnyDestination), never by impersonating a gateway.
        IaqTouchInterface bound = new IaqTouchInterface(0x31);
        assertTrue(bound.ownsAddress(0x31), "owns its receive address");
        assertFalse(bound.ownsAddress(0xa1), "must not claim the paired iAqualink request slot");
        assertFalse(bound.ownsAddress(0xa0));
        assertFalse(bound.ownsAddress(0xa3));
    }

    @Test
    void eavesdropsBinaryStatusForAnyDestination() {
        // Coexistence: decode the iAqualink binary status (0x70/0x71/0x72) wherever it is addressed (e.g. the gateway's
        // 0x33), but never the page/poll frames - those are only decoded for owned addresses.
        assertTrue(touch.eavesdrops(BusFrame.jandy(0x33, 0x70, new byte[0])));
        assertTrue(touch.eavesdrops(BusFrame.jandy(0x33, 0x71, new byte[0])));
        assertTrue(touch.eavesdrops(BusFrame.jandy(0x33, 0x72, new byte[0])));
        assertFalse(touch.eavesdrops(BusFrame.jandy(0x33, 0x30, new byte[0])));
    }

    @Test
    void enabledIaqualinkRequestsStatusOnlyAfterStartup() {
        // With enableIaqualink the touchscreen also claims its paired request slot 0xa1 and requests the binary status
        // -
        // but only AFTER the panel's touchscreen startup message (0x29), and never before (AqualinkD's gotInit gate).
        IaqTouchInterface bound = new IaqTouchInterface(0x31, true,
                org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit.FAHRENHEIT);
        assertTrue(bound.ownsAddress(0xa1), "claims the iAqualink request slot when enabled");
        bound.computeResponse(BusFrame.jandy(0xa1, 0x00, new byte[0])); // probe -> register

        // Before startup, every request poll stays idle - no 0x3f get-status request is injected.
        for (int i = 0; i < IAQ_REQUEST_INTERVAL_GUARD; i++) {
            OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class,
                    bound.computeResponse(BusFrame.jandy(0xa1, 0x53, new byte[0])));
            assertEquals(0x53, ack.ackTypeByte(), "must not request status before the 0x29 startup");
        }

        // Panel brings up our touch device; now a get-status burst (0x3f 0x08 ...) is requested within the interval.
        bound.onInboundFrame(BusFrame.jandy(0x31, 0x29, new byte[0]), new RecordingSink());
        boolean requested = false;
        for (int i = 0; i < IAQ_REQUEST_INTERVAL_GUARD && !requested; i++) {
            OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class,
                    bound.computeResponse(BusFrame.jandy(0xa1, 0x53, new byte[0])));
            if (ack.ackTypeByte() == 0x3f) {
                assertEquals(0x08, ack.command(), "a burst starts with the get-main-status request");
                requested = true;
            }
        }
        assertTrue(requested, "requests status after startup");
    }

    /** Comfortably above the iAqualink request interval (101) so the burst is reached within the loop. */
    private static final int IAQ_REQUEST_INTERVAL_GUARD = 250;

    @Test
    void pollWithoutQueuedKeyYieldsAckType00() {
        OutboundResponse response = touch.computeResponse(BusFrame.jandy(TOUCH_DEST, CMD_POLL, new byte[0]));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, response);
        assertEquals(0x00, ack.ackTypeByte());
        assertEquals(0x00, ack.command());
    }

    @Test
    void pollAfterPressEchoesKeyWithAckType00() {
        touch.press(0x12); // KEY_IAQTCH_KEY02

        // A non-poll frame must not consume the queued key.
        OutboundResponse onMsg = touch.computeResponse(BusFrame.jandy(TOUCH_DEST, CMD_PAGE_MSG, new byte[] { 0x00 }));
        assertEquals(0x00, assertInstanceOf(OutboundResponse.Ack.class, onMsg).command());

        // The poll command pops the key, with the touchscreen ack type 0x00.
        OutboundResponse onPoll = touch.computeResponse(BusFrame.jandy(TOUCH_DEST, CMD_POLL, new byte[0]));
        OutboundResponse.Ack ack = assertInstanceOf(OutboundResponse.Ack.class, onPoll);
        assertEquals(0x00, ack.ackTypeByte());
        assertEquals(0x12, ack.command());
    }

    @Test
    void ctrlReadyWithQueuedControlCommandYieldsFullCommand() {
        touch.queueControlCommand("150");

        OutboundResponse response = touch.computeResponse(BusFrame.jandy(TOUCH_DEST, CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = assertInstanceOf(OutboundResponse.FullCommand.class, response);

        // The encoded frame is a Jandy 0x24 command to DEST 0x00 (DEV_MASTER) whose payload starts with 0x31 then the
        // ASCII digits "150" (0x31 0x35 0x30). Assert those bytes appear in order in the on-wire frame.
        byte[] bytes = full.frameBytes();
        assertContainsSubsequence(bytes, new byte[] { 0x00, 0x24, 0x31, 0x31, 0x35, 0x30 });

        // The pending command is consumed; a second CTRL_READY falls back to an ack.
        OutboundResponse again = touch.computeResponse(BusFrame.jandy(TOUCH_DEST, CMD_CTRL_READY, new byte[0]));
        assertInstanceOf(OutboundResponse.Ack.class, again);
    }

    @Test
    void ctrlReadyWithQueuedNumberYieldsNum2RsEncodedFullCommand() {
        touch.queueControlNumber(80);

        OutboundResponse response = touch.computeResponse(BusFrame.jandy(TOUCH_DEST, CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = assertInstanceOf(OutboundResponse.FullCommand.class, response);

        // num2iaqtRSset(80): digits '8' '0' left-aligned in a 6-byte field, NUL fill except a '0' (0x30) in slot 4 for
        // sub-1000 values. The full command is a Jandy 0x24 to DEV_MASTER (0x00) with payload 0x31 then that field.
        assertContainsSubsequence(full.frameBytes(), new byte[] { 0x00, 0x24, 0x31, '8', '0', 0x00, 0x00, 0x30, 0x00 });
    }

    @Test
    void findsButtonKeycodeByLabelPrefixAfterPageLoads() {
        RecordingSink sink = new RecordingSink();

        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { 0x36 }), sink);
        touch.onInboundFrame(button(0, 0x00, "Filter\0Pump\0"), sink); // index 0 -> grid key 0x11
        touch.onInboundFrame(button(2, 0x00, "Aux1\0OFF\0"), sink); // index 2 -> grid key 0x13
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertEquals(0x11, touch.findButtonKeycode("Filter Pump"));
        assertEquals(0x13, touch.findButtonKeycode("Aux1")); // prefix match ignores the trailing state
        assertEquals(IaqTouchInterface.NO_BUTTON, touch.findButtonKeycode("Aux9"));
    }

    @Test
    void readsTrailingButtonValueByLabelPrefix() {
        RecordingSink sink = new RecordingSink();

        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) 0x39 }), sink);
        touch.onInboundFrame(button(0, 0x00, "Pool\0Heat\0" + "82"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertEquals(82, touch.readButtonValue("Pool Heat").orElseThrow());
        assertTrue(touch.readButtonValue("Spa Heat").isEmpty());
    }

    @Test
    void ctrlReadyWithoutQueuedCommandYieldsAck() {
        OutboundResponse response = touch.computeResponse(BusFrame.jandy(TOUCH_DEST, CMD_CTRL_READY, new byte[0]));
        assertInstanceOf(OutboundResponse.Ack.class, response);
    }

    // ---- helpers ----

    private static BusFrame frame(int command, byte[] payload) {
        return BusFrame.jandy(TOUCH_DEST, command, payload);
    }

    /** PAGE_MSG frame: payload = index + ASCII text. */
    private static BusFrame messageLine(int index, String text) {
        byte[] ascii = text.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[1 + ascii.length];
        payload[0] = (byte) index;
        System.arraycopy(ascii, 0, payload, 1, ascii.length);
        return frame(CMD_PAGE_MSG, payload);
    }

    /** PAGE_BUTTON frame: payload = index, state, unknown, type, name (NUL-separated). */
    private static BusFrame button(int index, int state, String name) {
        return buttonTyped(index, state, 0x01, name);
    }

    /** PAGE_BUTTON frame with an explicit type byte (payload[3]). */
    private static BusFrame buttonTyped(int index, int state, int type, String name) {
        byte[] ascii = name.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[4 + ascii.length];
        payload[0] = (byte) index;
        payload[1] = (byte) state;
        payload[2] = 0x00; // unknown
        payload[3] = (byte) type;
        System.arraycopy(ascii, 0, payload, 4, ascii.length);
        return frame(CMD_PAGE_BUTTON, payload);
    }

    private static DeviceKind kindOf(RecordingSink sink, String id) {
        return deviceUpdateById(sink, id).orElseThrow().kind();
    }

    private static Optional<DecodedDeviceUpdate> deviceUpdate(RecordingSink sink, String label) {
        return sink.deviceUpdates.stream().filter(u -> u.label().map(label::equals).orElse(false))
                .reduce((first, second) -> second); // last update for the label
    }

    private static Optional<DecodedDeviceUpdate> deviceUpdateById(RecordingSink sink, String id) {
        return sink.deviceUpdates.stream().filter(u -> id.equals(u.deviceId().value()))
                .reduce((first, second) -> second); // last update for the device id
    }

    private static void assertContainsSubsequence(byte[] haystack, byte[] needle) {
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            boolean match = true;
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return;
            }
        }
        throw new AssertionError("Expected subsequence not found in encoded frame");
    }

    @NonNullByDefault
    private static final class RecordingSink implements PanelUpdateSink {
        final List<DecodedSystemUpdate> systemUpdates = new ArrayList<>();
        final List<DecodedDeviceUpdate> deviceUpdates = new ArrayList<>();

        @Override
        public void onDescriptorDiscovered(PanelDescriptor descriptor) {
        }

        @Override
        public void onDeviceUpdate(DecodedDeviceUpdate update) {
            deviceUpdates.add(update);
        }

        @Override
        public void onSystemUpdate(DecodedSystemUpdate update) {
            systemUpdates.add(update);
        }

        @Override
        public void onConnectionState(GatewayConnectionState state) {
        }
    }

    @NonNullByDefault
    private static final class RecordingDisplay implements DisplayListener {
        final List<DisplaySnapshot> snapshots = new ArrayList<>();

        @Override
        public void onDisplay(@Nullable DisplaySnapshot snapshot) {
            if (snapshot != null) {
                snapshots.add(snapshot);
            }
        }
    }
}
