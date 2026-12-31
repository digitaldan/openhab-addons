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
package org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.OutboundResponse;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;

/**
 * Tests the iAqualinkTouch <em>control</em> (write) sequences: heater setpoint, SWG percent and device on/off. Each
 * test
 * drives the real {@link IaqTouchInterface} with synthetic page frames and asserts that the right keys are emitted on
 * the poll, the right pages are reached, the full control command carries the requested value, and (for setpoints) the
 * sequence confirms the value re-read from the page.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class IaqTouchControlSequenceTest {

    private static final int TOUCH_DEST = 0x33;
    private static final int CMD_PAGE_START = 0x23;
    private static final int CMD_PAGE_BUTTON = 0x24;
    private static final int CMD_PAGE_MSG = 0x25;
    private static final int CMD_PAGE_END = 0x28;
    private static final int CMD_POLL = 0x30;
    private static final int CMD_CTRL_READY = 0x31;

    /** ACK_CMD_READY_CTRL: the key that asks the panel to start a full control command (prompts a CTRL_READY poll). */
    private static final int KEY_CTRL_READY_REQUEST = 0x80;
    /** Grid keycode for button index 0 (KEY_IAQTCH_KEY01). */
    private static final int KEY_BUTTON0 = 0x11;
    /** Grid keycode for button index 1 (KEY_IAQTCH_KEY02). */
    private static final int KEY_BUTTON1 = 0x12;
    /** Grid keycode for button index 2 (KEY_IAQTCH_KEY03). */
    private static final int KEY_BUTTON2 = 0x13;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "test-iaqt-ctrl");
        thread.setDaemon(true);
        return thread;
    });

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
    }

    @Test
    @Timeout(10)
    void heaterSetpointNavigatesPressesButtonSendsValueAndConfirms() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetSetpointSequence(touch, scheduler,
                IaqTouchSetSetpointSequence.Body.POOL, 80).run();

        // Navigate MENU then SET TEMP.
        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_TEMP, popKeyOnPoll(touch));

        // Set Temp page with the Pool Heat button at index 0 showing the current 78.
        loadSetTempPage(touch, sink, "Pool\0Heat\0" + "78", "Spa\0Heat\0" + "102");

        // The sequence presses the Pool Heat button's grid keycode (index 0). The panel does NOT serve a fresh page in
        // response; the sequence waits only for the key to be transmitted (mirrors waitfor_iaqt_queue2empty), then arms
        // the numeric control command.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));

        // The sequence has queued the numeric control command; the CTRL_READY poll yields the full command with "80".
        OutboundResponse response = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = (OutboundResponse.FullCommand) response;
        // Frame is a Jandy 0x24 to DEV_MASTER (0x00), payload 0x31 then num2iaqtRSset("80") = '8' '0' 0 0 0x30 0.
        assertSubsequence(full.frameBytes(), new byte[] { 0x00, 0x24, 0x31, '8', '0', 0x00, 0x00, 0x30, 0x00 });

        // The panel re-streams the edited Pool Heat button with the new value 80 (CMD_IAQ_PAGE_BUTTON); the sequence
        // confirms off that button and completes.
        touch.onInboundFrame(button(0, "Pool\0Heat\0" + "80"), sink);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void heaterSetpointRequestsCtrlReadyBeforeCommittingValue() throws Exception {
        // Regression: the panel only issues a CMD_IAQ_CTRL_READY poll AFTER it receives the ACK_CMD_READY_CTRL request
        // key (0x80). Without that key the panel never asks for the full command and the write stalls (the live
        // failure).
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetSetpointSequence(touch, scheduler,
                IaqTouchSetSetpointSequence.Body.POOL, 80).run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_TEMP, popKeyOnPoll(touch));
        loadSetTempPage(touch, sink, "Pool\0Heat\0" + "78", "Spa\0Heat\0" + "102");

        // The heater button key is pressed first.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        // Queueing the value also queues the ACK_CMD_READY_CTRL request key (0x80), which the panel pops on its poll.
        assertEquals(KEY_CTRL_READY_REQUEST, popKeyOnPoll(touch));
        // Only now does the panel ask for the full command; it carries the requested value.
        OutboundResponse response = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = (OutboundResponse.FullCommand) response;
        assertSubsequence(full.frameBytes(), new byte[] { 0x00, 0x24, 0x31, '8', '0', 0x00, 0x00, 0x30, 0x00 });

        touch.onInboundFrame(button(0, "Pool\0Heat\0" + "80"), sink);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void heaterSetpointFailsWhenValueNotConfirmed() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetSetpointSequence(touch, scheduler,
                IaqTouchSetSetpointSequence.Body.POOL, 80).run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_TEMP, popKeyOnPoll(touch));
        loadSetTempPage(touch, sink, "Pool\0Heat\0" + "78", "Spa\0Heat\0" + "102");
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        OutboundResponse response = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        assertTrue(response instanceof OutboundResponse.FullCommand, "control command should be emitted on CTRL_READY");

        // The panel re-streams the button but the value did not change (still 78); the sequence must fail rather than
        // report ok.
        touch.onInboundFrame(button(0, "Pool\0Heat\0" + "78"), sink);
        ExecutionException ex = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
        assertTrue(ex.getCause() instanceof IllegalStateException, "expected confirmation failure");
    }

    @Test
    @Timeout(10)
    void spaHeaterSetpointTargetsSpaButton() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetSetpointSequence(touch, scheduler,
                IaqTouchSetSetpointSequence.Body.SPA, 100).run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_TEMP, popKeyOnPoll(touch));
        // Spa Heat button is at index 2.
        loadSetTempPage(touch, sink, "Pool\0Heat\0" + "80", "Spa\0Heat\0" + "99");

        // The sequence presses the Spa Heat button's grid keycode (index 2), not the pool one.
        assertEquals(KEY_BUTTON2, popKeyOnPoll(touch));
        OutboundResponse response = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = (OutboundResponse.FullCommand) response;
        // num2iaqtRSset(100) = '1' '0' '0' 0 0x30 0 (the 0x30 sits in slot 4 for sub-1000 values).
        assertSubsequence(full.frameBytes(), new byte[] { 0x00, 0x24, 0x31, '1', '0', '0', 0x00, 0x30, 0x00 });
        // The panel re-streams the edited Spa Heat button with the new value 100; the sequence confirms and completes.
        touch.onInboundFrame(button(2, "Spa\0Heat\0" + "100"), sink);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void swgPercentNavigatesPressesPoolAndSendsValue() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetSwgSequence(touch, scheduler, IaqTouchSetSwgSequence.Body.POOL, 50)
                .run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_AQUAPURE, popKeyOnPoll(touch));

        // Set Aquapure page with a Pool button at index 0 and a Spa button at index 2.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_SWG }), sink);
        touch.onInboundFrame(button(0, "Pool"), sink);
        touch.onInboundFrame(button(2, "Spa"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // The sequence presses the Pool button's grid keycode (index 0); the panel pops it on the poll. The sequence
        // then waits only for that key to be on the wire (mirrors waitfor_iaqt_queue2empty), not a fresh PAGE_END.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));

        // Regression: queueing the value also queues the ACK_CMD_READY_CTRL request key (0x80), which the panel must
        // receive before it will poll CTRL_READY (the missing-0x80 bug this fix addresses).
        assertEquals(KEY_CTRL_READY_REQUEST, popKeyOnPoll(touch));

        // Only now does the panel ask for the full command; it carries the percent 50.
        OutboundResponse response = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = (OutboundResponse.FullCommand) response;
        assertSubsequence(full.frameBytes(), new byte[] { 0x00, 0x24, 0x31, '5', '0', 0x00, 0x00, 0x30, 0x00 });

        // The panel re-streams a page button acknowledging the command; the sequence completes.
        touch.onInboundFrame(button(0, "Pool"), sink);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void swgPercentRequestsCtrlReadyBeforeCommittingValue() throws Exception {
        // The 0x80 request key must precede the 0x24 full command (the same missing-0x80 bug fixed for the setpoint
        // write). This asserts the exact key ordering: body button, then 0x80, then the CTRL_READY full command.
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetSwgSequence(touch, scheduler, IaqTouchSetSwgSequence.Body.SPA, 100)
                .run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_AQUAPURE, popKeyOnPoll(touch));

        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_SWG }), sink);
        touch.onInboundFrame(button(0, "Pool"), sink);
        touch.onInboundFrame(button(2, "Spa"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Spa body button is at index 2.
        assertEquals(KEY_BUTTON2, popKeyOnPoll(touch));
        // The ACK_CMD_READY_CTRL request key (0x80) is emitted BEFORE the full command.
        assertEquals(KEY_CTRL_READY_REQUEST, popKeyOnPoll(touch));
        OutboundResponse response = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = (OutboundResponse.FullCommand) response;
        assertSubsequence(full.frameBytes(), new byte[] { 0x00, 0x24, 0x31, '1', '0', '0', 0x00, 0x30, 0x00 });

        touch.onInboundFrame(button(2, "Spa"), sink);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void boostNavigatesAquapurePressesQuickBoostThenStart() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetBoostSequence(touch, scheduler, true).run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_AQUAPURE, popKeyOnPoll(touch));

        // Set Aquapure page with a Quick Boost button at index 2.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_SWG }), sink);
        touch.onInboundFrame(button(0, "Pool"), sink);
        touch.onInboundFrame(button(2, "Quick\0Boost"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Press Quick Boost (index 2); the Quick Boost page loads.
        assertEquals(KEY_BUTTON2, popKeyOnPoll(touch));
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_QBOOST }), sink);
        touch.onInboundFrame(button(0, "Start"), sink);
        touch.onInboundFrame(button(1, "Stop"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Boost-on presses Start (index 0); the panel re-renders and the sequence completes.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_SET_QBOOST);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void boostOffPressesStop() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetBoostSequence(touch, scheduler, false).run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_AQUAPURE, popKeyOnPoll(touch));
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_SWG }), sink);
        touch.onInboundFrame(button(2, "Quick\0Boost"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        assertEquals(KEY_BUTTON2, popKeyOnPoll(touch));
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_QBOOST }), sink);
        touch.onInboundFrame(button(0, "Start"), sink);
        touch.onInboundFrame(button(1, "Stop"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Boost-off presses Stop (index 1).
        assertEquals(KEY_BUTTON1, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_SET_QBOOST);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void pumpSpeedNavigatesDevicesPressesAdjustAndSendsRpm() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetSpeedSequence(touch, scheduler, List.of("VSP1 Spd ADJ"), 2500)
                .run();

        assertEquals(IaqTouchInterface.KEY_HOME, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_HOME);
        assertEquals(IaqTouchInterface.KEY_DEVICES, popKeyOnPoll(touch));

        // Devices page with the VSP1 Spd ADJ button at index 2.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_DEVICES }), sink);
        touch.onInboundFrame(button(0, "Filter\0Pump"), sink);
        touch.onInboundFrame(button(2, "VSP1\0Spd\0ADJ"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Press the ADJ button (index 2); the speed-edit page loads.
        assertEquals(KEY_BUTTON2, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_SET_VSP);

        // Regression: the ACK_CMD_READY_CTRL request key (0x80) precedes the full command.
        assertEquals(KEY_CTRL_READY_REQUEST, popKeyOnPoll(touch));
        OutboundResponse response = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand full = (OutboundResponse.FullCommand) response;
        // num2iaqtRSset(2500) = '2' '5' '0' '0' 0 0 (four digits, no 0x30 slot for >= 1000 values).
        assertSubsequence(full.frameBytes(), new byte[] { 0x00, 0x24, 0x31, '2', '5', '0', '0' });

        // The panel serves the next page back; the sequence completes.
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_DEVICES);
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void getSetpointsAlsoReadsFreezeProtection() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchGetSetpointsSequence(touch, scheduler).run();

        // MENU -> SET TEMP (decodes heater setpoints).
        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_TEMP, popKeyOnPoll(touch));
        loadSetTempPage(touch, sink, "Pool\0Heat\0" + "80", "Spa\0Heat\0" + "102");

        // MENU again -> SYSTEM SETUP (carries the Freeze Protection button at index 0).
        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SYSTEM_SETUP, popKeyOnPoll(touch));
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SYSTEM_SETUP }), sink);
        touch.onInboundFrame(button(0, "Freeze\0Protection"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Press the Freeze Protection button (index 0); the Freeze Protection page loads with the setpoint on line 0.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_FREEZE_PROTECT }), sink);
        touch.onInboundFrame(messageLine(0, "38 F"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        result.get(5, TimeUnit.SECONDS);

        // The freeze setpoint (38 F) was emitted onto the system update.
        assertTrue(
                sink.systemUpdates.stream()
                        .anyMatch(u -> u.freezeSetpoint().map(t -> (int) t.toFahrenheit().value() == 38).orElse(false)),
                "expected a freeze setpoint of 38 F to be emitted");
    }

    @Test
    @Timeout(10)
    void deviceOnOffNavigatesDevicesPageAndPressesDeviceButton() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchDeviceOnOffSequence(touch, scheduler, "Aux1").run();

        // Navigate HOME then DEVICES.
        assertEquals(IaqTouchInterface.KEY_HOME, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_HOME);
        assertEquals(IaqTouchInterface.KEY_DEVICES, popKeyOnPoll(touch));

        // Devices page with the Aux1 button at index 2.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_DEVICES }), sink);
        touch.onInboundFrame(button(0, "Filter\0Pump\0"), sink);
        touch.onInboundFrame(button(2, "Aux1\0OFF\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // The sequence presses Aux1's grid keycode (index 2) and completes once the toggle key is transmitted; it does
        // NOT press HOME afterwards (0x01 would be read as OK and cancel a colour light's turn-off).
        assertEquals(KEY_BUTTON2, popKeyOnPoll(touch));
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void deviceOnOffWalksToSecondDevicesPageViaNextArrow() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        // Aux6 lives on the SECOND Devices page; the first page only carries a next-page arrow.
        CompletableFuture<?> result = new IaqTouchDeviceOnOffSequence(touch, scheduler, "Aux6").run();

        assertEquals(IaqTouchInterface.KEY_HOME, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_HOME);
        assertEquals(IaqTouchInterface.KEY_DEVICES, popKeyOnPoll(touch));

        // First Devices page (0x36): no Aux6, but a type-0x03 next-page arrow at slot 16.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_DEVICES }), sink);
        touch.onInboundFrame(button(0, "Filter\0Pump\0OFF\0"), sink);
        touch.onInboundFrame(buttonTyped(IaqTouchInterface.NEXT_PAGE_BUTTON_INDEX, 0x00,
                IaqTouchInterface.NEXT_PAGE_BUTTON_TYPE, ""), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // The search presses NEXT_PAGE to advance the list.
        assertEquals(IaqTouchInterface.KEY_NEXT_PAGE, popKeyOnPoll(touch));

        // Second Devices page (0x35) carries Aux6 at slot 0.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_DEVICES2 }), sink);
        touch.onInboundFrame(button(0, "Aux6\0OFF\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Aux6's grid keycode (slot 0) is pressed to toggle it.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void deviceOnOffFailsWhenButtonAbsent() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchDeviceOnOffSequence(touch, scheduler, "Aux9").run();

        assertEquals(IaqTouchInterface.KEY_HOME, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_HOME);
        assertEquals(IaqTouchInterface.KEY_DEVICES, popKeyOnPoll(touch));

        // The Devices page never carries an "Aux9" button and has no next-page arrow. The search re-checks the page on
        // each re-stream the panel serves (the panel auto-cycles its device pages), so feed the same buttonless page
        // enough times to exhaust the view budget; the sequence then fails with a missing-button IllegalStateException.
        for (int i = 0; i < 14; i++) {
            touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_DEVICES }), sink);
            touch.onInboundFrame(button(0, "Filter\0Pump\0"), sink);
            touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);
        }

        ExecutionException ex = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
        assertTrue(ex.getCause() instanceof IllegalStateException, "expected missing-button failure");
    }

    @Test
    @Timeout(10)
    void colorModeOnOffLightNavigatesAndPressesModeButtonWithOffset() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        // Select "Cobalt Blue" on a light that is currently OFF (no confirmation popup).
        CompletableFuture<?> result = new IaqTouchSetColorModeSequence(touch, scheduler, "Pool Light", "Cobalt Blue")
                .run();

        assertEquals(IaqTouchInterface.KEY_HOME, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_HOME);
        assertEquals(IaqTouchInterface.KEY_DEVICES, popKeyOnPoll(touch));

        // Devices page: the Pool Light button at index 0, OFF.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_DEVICES }), sink);
        touch.onInboundFrame(button(0, 0x00, "Pool\0Light\0OFF\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // The sequence presses the light's grid keycode (index 0 -> 0x11).
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));

        // The colour-light page loads with the mode catalog the panel serves for this light.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_COLOR_LIGHT }), sink);
        touch.onInboundFrame(button(0, "Off"), sink);
        touch.onInboundFrame(button(1, "Sky\0Blue"), sink);
        touch.onInboundFrame(button(2, "Cobalt\0Blue"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // "Cobalt Blue" is the button at slot 2 (grid key 0x13) pressed with the colour offset (+0x10) = 0x23.
        assertEquals(KEY_BUTTON2 + IaqTouchInterface.COLOR_LIGHT_KEY_OFFSET, popKeyOnPoll(touch));
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void colorModeOnLightDismissesPopupWithOkFirst() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        CompletableFuture<?> result = new IaqTouchSetColorModeSequence(touch, scheduler, "Pool Light", "Sky Blue")
                .run();

        assertEquals(IaqTouchInterface.KEY_HOME, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_HOME);
        assertEquals(IaqTouchInterface.KEY_DEVICES, popKeyOnPoll(touch));

        // The Pool Light button is ON (state 0x01), so the panel will raise the "change colour while on?" popup.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_DEVICES }), sink);
        touch.onInboundFrame(button(0, 0x01, "Pool\0Light\0ON\0"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // The light button is pressed, then OK (0x01) is pressed to dismiss the popup.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        assertEquals(IaqTouchInterface.KEY_OK, popKeyOnPoll(touch));

        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_COLOR_LIGHT }), sink);
        touch.onInboundFrame(button(0, "Off"), sink);
        touch.onInboundFrame(button(1, "Sky\0Blue"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // "Sky Blue" is the button at slot 1 (grid key 0x12) pressed with the colour offset (+0x10).
        assertEquals(KEY_BUTTON1 + IaqTouchInterface.COLOR_LIGHT_KEY_OFFSET, popKeyOnPoll(touch));
        result.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(10)
    void clockSetsDateThenTimeWithSettimeEncoding() throws Exception {
        IaqTouchInterface touch = new IaqTouchInterface();
        RecordingSink sink = new RecordingSink();

        // 2026-06-23 14:05 -> date "06/23/26", time "02:05", PM.
        CompletableFuture<?> result = new IaqTouchSetClockSequence(touch, scheduler,
                java.time.LocalDateTime.of(2026, 6, 23, 14, 5)).run();

        assertEquals(IaqTouchInterface.KEY_MENU, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_MENU);
        assertEquals(IaqTouchInterface.KEY_SET_DATETIME, popKeyOnPoll(touch));

        // Set Time page: date button slot 0, time button slot 1, AM/PM already "PM" on message line 2.
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_TIME }), sink);
        touch.onInboundFrame(button(0, "06/23/26"), sink);
        touch.onInboundFrame(button(1, "02:05"), sink);
        touch.onInboundFrame(messageLine(2, "PM"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Press the date button (slot 0 -> 0x11); the date control command is queued.
        assertEquals(KEY_BUTTON0, popKeyOnPoll(touch));
        assertEquals(KEY_CTRL_READY_REQUEST, popKeyOnPoll(touch));
        OutboundResponse dateResp = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand dateFull = (OutboundResponse.FullCommand) dateResp;
        // Date is plain char2iaqtRSset: 0x31 then ASCII "06/23/26" then a NUL terminator.
        assertSubsequence(dateFull.frameBytes(),
                new byte[] { 0x00, 0x24, 0x31, '0', '6', '/', '2', '3', '/', '2', '6', 0x00 });
        // After the date commit the panel re-streams the full Set Time page (with the buttons and AM/PM line).
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_TIME }), sink);
        touch.onInboundFrame(button(0, "06/23/26"), sink);
        touch.onInboundFrame(button(1, "02:05"), sink);
        touch.onInboundFrame(messageLine(2, "PM"), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);

        // Press the time button (slot 1 -> 0x12); AM/PM already matches PM so no toggle; the time command is queued.
        assertEquals(KEY_BUTTON1, popKeyOnPoll(touch));
        assertEquals(KEY_CTRL_READY_REQUEST, popKeyOnPoll(touch));
        OutboundResponse timeResp = touch.computeResponse(frame(CMD_CTRL_READY, new byte[0]));
        OutboundResponse.FullCommand timeFull = (OutboundResponse.FullCommand) timeResp;
        // icct_settime: 0x31 then "02:05" then NUL then the fixed 0x30 0x32 0x00 insertion.
        assertSubsequence(timeFull.frameBytes(),
                new byte[] { 0x00, 0x24, 0x31, '0', '2', ':', '0', '5', 0x00, 0x30, 0x32, 0x00 });
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_SET_TIME);

        // The sequence returns home and completes.
        assertEquals(IaqTouchInterface.KEY_HOME, popKeyOnPoll(touch));
        loadEmptyPage(touch, sink, IaqTouchInterface.PAGE_HOME);
        result.get(5, TimeUnit.SECONDS);
    }

    // ---- helpers ----

    /** Polls the interface until it emits the armed key, draining the empty-ack polls the queue may produce first. */
    private static int popKeyOnPoll(IaqTouchInterface touch) {
        for (int attempt = 0; attempt < 5; attempt++) {
            OutboundResponse response = touch.computeResponse(frame(CMD_POLL, new byte[0]));
            if (response instanceof OutboundResponse.Ack ack && ack.command() != 0x00) {
                return ack.command();
            }
        }
        throw new AssertionError("No key was emitted on the poll");
    }

    private static void loadEmptyPage(IaqTouchInterface touch, PanelUpdateSink sink, int pageId) {
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) pageId }), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);
    }

    private static void loadSetTempPage(IaqTouchInterface touch, PanelUpdateSink sink, String poolButton,
            String spaButton) {
        touch.onInboundFrame(frame(CMD_PAGE_START, new byte[] { (byte) IaqTouchInterface.PAGE_SET_TEMP }), sink);
        touch.onInboundFrame(button(0, poolButton), sink);
        touch.onInboundFrame(button(2, spaButton), sink);
        touch.onInboundFrame(frame(CMD_PAGE_END, new byte[0]), sink);
    }

    private static BusFrame frame(int command, byte[] payload) {
        return BusFrame.jandy(TOUCH_DEST, command, payload);
    }

    private static BusFrame messageLine(int index, String text) {
        byte[] ascii = text.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[1 + ascii.length];
        payload[0] = (byte) index;
        System.arraycopy(ascii, 0, payload, 1, ascii.length);
        return frame(CMD_PAGE_MSG, payload);
    }

    private static BusFrame button(int index, String name) {
        return button(index, 0x00, name);
    }

    private static BusFrame button(int index, int state, String name) {
        return buttonTyped(index, state, 0x01, name);
    }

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

    private static void assertSubsequence(byte[] haystack, byte[] needle) {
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
        final List<DecodedDeviceUpdate> deviceUpdates = new ArrayList<>();
        final List<DecodedSystemUpdate> systemUpdates = new ArrayList<>();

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
}
