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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.ack.AckMode;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.JandyFrameCodec;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * {@link ControlInterface} emulating the iAqualinkTouch touchscreen (addresses {@code 0x30-0x33}).
 * <p>
 * This is the most involved of the four interfaces because the panel drives a <em>paged menu protocol</em> rather than
 * a
 * flat message stream, and it has a second reply path where the daemon answers a poll with a full Jandy command instead
 * of an ack. Both behaviours are modelled here faithfully to {@code iaqtouch.c} (the behavioural blueprint; no C
 * identifiers are reused).
 *
 * <h2>Paged menu protocol</h2>
 *
 * A page is delimited by {@link #CMD_PAGE_START} ({@code 0x23}) and {@link #CMD_PAGE_END} ({@code 0x28}). Between those
 * the panel streams the page contents, which this class accumulates into a {@linkplain IaqTouchPage current page
 * model}:
 * <ul>
 * <li>{@link #CMD_PAGE_START}: payload[0] is the page type; the current page model is reset.</li>
 * <li>{@link #CMD_PAGE_BUTTON} ({@code 0x24}): payload[0]=button index, payload[1]=state, payload[2]=unknown,
 * payload[3]=type, payload[4..]=name (NUL-separated words rendered space-separated), mirroring
 * {@code processPageButton}
 * and the {@code PKT_IAQT_BUT*} offsets.</li>
 * <li>{@link #CMD_PAGE_MSG} ({@code 0x25}): payload[0]=line index, payload[1..]=text, mirroring
 * {@code processPageMessage} and the {@code PKT_IAQT_MSG*} offsets.</li>
 * <li>{@link #CMD_TABLE_MSG} ({@code 0x26}): payload[1]=row index, payload[2..]=text, mirroring
 * {@code processTableMessage}.</li>
 * <li>{@link #CMD_PAGE_END}: the page is finished; a {@link DisplaySnapshot} of the assembled message/table lines and
 * button labels is published (mirrors {@code processPage}).</li>
 * </ul>
 * The page state is held in cross-packet instance fields because the panel only streams each piece in its own frame.
 *
 * <h2>Status pages</h2>
 *
 * Independently of the menu pages, the panel emits binary status pages on {@link #CMD_MAIN_STATUS} ({@code 0x70}),
 * {@link #CMD_1TOUCH_STATUS} ({@code 0x71}) and {@link #CMD_AUX_STATUS} ({@code 0x72}). The MAIN page is a
 * positional list of {@code numberBytes} type/value pairs decoded into temperatures, heater setpoints and the
 * filter-pump/spa on-off state per {@code process_iAqualinkStatusPacket}. The 1TOUCH and AUX pages carry
 * length-prefixed label + status records decoded into per-device on/off updates.
 *
 * <h2>Ack / poll / control-ready</h2>
 *
 * The touchscreen base ack type is {@code ACK_ITOUCH} ({@code 0x00}); {@link #ackTypeByte(BusFrame)} returns it. The
 * queued key is only sent on the {@link #CMD_POLL} ({@code 0x30}) command (the touchscreen's equivalent of a STATUS
 * poll), so {@link #isStatusFrame(BusFrame)} is overridden accordingly. Finally, when a control command has been queued
 * and the panel asks {@link #CMD_CTRL_READY} ({@code 0x31}), {@link #computeResponse(BusFrame)} answers with a
 * {@link OutboundResponse.FullCommand} carrying a full Jandy {@code 0x24}/{@code 0x31} command frame instead of an ack,
 * mirroring the {@code send_aqt_cmd(ACK_CMD_READY_CTRL)} / queued {@code _iaqt_control_cmd} path.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class IaqTouchInterface extends AbstractControlInterface {

    /** {@code CMD_IAQ_PAGE_START}: begin a new menu page. */
    protected static final int CMD_PAGE_START = 0x23;
    /** {@code CMD_IAQ_PAGE_BUTTON}: a button on the current page. */
    protected static final int CMD_PAGE_BUTTON = 0x24;
    /** {@code CMD_IAQ_PAGE_MSG}: a status/message line on the current page. */
    protected static final int CMD_PAGE_MSG = 0x25;
    /** {@code CMD_IAQ_TABLE_MSG}: a table row on the current page. */
    protected static final int CMD_TABLE_MSG = 0x26;
    /** {@code CMD_IAQ_PAGE_END}: the current page is complete. */
    protected static final int CMD_PAGE_END = 0x28;
    /** {@code CMD_IAQ_MSG_LONG}: a popup ("long") message. */
    protected static final int CMD_IAQ_MSG_LONG = 0x2c;
    /** {@code CMD_IAQ_POLL}: poll / ready to receive the next key. */
    protected static final int CMD_POLL = 0x30;
    /** {@code CMD_IAQ_CTRL_READY}: the panel is ready to receive a full control command. */
    protected static final int CMD_CTRL_READY = 0x31;
    /**
     * {@code CMD_IAQ_STARTUP}: the panel's touchscreen startup/init message; iAqualink emission only begins after it.
     */
    protected static final int CMD_STARTUP = 0x29;
    /** {@code CMD_IAQ_MAIN_STATUS}: binary main status page. */
    protected static final int CMD_MAIN_STATUS = 0x70;
    /** {@code CMD_IAQ_1TOUCH_STATUS}: binary OneTouch status page. */
    protected static final int CMD_1TOUCH_STATUS = 0x71;
    /** {@code CMD_IAQ_AUX_STATUS}: binary aux status page. */
    protected static final int CMD_AUX_STATUS = 0x72;

    /** {@code ACK_ITOUCH}: the touchscreen base ack-type byte. */
    protected static final int ACK_ITOUCH = 0x00;

    /** {@code KEY_IAQTCH_HOME}: navigate to the Home page. */
    public static final int KEY_HOME = 0x01;
    /** {@code KEY_IAQTCH_MENU}: navigate from any page to the Menu page. */
    public static final int KEY_MENU = 0x02;
    /** {@code KEY_IAQTCH_ONETOUCH}: from the Home page, open the OneTouch (macros/scenes) page. */
    public static final int KEY_ONETOUCH = 0x03;
    /**
     * {@code KEY_IAQTCH_HOMEP_KEY08} (Other Devices): from the Home page, open the Devices page. Shares the
     * {@code 0x18}
     * keycode with column-2 row-3 of the grid.
     */
    public static final int KEY_DEVICES = 0x18;
    /**
     * {@code KEY_IAQTCH_NEXT_PAGE}: advance to the next page of a multi-page list (the Devices list spills onto a
     * second
     * and third page on larger panels). Pressed when the current page advertises a "next page" arrow (a button at
     * {@link #NEXT_PAGE_BUTTON_INDEX} of type {@link #NEXT_PAGE_BUTTON_TYPE}), per the blueprint's
     * {@code iaqtFindButtonByIndex(16)->type == 0x03} check before {@code iaqt_queue_cmd(KEY_IAQTCH_NEXT_PAGE)}.
     */
    public static final int KEY_NEXT_PAGE = 0x21;
    /** {@code KEY_IAQTCH_SET_TEMP} ({@code KEY_IAQTCH_KEY04}): from the Menu page, open the Set Temp page. */
    public static final int KEY_SET_TEMP = 0x14;
    /** {@code KEY_IAQTCH_SET_ACQUAPURE} ({@code KEY_IAQTCH_KEY09}): from the Menu page, open the Set Aquapure page. */
    public static final int KEY_SET_AQUAPURE = 0x19;
    /** {@code KEY_IAQTCH_SYSTEM_SETUP} ({@code KEY_IAQTCH_KEY05}): from the Menu page, open the System Setup page. */
    public static final int KEY_SYSTEM_SETUP = 0x15;
    /**
     * {@code KEY_IAQTCH_SET_DATETIME} ({@code KEY_IAQTCH_KEY07}): from the Menu page, open the Set Time / Date page.
     */
    public static final int KEY_SET_DATETIME = 0x17;

    /** {@code IAQ_PAGE_HOME}: the home page id. */
    public static final int PAGE_HOME = 0x01;
    /** {@code IAQ_PAGE_MENU}: the menu page id. */
    public static final int PAGE_MENU = 0x0f;
    /** {@code IAQ_PAGE_DEVICES}: the primary Devices page id (per-device on/off buttons). */
    public static final int PAGE_DEVICES = 0x36;
    /** {@code IAQ_PAGE_DEVICES_REV_Yg}: an alternate Devices page id used by some panel revisions. */
    public static final int PAGE_DEVICES_ALT = 0x0a;
    /**
     * {@code IAQ_PAGE_DEVICES2}: the second Devices page (continuation) on panels with more devices than fit one page.
     */
    public static final int PAGE_DEVICES2 = 0x35;
    /** {@code IAQ_PAGE_DEVICES3}: the third Devices page (continuation) on the largest panels. */
    public static final int PAGE_DEVICES3 = 0x51;
    /**
     * Sentinel page type for an implicit page assembled when buttons stream without a preceding {@link #CMD_PAGE_START}
     * (e.g. the status second screen); its buttons are still treated as equipment so their state is captured.
     */
    public static final int PAGE_IMPLICIT = 0x00;
    /** {@code IAQ_PAGE_SET_TEMP}: the Set Temp page id (carries the heater setpoint buttons). */
    public static final int PAGE_SET_TEMP = 0x39;
    /** {@code IAQ_PAGE_SET_SWG}: the Set Aquapure page id (carries the Pool / Spa SWG selection buttons). */
    public static final int PAGE_SET_SWG = 0x30;
    /** {@code IAQ_PAGE_SET_QBOOST}: the SWG Quick Boost page id (carries the Start / Stop buttons). */
    public static final int PAGE_SET_QBOOST = 0x3f;
    /**
     * {@code IAQ_PAGE_SET_VSP}: the variable-speed-pump speed-edit page id (target of a {@code "* Spd ADJ"} button).
     */
    public static final int PAGE_SET_VSP = 0x1e;
    /** {@code IAQ_PAGE_SET_TIME}: the Set Time / Date page id (carries the date and time buttons). */
    public static final int PAGE_SET_TIME = 0x4b;
    /**
     * {@code IAQ_PAGE_SYSTEM_SETUP}: the System Setup page id (lists the Freeze Protection, VSP Setup, ... buttons).
     */
    public static final int PAGE_SYSTEM_SETUP = 0x14;
    /** {@code IAQ_PAGE_FREEZE_PROTECT}: the Freeze Protection page id (message line 0 is the freeze setpoint). */
    public static final int PAGE_FREEZE_PROTECT = 0x11;
    /** {@code IAQ_PAGE_COLOR_LIGHT}: the colour-light mode page id (lists the selectable colour/show mode buttons). */
    public static final int PAGE_COLOR_LIGHT = 0x48;
    /** {@code IAQ_PAGE_ONETOUCH}: the OneTouch page id (lists the OneTouch macro/scene buttons). */
    public static final int PAGE_ONETOUCH = 0x4d;

    /**
     * {@code KEY_IAQTCH_OK} ({@code 0x01}): the OK / confirm key, used to dismiss the "change colour while on?" popup
     * before the colour page is served (mirrors the {@code send_aqt_cmd(KEY_IAQTCH_OK)} in
     * {@code set_aqualink_iaqtouch_light_colormode}). Shares the {@code 0x01} keycode with {@link #KEY_HOME}; context
     * (a pending popup vs. the home navigation) disambiguates which the panel applies.
     */
    public static final int KEY_OK = 0x01;
    /**
     * {@code IAQ_COLOR_LIGHT_OFFSET} ({@code 0x10}): the colour-page mode buttons are pressed with the button's grid
     * keycode plus this offset (the blueprint's {@code pButton->keycode + IAQ_COLOR_LIGHT_OFFSET}).
     */
    public static final int COLOR_LIGHT_KEY_OFFSET = 0x10;

    /**
     * The button slot index that carries the "next page" arrow on a multi-page list (the Devices list), per the
     * blueprint's {@code iaqtFindButtonByIndex(16)}.
     */
    public static final int NEXT_PAGE_BUTTON_INDEX = 16;
    /**
     * The {@code type} byte value identifying a button slot as the "next page" arrow (the blueprint's
     * {@code ->type == 0x03}).
     */
    public static final int NEXT_PAGE_BUTTON_TYPE = 0x03;
    /**
     * On the colour-light page the panel does <em>not</em> send a {@link #CMD_PAGE_END}; the page is finished when a
     * button arrives at this slot index with {@link #COLOR_PAGE_END_BUTTON_TYPE} (the blueprint's
     * {@code packet[4] == 0x0e && packet[7] == 0x00} "MANUAL PAGE END"). Until that synthetic end is honoured the
     * colour page never completes and a navigator waiting on it times out.
     */
    private static final int COLOR_PAGE_END_BUTTON_INDEX = 0x0e;
    /**
     * The {@code type} byte of the colour-light page's terminating button (see {@link #COLOR_PAGE_END_BUTTON_INDEX}).
     */
    private static final int COLOR_PAGE_END_BUTTON_TYPE = 0x00;

    /** Sentinel page id meaning "no page has loaded yet". */
    private static final int PAGE_NONE = -1;

    /**
     * Per-button-index keycodes the panel accepts to "press" a grid button, indexed by the button's position
     * ({@code _button_keys} = {@code KEY_IAQTCH_KEY01..KEY15}, the {@code 0x11-0x1f} grid keys). A page button at index
     * {@code i} is pressed by sending {@code GRID_KEYS[i]}, unless the button advertises its own keycode (state
     * {@code 0x0d}), per {@code processPageButton}.
     */
    private static final int[] GRID_KEYS = { 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x1b, 0x1c,
            0x1d, 0x1e, 0x1f };

    /**
     * {@code button->state == 0x0d}: the button carries its own keycode in its type byte rather than using the grid.
     */
    private static final int BUTTON_STATE_SELF_KEYCODE = 0x0d;

    /** Sentinel returned when a button lookup finds no matching label on the most recently loaded page. */
    public static final int NO_BUTTON = -1;

    /**
     * {@code ACK_CMD_READY_CTRL}: the key the panel must receive (on a {@link #CMD_POLL}) to be told we want to send a
     * big control command. Sending it prompts the panel to issue a {@link #CMD_CTRL_READY} ({@code 0x31}) poll, which
     * we
     * then answer with the full Jandy command. Note this is the <em>request</em> key ({@code 0x80}), distinct from the
     * {@code 0x31} poll command the panel sends back; the blueprint queues it via
     * {@code send_aqt_cmd(ACK_CMD_READY_CTRL)}
     * inside {@code queue_iaqt_control_command}.
     */
    private static final int KEY_CTRL_READY_REQUEST = 0x80;
    /** The control sub-command byte ({@code _iaqt_control_cmd[2]}) carried in the {@code 0x24} full command. */
    private static final int CTRL_SUBCOMMAND = 0x31;
    /** {@code DEV_MASTER}: destination of the full control command. */
    private static final int DEV_MASTER = 0x00;
    /** Padding byte the panel expects on the full control command ({@code 0xcd}). */
    private static final byte CTRL_PAD = (byte) 0xcd;
    /**
     * Total payload length of the full control command, after the {@code 0x24} command byte: the {@code 0x31}
     * sub-command plus 16 data/pad bytes, mirroring {@code _iaqt_control_cmd} filled to index 18 (a 19-byte frame).
     */
    private static final int CTRL_PAYLOAD_LENGTH = 17;
    /**
     * Width of the numeric field the panel expects in a {@code num2iaqtRSset}-encoded control command: the decimal
     * digits are left-aligned in a 6-byte field, with a {@code 0x30} placed in slot 4 when the value is under 1000.
     */
    private static final int NUMERIC_FIELD_WIDTH = 6;

    private final JandyFrameCodec codec = new JandyFrameCodec();

    // Labels learned to be OneTouch macros/scenes (from the OneTouch page, 0x4d). The bus offers no passive
    // macro-vs-aux
    // signal, so once a label is seen on the OneTouch page it is remembered here and classified as a VIRTUAL_BUTTON
    // everywhere it appears (it also shows up as a plain button on the Devices continuation page). Touched only by the
    // single panel reader thread (onInboundFrame / finishPage), so an unsynchronized set is safe.
    private final java.util.Set<String> macroLabels = new java.util.HashSet<>();

    // Cross-packet page state. A single panel reader thread streams the frames of one page in order, but onInboundFrame
    // and computeResponse may interleave, so the page accumulator is rebuilt under this instance's monitor.
    private @Nullable IaqTouchPage loadingPage;

    // The most recently completed (PAGE_END) page, retained so a control sequence can look up a button's keycode by
    // label after the page has loaded. The blueprint caches the whole button table per page (iaqtFindButtonByLabel);
    // this holds that table for the page identified by currentPageId.
    private final AtomicReference<@Nullable IaqTouchPage> completedPage = new AtomicReference<>();

    // The most recently completed OneTouch page (0x4d), cached separately from completedPage. Unlike the Devices page,
    // which the panel keeps showing, the OneTouch page flips back to Home within a frame or two, so completedPage has
    // usually moved on by the time a scene sequence looks up a button keycode; this dedicated cache keeps the scene
    // button table available for that lookup.
    private final AtomicReference<@Nullable IaqTouchPage> completedOneTouchPage = new AtomicReference<>();

    // The pending full control command payload (sub-command + data), or null when there is nothing to send on the next
    // CMD_CTRL_READY. Set via queueControlCommand; consumed once by computeResponse.
    private final AtomicReference<byte @Nullable []> pendingControlPayload = new AtomicReference<>();

    // The id of the most recently completed (PAGE_END) menu page; PAGE_NONE until the first page loads. Mirrors
    // _currentPage in the blueprint, which is set from _currentPageLoading only at PAGE_END.
    private final AtomicInteger currentPageId = new AtomicInteger(PAGE_NONE);

    // A single outstanding "wait for the next page to load" request used by the navigation routine, completed on the
    // next PAGE_END. The blueprint's waitfor_iaqt_nextPage parks the programming thread on a condition variable until
    // the next page is loaded and then returns its id; this future is the async analogue.
    private final AtomicReference<@Nullable CompletableFuture<Integer>> nextPageWaiter = new AtomicReference<>();

    // The scheduled timeout task for the current nextPageWaiter, kept so it can be cancelled when the page arrives
    // normally (otherwise the timer would linger until it fires). Mirrors DisplayWaiter keeping and cancelling its
    // timeout ScheduledFuture.
    private final AtomicReference<@Nullable ScheduledFuture<?>> nextPageTimeout = new AtomicReference<>();

    // A single outstanding "wait for the queued control command to actually be transmitted" request, completed the
    // moment computeResponse emits the full Jandy command on a CMD_CTRL_READY poll. This is the event-driven analogue
    // of
    // the blueprint's waitfor_iaqt_ctrl_queue2empty, which spins until _iaqt_control_cmd_len drops back to 0 after the
    // daemon answers CTRL_READY with the queued command. A control sequence arms this before it knows the panel will
    // poll, so the write step is driven by the real emission rather than a guessed page/delay.
    private final AtomicReference<@Nullable CompletableFuture<@Nullable Void>> controlSentWaiter = new AtomicReference<>();

    // A single outstanding "wait for the next inbound CMD_IAQ_PAGE_BUTTON" request, completed when the panel next
    // re-streams a page button (0x24 inbound). Mirrors waitfor_iaqt_nextMessage(CMD_IAQ_PAGE_BUTTON): after the control
    // command is sent the panel re-renders the edited button with its updated value, and the sequence re-reads it to
    // confirm. The panel does NOT serve a fresh delimited page after a value commit, so confirmation keys off this
    // button frame, not a PAGE_END.
    private final AtomicReference<@Nullable CompletableFuture<@Nullable Void>> nextButtonWaiter = new AtomicReference<>();

    // ---- Optional iAqualink request device (for panels with NO gateway) --------------------------------------------
    /** Offset from the AqualinkTouch receive address to its paired iAqualink request address (0x31 -> 0xa1). */
    private static final int IAQUALINK_REQUEST_OFFSET = 0x70;
    /** {@code CMD_PROBE}: the master's discovery probe; a claimed device acks it to join the poll rotation. */
    private static final int CMD_PROBE = 0x00;
    /** The small-poll command the master sends an iAqualink request device. */
    private static final int CMD_IAQ_REQUEST_POLL = 0x53;
    /** Ack type byte prefixing a get-status request to the master. */
    private static final int IAQ_GET_STATUS_ACK_TYPE = 0x3f;
    /** Get-status sub-commands: main (0x70), 1touch (0x71), aux (0x72); drained one per poll. */
    private static final int[] IAQ_GET_STATUS_REQUESTS = { 0x08, 0x10, 0x18 };
    /** Re-issue the status-request burst every this many request polls (AqualinkD's IAQALINK_STATUS_POLL_COUNT). */
    private static final int IAQ_STATUS_REQUEST_INTERVAL = 101;
    /** Sentinel: not acting as an iAqualink request device. */
    private static final int NO_REQUEST_ADDRESS = -1;

    /**
     * The iAqualink request address we claim ({@code boundAddress + 0x70}) when enabled, else
     * {@link #NO_REQUEST_ADDRESS}.
     */
    private final int requestAddress;

    /**
     * When {@code true} this interface {@linkplain #ownsAddress(int) owns no address} and never replies - it only
     * {@linkplain #eavesdrops(BusFrame) eavesdrops} the iAqualink binary status ({@code 0x70/71/72}) a real gateway
     * elicits, decoding it read-only. Used as a passive companion to a primary command interface (e.g. an AllButton
     * keypad) so the rich gateway status still flows without emulating a touchscreen device on the bus.
     */
    private final boolean eavesdropOnly;
    /** Whether to report the named circuits in the aux status. The keypad already reports them as Aux1-7. */
    private final boolean decodeAux;
    private final TemperatureUnit unit;
    /** Index into {@link #IAQ_GET_STATUS_REQUESTS} of the next request to send, or {@code -1} when idle. */
    private final AtomicInteger nextStatusRequest = new AtomicInteger(-1);
    /** Request polls seen while idle since the last burst; a burst re-arms at {@link #IAQ_STATUS_REQUEST_INTERVAL}. */
    private final AtomicInteger idleRequestPolls = new AtomicInteger();
    /**
     * Set once the panel has sent the touchscreen STARTUP message ({@link #CMD_STARTUP}) to our device. Mirrors
     * AqualinkD enabling its iAqualink emission only after {@code gotInit}: we register as an iAqualink device only
     * after
     * the panel has fully brought up our touch device, so we never appear as a half-initialised device on the bus.
     */
    private final java.util.concurrent.atomic.AtomicBoolean touchInitialized = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Creates a touchscreen bound to the AqualinkTouch address range {@code 0x30-0x33} (whole-range / promiscuous). No
     * iAqualink request device is registered in this mode.
     */
    public IaqTouchInterface() {
        this(TemperatureUnit.FAHRENHEIT);
    }

    /**
     * As {@link #IaqTouchInterface()}, for a panel that reports temperatures in {@code unit}.
     */
    public IaqTouchInterface(TemperatureUnit unit) {
        this(NO_BOUND_ADDRESS, NO_REQUEST_ADDRESS, false, true, unit);
    }

    private IaqTouchInterface(int boundAddress, int requestAddress, boolean eavesdropOnly, boolean decodeAux,
            TemperatureUnit unit) {
        super(InterfaceKind.TOUCHSCREEN, AddressRange.AQUALINK_TOUCH, boundAddress);
        this.requestAddress = requestAddress;
        this.eavesdropOnly = eavesdropOnly;
        this.decodeAux = decodeAux;
        this.unit = unit;
    }

    /**
     * @param decodeAux whether to report the named circuits in the aux status
     * @param unit the unit the panel reports temperatures in
     * @return an eavesdrop-only touchscreen that owns no address and never replies, decoding only the iAqualink binary
     *         status ({@code 0x70/71/72}) a gateway elicits. Pair it with a primary command interface (an AllButton
     *         keypad) so the gateway's rich status still flows while the keypad owns the bus dialogue.
     */
    public static IaqTouchInterface eavesdropOnly(boolean decodeAux, TemperatureUnit unit) {
        return new IaqTouchInterface(NO_BOUND_ADDRESS, NO_REQUEST_ADDRESS, true, decodeAux, unit);
    }

    /**
     * Creates a touchscreen bound to {@code boundAddress} with no iAqualink request device (passive eavesdrop only).
     *
     * @param boundAddress the single AqualinkTouch address to emulate (within 0x30-0x33)
     */
    public IaqTouchInterface(int boundAddress) {
        this(boundAddress, false, TemperatureUnit.FAHRENHEIT);
    }

    /**
     * @param boundAddress the single AqualinkTouch address to emulate (within 0x30-0x33)
     * @param enableIaqualink when {@code true}, also register an iAqualink request device on the paired address
     *            ({@code boundAddress + 0x70}) and actively request the binary status - for panels with NO
     *            iAqualink/web-connect gateway. Leave {@code false} when a gateway is present: the iAqualink protocol
     *            owns the 0xa0-0xa3 range and registering collides with the gateway. Passive eavesdrop works either
     *            way.
     * @param unit the unit the panel reports temperatures in
     */
    public IaqTouchInterface(int boundAddress, boolean enableIaqualink, TemperatureUnit unit) {
        this(boundAddress, enableIaqualink ? boundAddress + IAQUALINK_REQUEST_OFFSET : NO_REQUEST_ADDRESS, false, true,
                unit);
    }

    private Temperature degrees(int value) {
        return new Temperature(value, unit);
    }

    /**
     * Queues an ASCII control command (e.g. a setpoint, time or date string) to be sent as a full Jandy command on the
     * next {@link #CMD_CTRL_READY} poll, mirroring {@code queue_iaqt_control_command_str}. The bytes are wrapped with
     * the {@code 0x31} sub-command and {@code 0xcd} padding the panel expects.
     *
     * @param ascii the ASCII payload (e.g. {@code "150"} for 150%, {@code "01:01"} for a time)
     */
    public void queueControlCommand(String ascii) {
        byte[] data = ascii.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = newControlPayload();
        int copy = Math.min(data.length, CTRL_PAYLOAD_LENGTH - 2);
        System.arraycopy(data, 0, payload, 1, copy);
        payload[1 + copy] = 0x00; // NUL terminator after the data, per char2iaqtRSset.
        armControlPayload(payload);
    }

    /**
     * Queues the panel-clock <em>time</em> control command for {@code "HH:MM"}, to be sent as a full Jandy command on
     * the next {@link #CMD_CTRL_READY} poll, mirroring the {@code icct_settime} branch of
     * {@code queue_iaqt_control_command_str}. The time string is encoded like {@link #queueControlCommand(String)}
     * (NUL-terminated ASCII after the {@code 0x31} sub-command), but the panel additionally requires the fixed three
     * bytes {@code 0x30 0x32 0x00} immediately after the terminator (the blueprint's "Need to bad time for some reason
     * not yet known" insertion at command positions 9-11); without them the panel rejects the time. Date is set with
     * the plain {@link #queueControlCommand(String)} ({@code icct_setdate}), which needs no such insertion.
     *
     * @param hhMm the 12-hour time string {@code "HH:MM"} (zero-padded), the AM/PM half being selected separately by a
     *            toggle key on the Set Time page
     */
    public void queueTimeControlCommand(String hhMm) {
        byte[] data = hhMm.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = newControlPayload();
        int copy = Math.min(data.length, CTRL_PAYLOAD_LENGTH - 2);
        System.arraycopy(data, 0, payload, 1, copy);
        int after = 1 + copy;
        payload[after] = 0x00; // NUL terminator after the data, per char2iaqtRSset.
        // The icct_settime insertion: the panel expects 0x30 0x32 0x00 right after the terminator (command positions
        // 9-11 == payload positions 7-9 for a 5-char "HH:MM"). Write them when they fit inside the payload field.
        int insert = after + 1;
        if (insert + 2 < CTRL_PAYLOAD_LENGTH) {
            payload[insert] = 0x30;
            payload[insert + 1] = 0x32;
            payload[insert + 2] = 0x00;
        }
        armControlPayload(payload);
    }

    /**
     * Queues a numeric control command (a heater setpoint, SWG percent, pump RPM, ...) to be sent as a full Jandy
     * command on the next {@link #CMD_CTRL_READY} poll, mirroring {@code queue_iaqt_control_command} /
     * {@code num2iaqtRSset}. Unlike {@link #queueControlCommand(String)} the digits are not NUL-terminated but
     * left-aligned in a fixed 6-byte field with a {@code 0x30} byte inserted in the fourth slot for values under 1000,
     * which is the exact encoding the panel expects for numeric fields.
     *
     * @param value the numeric value (e.g. {@code 80} for an 80&deg;F setpoint, {@code 50} for 50% SWG)
     */
    public void queueControlNumber(int value) {
        byte[] payload = newControlPayload();
        encodeNumericField(value, payload, 1);
        armControlPayload(payload);
    }

    /**
     * Arms {@code payload} as the pending full control command and queues the {@link #KEY_CTRL_READY_REQUEST} key so
     * the
     * panel is prompted to issue a {@link #CMD_CTRL_READY} poll, mirroring {@code queue_iaqt_control_command} setting
     * {@code _iaqt_control_cmd} and then {@code send_aqt_cmd(ACK_CMD_READY_CTRL)}. Without this key the panel never
     * asks
     * for the command and the write stalls.
     */
    private void armControlPayload(byte[] payload) {
        pendingControlPayload.set(payload);
        press(KEY_CTRL_READY_REQUEST);
    }

    private static byte[] newControlPayload() {
        byte[] payload = new byte[CTRL_PAYLOAD_LENGTH];
        Arrays.fill(payload, CTRL_PAD);
        payload[0] = (byte) CTRL_SUBCOMMAND;
        return payload;
    }

    /**
     * Writes {@code value} into {@code payload} starting at {@code offset} as the panel's numeric field: ASCII digits
     * left-aligned, the remainder of the 6-byte field zero-filled with a {@code 0x30} ('0') placed in the fourth slot
     * for values below 1000 (mirrors {@code num2iaqtRSset}).
     */
    private static void encodeNumericField(int value, byte[] payload, int offset) {
        String digits = Integer.toString(Math.max(0, value));
        for (int i = 0; i < NUMERIC_FIELD_WIDTH; i++) {
            byte fieldByte;
            if (i < digits.length()) {
                fieldByte = (byte) digits.charAt(i);
            } else if (i == 4 && digits.length() <= 3) {
                fieldByte = 0x30; // the panel expects a '0' in slot 4 for sub-1000 values, per num2iaqtRSset.
            } else {
                fieldByte = 0x00;
            }
            payload[offset + i] = fieldByte;
        }
    }

    @Override
    protected AckMode ackModeFor(BusFrame frame) {
        // The touchscreen does not use the screen-busy scroll/block flow control of the keypad; replies are always
        // NORMAL-disposition. The base ack byte is ACK_ITOUCH (0x00), returned by ackTypeByte below.
        return AckMode.NORMAL;
    }

    @Override
    protected int ackTypeByte(BusFrame frame) {
        // caculate_ack_packet: IAQTOUCH replies with ACK_ITOUCH (0x00) as the ack type.
        return ACK_ITOUCH;
    }

    @Override
    protected boolean isStatusFrame(BusFrame frame) {
        // Unlike the AllButton path (CMD_STATUS), the touchscreen pops/sends the next queued key on CMD_IAQ_POLL.
        return frame.command() == CMD_POLL;
    }

    @Override
    public boolean eavesdrops(BusFrame frame) {
        // Coexistence mechanism (mirrors AqualinkD, which passively decodes the iAqualink binary status a real gateway
        // elicits and never impersonates an iAqualink device): the status is streamed to whichever AqualinkTouch device
        // requested it (often a physical panel/gateway at 0x33, not our bound address), so we decode it wherever it is
        // addressed. Read-only, no reply, no address claimed - so it never collides with the real iAqualink gateway.
        int command = frame.command();
        return command == CMD_MAIN_STATUS || command == CMD_1TOUCH_STATUS || command == CMD_AUX_STATUS;
    }

    @Override
    public boolean ownsAddress(int destination) {
        if (eavesdropOnly) {
            return false; // pure passive companion: claim nothing, only eavesdrop 0x70/71/72
        }
        return super.ownsAddress(destination)
                || (requestAddress != NO_REQUEST_ADDRESS && destination == requestAddress);
    }

    /**
     * Drives the optional iAqualink request device (only when {@code enableIaqualink}). Acks the discovery probe to
     * join
     * the poll rotation, then on each {@link #CMD_IAQ_REQUEST_POLL} - but only once the touch device has been started
     * up
     * ({@link #touchInitialized}) and no control/menu sequence is in flight - drains one queued get-status request (a
     * {@code 0x3f}-typed ack), re-arming a full main/1touch/aux burst every {@link #IAQ_STATUS_REQUEST_INTERVAL} polls.
     * Mirrors AqualinkD's compiled iAqualink emission (poll-count 101, gated on get_iaqTouchPollCounter() &gt; 0).
     */
    private OutboundResponse computeRequestDeviceResponse(BusFrame frame) {
        int command = frame.command();
        // A status frame addressed to our request slot is decoded by onInboundFrame; never ack a status packet.
        if (command == CMD_MAIN_STATUS || command == CMD_1TOUCH_STATUS || command == CMD_AUX_STATUS) {
            return new OutboundResponse.Silent();
        }
        if (command == CMD_IAQ_REQUEST_POLL) {
            int index = nextStatusRequest.get();
            if (index >= 0) {
                nextStatusRequest.set(index + 1 < IAQ_GET_STATUS_REQUESTS.length ? index + 1 : -1);
                return new OutboundResponse.Ack(IAQ_GET_STATUS_ACK_TYPE, IAQ_GET_STATUS_REQUESTS[index]);
            }
            // Only start a burst once our touch device is up and nothing else is mid-flight, so we never inject status
            // requests prematurely or during a control/menu sequence (AqualinkD's gotInit + poll-counter gates).
            if (touchInitialized.get() && !isSequenceInFlight()
                    && idleRequestPolls.incrementAndGet() >= IAQ_STATUS_REQUEST_INTERVAL) {
                idleRequestPolls.set(0);
                nextStatusRequest.set(1);
                return new OutboundResponse.Ack(IAQ_GET_STATUS_ACK_TYPE, IAQ_GET_STATUS_REQUESTS[0]);
            }
            return new OutboundResponse.Ack(CMD_IAQ_REQUEST_POLL, 0x00);
        }
        // Probe (register) and anything else: a plain ack keeps us in the master's poll rotation.
        return new OutboundResponse.Ack(0x00, 0x00);
    }

    /**
     * @return {@code true} if a control command or menu-navigation sequence is currently in flight (a queued control
     *         payload, or a parked page/button/control-sent waiter), during which we must not inject status requests.
     */
    private boolean isSequenceInFlight() {
        return pendingControlPayload.get() != null || nextPageWaiter.get() != null || nextButtonWaiter.get() != null
                || controlSentWaiter.get() != null;
    }

    @Override
    public OutboundResponse computeResponse(BusFrame frame) {
        // Optional iAqualink request device: drive the get-status handshake instead of the page-protocol ack.
        if (requestAddress != NO_REQUEST_ADDRESS && frame.destination() == requestAddress) {
            return computeRequestDeviceResponse(frame);
        }
        // CTRL_READY full-command path: when a control command is queued and the panel signals it is ready, answer with
        // the full Jandy command frame rather than an ack (mirrors the daemon sending _iaqt_control_cmd).
        if (frame.command() == CMD_CTRL_READY) {
            byte[] payload = pendingControlPayload.getAndSet(null);
            if (payload != null) {
                BusFrame command = BusFrame.jandy(DEV_MASTER, CMD_PAGE_BUTTON, payload);
                OutboundResponse.FullCommand full = new OutboundResponse.FullCommand(codec.encode(command));
                // The queued control command is now on the wire; release any waiter parked in awaitControlSent (the
                // analogue of waitfor_iaqt_ctrl_queue2empty seeing _iaqt_control_cmd_len return to 0).
                CompletableFuture<@Nullable Void> waiter = controlSentWaiter.getAndSet(null);
                if (waiter != null) {
                    waiter.complete(null);
                }
                return full;
            }
        }
        return super.computeResponse(frame);
    }

    @Override
    public void onInboundFrame(BusFrame frame, PanelUpdateSink sink) {
        switch (frame.command()) {
            case CMD_PAGE_START -> startPage(frame);
            case CMD_PAGE_BUTTON -> {
                addButton(frame);
                // The colour-light page has no PAGE_END; its terminating button doubles as a "manual page end".
                if (isColorPageEndButton(frame)) {
                    finishPage(sink);
                }
            }
            case CMD_PAGE_MSG -> addMessageLine(frame);
            case CMD_TABLE_MSG -> addTableRow(frame);
            case CMD_PAGE_END -> finishPage(sink);
            case CMD_IAQ_MSG_LONG -> decodePopup(frame, sink);
            case CMD_MAIN_STATUS -> decodeMainStatus(frame, sink);
            case CMD_1TOUCH_STATUS, CMD_AUX_STATUS -> decodeDeviceStatusPage(frame, sink);
            case CMD_STARTUP -> touchInitialized.set(true); // panel has brought up our touch device (gotInit gate)
            default -> {
                // POLL, CTRL_READY, ACK, PROBE: no display/text content to decode here.
            }
        }
    }

    // ---- Paged menu protocol ------------------------------------------------------------------------------------

    private synchronized void startPage(BusFrame frame) {
        int pageType = frame.payloadLength() > 0 ? frame.byteAt(0) : 0;
        loadingPage = new IaqTouchPage(pageType);
        // The page is mid-load: clear the completed-page id (set again at PAGE_END), mirroring _currentPage = NUL.
        currentPageId.set(PAGE_NONE);
    }

    private synchronized void addButton(BusFrame frame) {
        IaqTouchPage page = ensurePage();
        if (frame.payloadLength() < 4) {
            return;
        }
        int index = frame.byteAt(0);
        int state = frame.byteAt(1);
        int type = frame.byteAt(3);
        String name = decodeNulSeparatedText(frame, 4);
        // processPageButton: a button is normally pressed via the grid keycode for its index; a button advertising
        // state 0x0d instead carries its own keycode in the type byte.
        int keycode = state == BUTTON_STATE_SELF_KEYCODE ? type
                : (index >= 0 && index < GRID_KEYS.length ? GRID_KEYS[index] : NO_BUTTON);
        page.putButton(index, new IaqTouchButton(name, type, state, keycode));
        // The button has been stored on the loading page (so a confirmation read on the completed page will see it).
        // Release any waiter parked in awaitNextButton: after a value commit the panel re-streams the edited button
        // with
        // its new value rather than serving a fresh delimited page, so confirmation keys off this frame.
        CompletableFuture<@Nullable Void> waiter = nextButtonWaiter.getAndSet(null);
        if (waiter != null) {
            waiter.complete(null);
        }
    }

    /**
     * @return {@code true} if {@code frame} is the colour-light page's terminating button (slot
     *         {@link #COLOR_PAGE_END_BUTTON_INDEX}, type {@link #COLOR_PAGE_END_BUTTON_TYPE}) while a colour-light page
     *         is loading, signalling the "manual page end" the panel uses instead of a {@link #CMD_PAGE_END} there.
     */
    private synchronized boolean isColorPageEndButton(BusFrame frame) {
        IaqTouchPage page = loadingPage;
        return page != null && page.pageType() == PAGE_COLOR_LIGHT && frame.payloadLength() >= 4
                && frame.byteAt(0) == COLOR_PAGE_END_BUTTON_INDEX && frame.byteAt(3) == COLOR_PAGE_END_BUTTON_TYPE;
    }

    private synchronized void addMessageLine(BusFrame frame) {
        IaqTouchPage page = ensurePage();
        if (frame.payloadLength() < 1) {
            return;
        }
        int index = frame.byteAt(0);
        String text = decodeText(frame, 1);
        page.putMessageLine(index, text);
    }

    private synchronized void addTableRow(BusFrame frame) {
        IaqTouchPage page = ensurePage();
        // processTableMessage: index at message[5] == payload[1]; data at message[6] == payload[2].
        if (frame.payloadLength() < 2) {
            return;
        }
        int index = frame.byteAt(1);
        String text = decodeText(frame, 2);
        page.putTableRow(index, text);
    }

    private void finishPage(PanelUpdateSink sink) {
        IaqTouchPage page;
        synchronized (this) {
            page = loadingPage;
        }
        if (page == null) {
            return;
        }
        List<String> lines = page.displayLines();
        publishDisplay(new DisplaySnapshot(lines, Instant.now()));

        // Surface the assembled page as the system "last message" so the menu-sequence runner can match on it.
        if (!lines.isEmpty()) {
            sink.onSystemUpdate(DecodedSystemUpdate.builder().lastMessage(String.join(" | ", lines)).build());
        }

        // Only the Home and Devices pages carry equipment on/off buttons; the Set Temp page carries heater setpoints
        // and
        // the Freeze Protection page the freeze setpoint. Every OTHER page (Menu, System Setup, VSP Setup, the colour
        // picker, ...) is a navigation/configuration menu whose buttons name menu items, not equipment - decoding those
        // as devices was the source of phantom "Freeze Protection" / "VSP Setup" / ... devices, so they are ignored
        // here. This mirrors the blueprint routing only HOME/DEVICES page buttons through updateAQButtonFromPageButton.
        if (page.pageType() == PAGE_SET_TEMP) {
            emitSetpoints(page, sink);
        } else if (page.pageType() == PAGE_FREEZE_PROTECT) {
            emitFreezeSetpoint(page, sink);
        } else if (page.pageType() == PAGE_ONETOUCH) {
            // The OneTouch page lists the macro/scene buttons (e.g. "Clean Mode ON"). It is the authoritative source of
            // which labels are scenes, so learn them here and publish each as a virtual button with its on/off state.
            // Cache the page so a scene sequence can still look up a button keycode after the panel flips back to Home.
            completedOneTouchPage.set(page);
            for (IaqTouchButton button : page.buttons()) {
                emitSceneButton(button, sink);
            }
        } else if (isEquipmentButtonPage(page.pageType())) {
            // Equipment on/off comes from the page buttons (device pages have labels like "Aux1 ON ").
            for (IaqTouchButton button : page.buttons()) {
                emitButtonState(button, sink);
            }
            // The Home page also carries the pool/spa/air temperatures as status message lines.
            if (page.pageType() == PAGE_HOME) {
                emitHomeTemperatures(page, sink);
            }
        }

        // Publish the now-loaded page id and release any navigation routine waiting for the next page. This must run
        // after the decode above so a caller that wakes on the Set Temp page sees the setpoints already in the sink.
        int pageId = page.pageType();
        completedPage.set(page);
        currentPageId.set(pageId);
        CompletableFuture<Integer> waiter = nextPageWaiter.getAndSet(null);
        if (waiter != null) {
            waiter.complete(pageId);
            // The page arrived normally; cancel the pending timeout so the scheduled task does not linger.
            cancelNextPageTimeout();
        }
    }

    /**
     * @return {@code true} if {@code pageType} is a page whose buttons represent equipment on/off state: the Home page
     *         (streamed continuously in the idle loop) and the Devices page(s) (visited during an on/off command). All
     *         other pages are menus / configuration screens whose buttons name menu items, not equipment, and must not
     *         be decoded as devices. The implicit page (type 0, used when buttons arrive without a PAGE_START) is
     *         treated
     *         as a device page so the status second-screen buttons are still captured.
     */
    private static boolean isEquipmentButtonPage(int pageType) {
        return pageType == PAGE_HOME || pageType == PAGE_DEVICES || pageType == PAGE_DEVICES_ALT
                || pageType == PAGE_DEVICES2 || pageType == PAGE_DEVICES3 || pageType == PAGE_IMPLICIT;
    }

    private void cancelNextPageTimeout() {
        ScheduledFuture<?> timeout = nextPageTimeout.getAndSet(null);
        if (timeout != null) {
            timeout.cancel(false);
        }
    }

    /**
     * Decodes the pool/spa/air temperatures from the Home page status message lines, mirroring the home-status decode
     * in
     * {@code process_iaqtouch}: line 5 is the {@code "Air Temp"} label with its value on line 1, and line 4 is the
     * {@code "Pool Temp"} or {@code "Spa Temp"} label with its value on line 0. A {@code "--"} (or otherwise
     * non-numeric)
     * cell means the reading is unavailable (e.g. the body is off) and is left unknown rather than reported as 0.
     */
    private void emitHomeTemperatures(IaqTouchPage page, PanelUpdateSink sink) {
        DecodedSystemUpdate.Builder builder = DecodedSystemUpdate.builder();
        boolean any = false;
        if ("Air Temp".equalsIgnoreCase(trimToEmpty(page.messageLine(5)))) {
            OptionalInt air = parseTemperatureCell(page.messageLine(1));
            if (air.isPresent()) {
                builder.airTemp(degrees(air.getAsInt()));
                any = true;
            }
        }
        String bodyLabel = trimToEmpty(page.messageLine(4));
        OptionalInt body = parseTemperatureCell(page.messageLine(0));
        if (body.isPresent() && "Pool Temp".equalsIgnoreCase(bodyLabel)) {
            builder.poolTemp(degrees(body.getAsInt()));
            any = true;
        } else if (body.isPresent() && "Spa Temp".equalsIgnoreCase(bodyLabel)) {
            builder.spaTemp(degrees(body.getAsInt()));
            any = true;
        }
        if (any) {
            sink.onSystemUpdate(builder.build());
        }
    }

    private static String trimToEmpty(@Nullable String value) {
        return value == null ? "" : value.trim();
    }

    /** Parses a temperature cell, returning empty for a blank / {@code "--"} / non-numeric "unavailable" reading. */
    private static OptionalInt parseTemperatureCell(@Nullable String cell) {
        if (cell == null) {
            return OptionalInt.empty();
        }
        String text = cell.trim();
        if (text.isEmpty() || text.startsWith("-")) {
            return OptionalInt.empty();
        }
        int i = 0;
        while (i < text.length() && Character.isDigit(text.charAt(i))) {
            i++;
        }
        if (i == 0) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(text.substring(0, i)));
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    private void emitButtonState(IaqTouchButton button, PanelUpdateSink sink) {
        String raw = button.name().trim();
        if (raw.isEmpty()) {
            return;
        }
        // The Devices page (navigated only during an on/off command) is purely a navigation surface for some buttons:
        // the variable-speed-pump "VSPn Spd ADJ" / "<pump> ADJ" buttons open the speed-edit page rather than naming an
        // on/off device. They have no equipment power, so skip them (the pump's power/speed comes from the JandyPump
        // decoder and the Devices page's pump status button, not from this navigation button).
        if (isSpeedAdjustButton(raw)) {
            return;
        }
        String label = normalizeDeviceLabel(raw);
        if (label.isEmpty()) {
            return;
        }
        IndicatorState indicator = indicatorFor(button.state());
        emitDeviceState(label, indicator, sink);
    }

    /**
     * Emits a OneTouch-page button as a macro/scene: records its label as a known macro (so it is classified as a
     * {@link DeviceKind#VIRTUAL_BUTTON} wherever else it appears) and publishes its current on/off state.
     */
    private void emitSceneButton(IaqTouchButton button, PanelUpdateSink sink) {
        String label = normalizeDeviceLabel(button.name().trim());
        if (label.isEmpty()) {
            return;
        }
        macroLabels.add(label);
        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(new DeviceId(label), DeviceKind.VIRTUAL_BUTTON).label(label)
                .indicator(indicatorFor(button.state())).build());
    }

    /**
     * Emits a scene from the 1touch status packet ({@code 0x71}), the authoritative list of OneTouch macros. The label
     * (e.g. "Clean Mode", "All OFF") is the scene name as-is - unlike device buttons it has no on/off state suffix to
     * strip - and is recorded as a known macro so it is classified as a {@link DeviceKind#VIRTUAL_BUTTON} everywhere.
     */
    private void emitScene(String rawLabel, int status, PanelUpdateSink sink) {
        String label = rawLabel.trim();
        if (label.isEmpty()) {
            return;
        }
        macroLabels.add(label);
        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(new DeviceId(label), DeviceKind.VIRTUAL_BUTTON).label(label)
                .indicator(indicatorFor(status)).build());
    }

    /**
     * Emits an on/off update for a normalized device {@code label}, routing the pool/spa heater labels to the stable
     * heater ids ({@code pool-heater} / {@code spa-heater}) shared with the Set Temp page decode and the keypad path,
     * so
     * the heater's power (from this button) and setpoint (from the Set Temp page) merge onto a single device rather
     * than
     * a "Pool Heat" power-only device sitting beside a "pool-heater" setpoint-only one.
     */
    private void emitDeviceState(String label, IndicatorState indicator, PanelUpdateSink sink) {
        DeviceKind kind = kindFor(label);
        DeviceId id = switch (kind) {
            case POOL_HEATER -> POOL_HEATER_ID;
            case SPA_HEATER -> SPA_HEATER_ID;
            default -> new DeviceId(label);
        };
        sink.onDeviceUpdate(DecodedDeviceUpdate.builder(id, kind).label(label).indicator(indicator).build());
    }

    /**
     * Classifies a device label, preferring a learned OneTouch-macro identity over the label heuristic. A label seen on
     * the OneTouch page (0x4d) is a macro/scene ({@link DeviceKind#VIRTUAL_BUTTON}) wherever it later appears (e.g. as
     * a
     * button on the Devices continuation page); otherwise the {@link #kindForLabel(String)} heuristic applies.
     */
    private DeviceKind kindFor(String label) {
        return macroLabels.contains(label) ? DeviceKind.VIRTUAL_BUTTON : kindForLabel(label);
    }

    private static IndicatorState indicatorFor(int state) {
        return switch (state) {
            case 0x00 -> IndicatorState.OFF;
            case 0x01 -> IndicatorState.ON;
            case 0x02 -> IndicatorState.FLASHING;
            case 0x03 -> IndicatorState.ENABLED;
            // Dimmer lights carry the % as the state; treat any non-zero value as ON (updateAQButtonFromPageButton).
            default -> state > 0x00 ? IndicatorState.ON : IndicatorState.OFF;
        };
    }

    /**
     * @return {@code true} if {@code label} is a Devices-page variable-speed-pump speed-adjust navigation button (e.g.
     *         {@code "VSP1 Spd ADJ"} or {@code "Pool Pump ADJ"}), which opens the speed-edit page and is not an on/off
     *         device. Mirrors the {@code "VSP%1d Spd ADJ"} / {@code "%s ADJ"} button the blueprint looks up to drive
     *         {@code set_aqualink_iaqtouch_pump_rpm}.
     */
    private static boolean isSpeedAdjustButton(String label) {
        String upper = label.toUpperCase(Locale.ROOT);
        return upper.endsWith(" SPD ADJ") || upper.endsWith(" ADJ");
    }

    /**
     * Normalizes a page-button label to the stable device id shared across pages, so the Devices-page
     * {@code "Pool Light OFF"} and the Home-page {@code "Pool Light"} map to the same device. The Devices page renders
     * each button as {@code "<name> <STATE>"} (the trailing word being the on/off indicator, e.g. {@code "OFF"},
     * {@code "ON"}, {@code "ENA"}); the Home page renders the bare {@code "<name>"}. This strips a trailing all-caps
     * state token (the clean equivalent of the blueprint's {@code rsm_strmatch_ignore(..., 5)} "ignore the trailing
     * state" match in {@code updateAQButtonFromPageButton}), leaving the bare name. Power comes from the state byte,
     * not
     * this label, so removing the word does not lose information.
     */
    static String normalizeDeviceLabel(String label) {
        String trimmed = label.trim();
        int lastSpace = trimmed.lastIndexOf(' ');
        if (lastSpace < 0) {
            return trimmed;
        }
        String tail = trimmed.substring(lastSpace + 1);
        if (isStateToken(tail)) {
            return trimmed.substring(0, lastSpace).trim();
        }
        return trimmed;
    }

    /**
     * @return {@code true} if {@code word} is a trailing on/off state token the Devices page appends to a device label
     *         ({@code ON}, {@code OFF}, {@code ENA}, {@code ENABLED}). The match is exact (and case-sensitive on the
     *         all-caps forms) so it never strips a genuine name word such as the {@code "Edge"} of
     *         {@code "Vanshng Edge"}
     *         or the {@code "Pump"} of {@code "Booster Pump"}.
     */
    private static boolean isStateToken(String word) {
        return switch (word) {
            case "ON", "OFF", "ENA", "ENABLED" -> true;
            default -> false;
        };
    }

    /**
     * Maps a normalized device label to its {@link DeviceKind} so the device lands in the correct channel group (see
     * {@code AqualinkRSPanelHandler.groupForDevice}). The heuristic is intentionally simple and label-driven, since the
     * touchscreen page buttons carry only a label and a state byte (no equipment-type field we can rely on):
     * <ul>
     * <li>contains "Filter" or equals "Pool Pump" -&gt; {@link DeviceKind#FILTER_PUMP} (the primary circulation pump,
     * group {@code pool});</li>
     * <li>equals "Spa" -&gt; {@link DeviceKind#SPA} (the spa circuit, group {@code spa});</li>
     * <li>equals "Pool Heat" -&gt; {@link DeviceKind#POOL_HEATER}; equals "Spa Heat" -&gt;
     * {@link DeviceKind#SPA_HEATER} (group {@code heaters});</li>
     * <li>contains "Light" -&gt; {@link DeviceKind#COLOR_LIGHT} (group {@code lightN});</li>
     * <li>contains "Pump" (any other pump) -&gt; {@link DeviceKind#VARIABLE_SPEED_PUMP} (group {@code pumpN});</li>
     * <li>otherwise {@link DeviceKind#AUXILIARY} (group {@code auxN} / {@code auxbN}).</li>
     * </ul>
     */
    static DeviceKind kindForLabel(String label) {
        String trimmed = label.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("filter") || "pool pump".equals(lower)) {
            return DeviceKind.FILTER_PUMP;
        }
        if ("spa".equals(lower)) {
            return DeviceKind.SPA;
        }
        if ("pool heat".equals(lower)) {
            return DeviceKind.POOL_HEATER;
        }
        if ("spa heat".equals(lower)) {
            return DeviceKind.SPA_HEATER;
        }
        if (lower.contains("light")) {
            return DeviceKind.COLOR_LIGHT;
        }
        if (lower.contains("pump")) {
            return DeviceKind.VARIABLE_SPEED_PUMP;
        }
        return DeviceKind.AUXILIARY;
    }

    // ---- Set Temp page setpoints --------------------------------------------------------------------------------

    // Stable device ids shared with the keypad path (see KeypadInterface) so the controller maps both interfaces' pool
    // and spa heater setpoints onto a single device.
    private static final DeviceId POOL_HEATER_ID = new DeviceId("pool-heater");
    private static final DeviceId SPA_HEATER_ID = new DeviceId("spa-heater");

    /**
     * Decodes the heater setpoints from the Set Temp page's labelled buttons, mirroring
     * {@code get_aqualink_iaqtouch_setpoints}: a {@code "Pool Heat 50"} / {@code "Temp1 50"} button is the pool heater
     * setpoint and {@code "Spa Heat 100"} / {@code "Temp2 100"} the spa heater setpoint (single-body panels label them
     * Temp1/Temp2). The numeric suffix after the label is the setpoint in the panel's display unit.
     */
    private void emitSetpoints(IaqTouchPage page, PanelUpdateSink sink) {
        for (IaqTouchButton button : page.buttons()) {
            String label = button.name().trim();
            OptionalInt pool = firstPresent(parseSetpointValue(label, "Pool Heat"), parseSetpointValue(label, "Temp1"));
            if (pool.isPresent()) {
                sink.onDeviceUpdate(DecodedDeviceUpdate.builder(POOL_HEATER_ID, DeviceKind.POOL_HEATER)
                        .setpoint(degrees(pool.getAsInt())).build());
            }
            OptionalInt spa = firstPresent(parseSetpointValue(label, "Spa Heat"), parseSetpointValue(label, "Temp2"));
            if (spa.isPresent()) {
                sink.onDeviceUpdate(DecodedDeviceUpdate.builder(SPA_HEATER_ID, DeviceKind.SPA_HEATER)
                        .setpoint(degrees(spa.getAsInt())).build());
            }
        }
    }

    private static OptionalInt firstPresent(OptionalInt primary, OptionalInt fallback) {
        return primary.isPresent() ? primary : fallback;
    }

    /**
     * Decodes the freeze-protection setpoint from the Freeze Protection page, mirroring the freeze part of
     * {@code get_aqualink_iaqtouch_setpoints} / {@code get_aqualink_iaqtouch_freezeprotect}: message line 0 carries the
     * degrees freeze protection is set to (e.g. {@code "38"}), parsed with the C's leading-integer {@code rsm_atoi}
     * semantics. The value is emitted onto the system update's {@code freezeSetpoint}, which the controller maps to
     * {@code temps#freezeSetpoint}.
     */
    private void emitFreezeSetpoint(IaqTouchPage page, PanelUpdateSink sink) {
        String line = page.messageLine(0);
        if (line == null) {
            return;
        }
        OptionalInt frz = leadingInt(line.trim());
        if (frz.isPresent()) {
            sink.onSystemUpdate(DecodedSystemUpdate.builder().freezeSetpoint(degrees(frz.getAsInt())).build());
        }
    }

    /**
     * Parses the leading integer of {@code text} (e.g. {@code 38} from {@code "38 °F"}), the clean equivalent of
     * the blueprint's {@code rsm_atoi}, which reads digits from the start of the string and stops at the first
     * non-digit. Returns empty if the text does not start with a digit (optionally signed).
     */
    private static OptionalInt leadingInt(String text) {
        int i = 0;
        if (i < text.length() && (text.charAt(i) == '+' || text.charAt(i) == '-')) {
            i++;
        }
        int digitsStart = i;
        while (i < text.length() && Character.isDigit(text.charAt(i))) {
            i++;
        }
        if (i == digitsStart) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(text.substring(0, i)));
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    /**
     * Parses the integer setpoint that follows a button label (case-insensitive), e.g. {@code "Pool Heat 50"} with
     * prefix {@code "Pool Heat"} yields {@code 50}. Returns empty if the label does not start with the prefix or has no
     * trailing integer.
     */
    private static OptionalInt parseSetpointValue(String label, String prefix) {
        if (label.length() <= prefix.length() || !label.regionMatches(true, 0, prefix, 0, prefix.length())) {
            return OptionalInt.empty();
        }
        String rest = label.substring(prefix.length()).trim();
        int i = 0;
        if (i < rest.length() && (rest.charAt(i) == '+' || rest.charAt(i) == '-')) {
            i++;
        }
        int digitsStart = i;
        while (i < rest.length() && Character.isDigit(rest.charAt(i))) {
            i++;
        }
        if (i == digitsStart) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(rest.substring(0, i)));
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    // ---- Page navigation ----------------------------------------------------------------------------------------

    /**
     * @return the id of the most recently completed menu page, or {@code -1} if no page has loaded yet.
     */
    public int currentPageId() {
        return currentPageId.get();
    }

    /**
     * Renders the most recently completed page as a multi-line, human-readable dump (page id, message lines and the
     * button grid with each button's slot index, keycode, state byte and label). Intended for diagnostics — e.g.
     * inspecting the colour-light mode catalog the panel actually serves for a given light.
     *
     * @return a description of the last completed page, or a note that no page has loaded yet
     */
    public String describeCompletedPage() {
        IaqTouchPage page = completedPage.get();
        if (page == null) {
            return "no page loaded";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("page 0x%02x", page.pageType()));
        for (String line : page.displayLines()) {
            sb.append("\n  msg| ").append(line);
        }
        int slot = 0;
        for (IaqTouchButton button : page.pageButtons) {
            if (button != null) {
                sb.append(String.format("%n  btn[%2d] keycode=0x%02x state=0x%02x | %s", slot, button.keycode(),
                        button.state(), button.name()));
            }
            slot++;
        }
        return sb.toString();
    }

    /**
     * Finds the keycode that presses the button whose (trimmed) label starts with {@code prefix} on the most recently
     * completed page, mirroring {@code iaqtFindButtonByLabel} on the cached page button table. Matching by prefix
     * accommodates the panel appending state to a label (e.g. {@code "Pool Heat 80"} or {@code "Aux1 ON"}); pass the
     * bare
     * device/heater name as the prefix.
     *
     * @param prefix the case-insensitive label prefix to match (e.g. {@code "Pool Heat"}, {@code "Aux1"})
     * @return the button's keycode, or {@link #NO_BUTTON} if no matching button is on the current page
     */
    public int findButtonKeycode(String prefix) {
        return findButtonKeycodeOn(completedPage.get(), prefix);
    }

    /**
     * @return {@code true} if a OneTouch page carrying at least one scene button has been decoded. Used by a scene
     *         refresh to know the page has actually rendered its scenes (an early/partial OneTouch render can arrive
     *         with no buttons before the full one).
     */
    public boolean hasOneTouchScenes() {
        IaqTouchPage page = completedOneTouchPage.get();
        return page != null && !page.buttons().isEmpty();
    }

    private static int findButtonKeycodeOn(@Nullable IaqTouchPage page, String prefix) {
        if (page == null) {
            return NO_BUTTON;
        }
        String wanted = prefix.trim();
        for (IaqTouchButton button : page.buttons()) {
            String label = button.name().trim();
            if (label.regionMatches(true, 0, wanted, 0, wanted.length())) {
                return button.keycode();
            }
        }
        return NO_BUTTON;
    }

    /**
     * Finds the keycode that presses the button at slot {@code index} on the most recently completed page, mirroring
     * {@code iaqtFindButtonByIndex}. Unlike {@link #findButtonKeycode(String)} this addresses a button positionally,
     * used by the colour-light page where a mode catalog is rendered in index order (mode index N is the button at slot
     * N), so a colour mode can be selected by index without depending on the panel's exact mode label spelling.
     *
     * @param index the button slot index on the current page
     * @return the button's keycode, or {@link #NO_BUTTON} if no button occupies that slot on the current page
     */
    /**
     * @return {@code true} if the most recently completed page advertises a "next page" arrow (a button at
     *         {@link #NEXT_PAGE_BUTTON_INDEX} of type {@link #NEXT_PAGE_BUTTON_TYPE}), meaning a {@link #KEY_NEXT_PAGE}
     *         press will reveal more list entries (used to walk the multi-page Devices list). Mirrors the blueprint's
     *         {@code iaqtFindButtonByIndex(16)->type == 0x03} guard.
     */
    public boolean hasNextDevicePage() {
        IaqTouchPage page = completedPage.get();
        if (page == null) {
            return false;
        }
        IaqTouchButton arrow = page.buttonAt(NEXT_PAGE_BUTTON_INDEX);
        return arrow != null && arrow.type() == NEXT_PAGE_BUTTON_TYPE;
    }

    public int findButtonKeycodeAt(int index) {
        IaqTouchPage page = completedPage.get();
        if (page == null) {
            return NO_BUTTON;
        }
        IaqTouchButton button = page.buttonAt(index);
        return button != null ? button.keycode() : NO_BUTTON;
    }

    /**
     * @param prefix the case-insensitive label prefix of the button to inspect (e.g. a light's {@code "Pool Light"})
     * @return {@code true} if the matching button on the most recently completed page reports a non-OFF state byte
     *         (on, flashing, enabled or a dimmer percentage), used by the colour-mode sequence to decide whether the
     *         panel will raise the "change colour while on?" popup. {@code false} if the button is absent or OFF.
     */
    public boolean isButtonOn(String prefix) {
        IaqTouchPage page = completedPage.get();
        if (page == null) {
            return false;
        }
        String wanted = prefix.trim();
        for (IaqTouchButton button : page.buttons()) {
            String label = button.name().trim();
            if (label.regionMatches(true, 0, wanted, 0, wanted.length())) {
                return button.state() > 0x00;
            }
        }
        return false;
    }

    /**
     * @param index the message-line index on the most recently completed page
     * @return the trimmed text of that message line (e.g. the {@code "AM"} / {@code "PM"} line on the Set Time page,
     *         mirroring {@code iaqtGetMessageLine}), or {@code null} if the page has no such line.
     */
    public @Nullable String currentMessageLine(int index) {
        IaqTouchPage page = completedPage.get();
        return page != null ? page.messageLine(index) : null;
    }

    /**
     * Reads the integer value the panel appended to the button whose label starts with {@code prefix} on the most
     * recently completed page (e.g. {@code 80} from a {@code "Pool Heat 80"} button), mirroring the
     * {@code rsm_atoi(&button->name + strlen(name))} confirmation read in
     * {@code set_aqualink_iaqtouch_heater_setpoint}.
     *
     * @param prefix the case-insensitive label prefix preceding the value
     * @return the trailing integer, or empty if the button is absent or carries no trailing integer
     */
    public OptionalInt readButtonValue(String prefix) {
        // After a value commit the panel re-streams the edited button before any PAGE_END, so the freshest value lives
        // on the still-loading page; prefer it, then fall back to the last completed page (the steady-state read path).
        IaqTouchPage loading;
        synchronized (this) {
            loading = loadingPage;
        }
        OptionalInt fromLoading = readButtonValueFrom(loading, prefix);
        if (fromLoading.isPresent()) {
            return fromLoading;
        }
        return readButtonValueFrom(completedPage.get(), prefix);
    }

    private static OptionalInt readButtonValueFrom(@Nullable IaqTouchPage page, String prefix) {
        if (page == null) {
            return OptionalInt.empty();
        }
        for (IaqTouchButton button : page.buttons()) {
            OptionalInt value = parseSetpointValue(button.name().trim(), prefix);
            if (value.isPresent()) {
                return value;
            }
        }
        return OptionalInt.empty();
    }

    /**
     * Returns a future that completes with the id of the next menu page to finish loading (the next
     * {@link #CMD_PAGE_END}). Mirrors {@code waitfor_iaqt_nextPage}, which returns the loaded page's id. Only one such
     * wait may be outstanding at a time; a new call supersedes (cancels) an unfinished previous one.
     *
     * @param timeout how long to wait before failing the future with a {@link TimeoutException}
     * @param scheduler the scheduler used to enforce the timeout
     * @return a future completing with the loaded page id, or exceptionally on timeout
     */
    public CompletableFuture<Integer> awaitNextPage(Duration timeout, ScheduledExecutorService scheduler) {
        CompletableFuture<Integer> future = new CompletableFuture<>();
        CompletableFuture<Integer> previous = nextPageWaiter.getAndSet(future);
        if (previous != null) {
            previous.cancel(false);
        }
        // Supersede any previous timeout task before arming the new one, so a superseded wait's timer does not linger.
        cancelNextPageTimeout();
        ScheduledFuture<?> timeoutTask = scheduler.schedule(() -> {
            if (nextPageWaiter.compareAndSet(future, null)) {
                future.completeExceptionally(new TimeoutException("iAqualinkTouch page did not load within budget"));
            }
        }, Math.max(0, timeout.toMillis()), TimeUnit.MILLISECONDS);
        nextPageTimeout.set(timeoutTask);
        // If the page (or a superseding wait) already resolved this future before the task was stored, cancel it now.
        if (future.isDone() && nextPageTimeout.compareAndSet(timeoutTask, null)) {
            timeoutTask.cancel(false);
        }
        return future;
    }

    /**
     * Returns a future that completes once a key queued at or after {@code previousKeysSent} has actually been
     * transmitted (popped on a {@link #CMD_POLL}), with a timeout. This is the event-driven analogue of
     * {@code waitfor_iaqt_queue2empty}: the setpoint write must not queue the numeric value until the heater button key
     * is on the wire, otherwise the value would race ahead of the button selection.
     *
     * @param previousKeysSent the {@link #programmingKeysSent()} value captured immediately before {@link #press(int)}
     * @param timeout how long to wait before failing the future with a {@link TimeoutException}
     * @param scheduler the scheduler used to enforce the timeout
     * @return a future completing when the key has been transmitted, or exceptionally on timeout
     */
    public CompletableFuture<@Nullable Void> awaitKeySent(long previousKeysSent, Duration timeout,
            ScheduledExecutorService scheduler) {
        CompletableFuture<@Nullable Void> signal = awaitKeySent(previousKeysSent);
        if (signal.isDone()) {
            return signal;
        }
        ScheduledFuture<?> timeoutTask = scheduler.schedule(
                () -> signal.completeExceptionally(new TimeoutException("iAqualinkTouch key was not transmitted")),
                Math.max(0, timeout.toMillis()), TimeUnit.MILLISECONDS);
        signal.whenComplete((ignored, error) -> timeoutTask.cancel(false));
        return signal;
    }

    /**
     * Returns a future that completes once the queued control command is actually transmitted, i.e. the panel polled
     * {@link #CMD_CTRL_READY} and {@link #computeResponse(BusFrame)} emitted the full Jandy command. This is the
     * event-driven analogue of {@code waitfor_iaqt_ctrl_queue2empty}; arm it <em>after</em> {@link #queueControlNumber}
     * (or {@link #queueControlCommand}) so the write step waits for the real emission rather than guessing a delay.
     * <p>
     * If the payload was already emitted before this call (a fast CTRL_READY poll), the returned future is already
     * complete. Only one such wait may be outstanding; a new call supersedes (cancels) an unfinished previous one.
     *
     * @param timeout how long to wait before failing the future with a {@link TimeoutException}
     * @param scheduler the scheduler used to enforce the timeout
     * @return a future completing when the control command has been sent, or exceptionally on timeout
     */
    public CompletableFuture<@Nullable Void> awaitControlSent(Duration timeout, ScheduledExecutorService scheduler) {
        // If nothing is pending, the command has already gone out (or was never queued); complete immediately.
        if (pendingControlPayload.get() == null) {
            return CompletableFuture.completedFuture(null);
        }
        return armSignal(controlSentWaiter, timeout, scheduler,
                "iAqualinkTouch control command was not transmitted within budget");
    }

    /**
     * Returns a future that completes when the panel next streams a {@link #CMD_PAGE_BUTTON} (a {@code 0x24} inbound),
     * the event-driven analogue of {@code waitfor_iaqt_nextMessage(CMD_IAQ_PAGE_BUTTON)}. After a value commit the
     * panel
     * re-renders the edited button with its new value (rather than serving a fresh delimited page), so a confirmation
     * read keys off this signal. Only one such wait may be outstanding; a new call supersedes the previous one.
     *
     * @param timeout how long to wait before failing the future with a {@link TimeoutException}
     * @param scheduler the scheduler used to enforce the timeout
     * @return a future completing when the next page button arrives, or exceptionally on timeout
     */
    public CompletableFuture<@Nullable Void> awaitNextButton(Duration timeout, ScheduledExecutorService scheduler) {
        return armSignal(nextButtonWaiter, timeout, scheduler,
                "iAqualinkTouch did not re-stream a page button within budget");
    }

    /**
     * Arms a single-shot void signal held in {@code slot}, superseding any previous waiter, and schedules a timeout
     * that
     * fails the future if the signal does not fire. Shared by {@link #awaitControlSent} and {@link #awaitNextButton}.
     */
    private static CompletableFuture<@Nullable Void> armSignal(
            AtomicReference<@Nullable CompletableFuture<@Nullable Void>> slot, Duration timeout,
            ScheduledExecutorService scheduler, String timeoutMessage) {
        CompletableFuture<@Nullable Void> future = new CompletableFuture<>();
        CompletableFuture<@Nullable Void> previous = slot.getAndSet(future);
        if (previous != null) {
            previous.cancel(false);
        }
        ScheduledFuture<?> timeoutTask = scheduler.schedule(() -> {
            if (slot.compareAndSet(future, null)) {
                future.completeExceptionally(new TimeoutException(timeoutMessage));
            }
        }, Math.max(0, timeout.toMillis()), TimeUnit.MILLISECONDS);
        // Cancel the timer once the signal resolves so it does not linger.
        future.whenComplete((ignored, error) -> timeoutTask.cancel(false));
        return future;
    }

    private synchronized IaqTouchPage ensurePage() {
        IaqTouchPage page = loadingPage;
        if (page == null) {
            // A button/message arrived without a preceding PAGE_START (e.g. the status page's second screen, which
            // streams buttons without delimiters); start an implicit page so the data is still captured.
            page = new IaqTouchPage(0);
            loadingPage = page;
        }
        return page;
    }

    // ---- Popup ("long") message --------------------------------------------------------------------------------

    private void decodePopup(BusFrame frame, PanelUpdateSink sink) {
        // CMD_IAQ_MSG_LONG: PKT 6.. is the text (payload offset 2), per the rsm_strncpy(_popupMsg, packet + 6,...).
        if (frame.payloadLength() < 2) {
            return;
        }
        String message = decodeText(frame, 2);
        if (message.isEmpty()) {
            return;
        }
        publishDisplayLine(message);
        sink.onSystemUpdate(DecodedSystemUpdate.builder().lastMessage(message).build());
    }

    // ---- Binary status pages ------------------------------------------------------------------------------------

    private void decodeMainStatus(BusFrame frame, PanelUpdateSink sink) {
        // process_iAqualinkStatusPacket (0x70): payload[0]=numberBytes; payload[1 + i]=type for slot i; the value for
        // slot i is at payload[1 + numberBytes + i]. The decode is POSITIONAL (the i-indexed switch), matching the
        // blueprint's shipped logic and captures: the field at a given index is stable while its type byte is
        // NOT (e.g. air temp sits at index 9 with type 0x0f on one packet and 0x1a on another), so validating by type
        // would reject valid data. AqualinkD itself treats 0x70 as low-confidence (its non-PDA path only logs) and
        // prefers the JXi/LXi heater PING ({@link JxiHeaterDecoder}) + AllButton/page sources for temps/setpoints; we
        // keep 0x70 as the binary fallback for panels without those, and the domain merges it field-by-field.
        if (frame.payloadLength() < 1) {
            return;
        }
        int numberBytes = frame.byteAt(0);
        int valueBase = 1 + numberBytes;
        DecodedSystemUpdate.Builder system = DecodedSystemUpdate.builder();
        boolean anySystem = false;
        boolean spaActive = false;

        for (int i = 0; i <= numberBytes; i++) {
            int valueIndex = valueBase + i;
            if (valueIndex >= frame.payloadLength()) {
                break;
            }
            int value = frame.byteAt(valueIndex);
            if (value == 0xff) {
                continue; // 0xff == not present, per the blueprint.
            }
            switch (i) {
                case 0 -> emitPower("Filter Pump", value, sink);
                case 1 -> sink.onDeviceUpdate(DecodedDeviceUpdate.builder(POOL_HEATER_ID, DeviceKind.POOL_HEATER)
                        .indicator(indicatorFor(value)).build());
                case 2 -> {
                    spaActive = value != 0x00; // remembered for the water-temp body routing at slot 11
                    emitPower("Spa", value, sink);
                }
                case 3 -> sink.onDeviceUpdate(DecodedDeviceUpdate.builder(SPA_HEATER_ID, DeviceKind.SPA_HEATER)
                        .indicator(indicatorFor(value)).build());
                case 5 -> {
                    sink.onDeviceUpdate(DecodedDeviceUpdate.builder(POOL_HEATER_ID, DeviceKind.POOL_HEATER)
                            .setpoint(degrees(value)).build());
                }
                case 7 -> {
                    sink.onDeviceUpdate(DecodedDeviceUpdate.builder(SPA_HEATER_ID, DeviceKind.SPA_HEATER)
                            .setpoint(degrees(value)).build());
                }
                case 9 -> {
                    system.airTemp(degrees(value));
                    anySystem = true;
                }
                case 11 -> {
                    // One water sensor reads whichever body is circulating; route it to the ACTIVE body (the spa when
                    // the spa is on, else the pool), mirroring AqualinkD - NOT to both, which would put the spa's water
                    // temp on the pool channel on a dual-body panel.
                    if (spaActive) {
                        system.spaTemp(degrees(value));
                    } else {
                        system.poolTemp(degrees(value));
                    }
                    anySystem = true;
                }
                default -> {
                    // Other positional slots are not decoded.
                }
            }
        }
        if (anySystem) {
            sink.onSystemUpdate(system.build());
        }
    }

    private void emitPower(String rawLabel, int value, PanelUpdateSink sink) {
        String label = normalizeDeviceLabel(rawLabel.trim());
        if (label.isEmpty()) {
            return;
        }
        emitDeviceState(label, indicatorFor(value), sink);
    }

    private void decodeDeviceStatusPage(BusFrame frame, PanelUpdateSink sink) {
        // CMD_IAQ_1TOUCH_STATUS / CMD_IAQ_AUX_STATUS: length-prefixed label + status records. Layout differs slightly
        // (the 1TOUCH page's first record starts after numLabels type bytes; the AUX page starts after payload[0]).
        // Both encode each record as: status byte, then a length byte, then that many label bytes (1TOUCH) or
        // status + 3 type bytes + length + label (AUX). Only the on/off label records are decoded.
        if (frame.command() == CMD_1TOUCH_STATUS) {
            decode1TouchStatus(frame, sink);
        } else if (decodeAux) {
            decodeAuxStatus(frame, sink);
        }
    }

    private void decode1TouchStatus(BusFrame frame, PanelUpdateSink sink) {
        if (frame.payloadLength() < 1) {
            return;
        }
        int numLabels = frame.byteAt(0);
        if (numLabels <= 1) {
            return; // numLabels == 1 is the undecoded pump-name list per the blueprint.
        }
        // start = numLabels + 4 + 1 in packet terms == numLabels + 1 in payload terms.
        int pos = numLabels + 1;
        for (int i = 0; i < numLabels; i++) {
            if (pos + 1 >= frame.payloadLength()) {
                break;
            }
            int status = frame.byteAt(pos);
            int len = frame.byteAt(pos + 1);
            int labelStart = pos + 2;
            if (labelStart + len > frame.payloadLength()) {
                break;
            }
            String label = decodeRange(frame, labelStart, len);
            emitScene(label, status, sink);
            pos = labelStart + len;
        }
    }

    private void decodeAuxStatus(BusFrame frame, PanelUpdateSink sink) {
        // process_iAqualinkStatusPacket (0x72): start = payload[0] + 5 (packet terms) == payload[0] + 1 (payload).
        // Each record: status, type1, type2, type3, labelLen, label...
        if (frame.payloadLength() < 1) {
            return;
        }
        int pos = frame.byteAt(0) + 1;
        while (pos + 5 <= frame.payloadLength()) {
            int status = frame.byteAt(pos);
            int labelLen = frame.byteAt(pos + 4);
            int labelStart = pos + 5;
            if (labelStart + labelLen > frame.payloadLength()) {
                break;
            }
            String label = decodeRange(frame, labelStart, labelLen);
            if (!label.isBlank()) {
                emitPower(label, status, sink);
            }
            pos = labelStart + labelLen;
        }
    }

    // ---- Text helpers -----------------------------------------------------------------------------------------

    /**
     * Decodes ASCII text from {@code payloadFrom} to the end of the payload, replacing NUL/control bytes with spaces
     * and
     * trimming, mirroring {@code rsm_strncpy} into the display buffers.
     */
    private static String decodeText(BusFrame frame, int payloadFrom) {
        int len = frame.payloadLength() - payloadFrom;
        if (len <= 0) {
            return "";
        }
        return decodeRange(frame, payloadFrom, len);
    }

    private static String decodeRange(BusFrame frame, int from, int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            int b = frame.byteAt(from + i);
            bytes[i] = (byte) (b < 0x20 ? ' ' : b);
        }
        return new String(bytes, StandardCharsets.US_ASCII).trim();
    }

    /**
     * Decodes a button name that the panel encodes as NUL-separated words (e.g. {@code "Pool\0Heat\0"}), rendering them
     * space-separated and trimmed, mirroring {@code rsm_strncpy_nul2sp}.
     */
    private static String decodeNulSeparatedText(BusFrame frame, int payloadFrom) {
        int len = frame.payloadLength() - payloadFrom;
        if (len <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            int b = frame.byteAt(payloadFrom + i);
            sb.append(b < 0x20 ? ' ' : (char) b);
        }
        // Collapse runs of whitespace produced by NUL separators and trim.
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    // ---- Page model -------------------------------------------------------------------------------------------

    /**
     * One button on a touchscreen page: its rendered label, the raw type/state bytes and the resolved keycode that
     * "presses" it (mirrors {@code struct iaqt_page_button}).
     */
    private record IaqTouchButton(String name, int type, int state, int keycode) {
    }

    /** Accumulator for a single touchscreen page being streamed between PAGE_START and PAGE_END. */
    private static final class IaqTouchPage {
        private static final int MAX_LINES = 18;
        private static final int MAX_BUTTONS = 24;

        private final int pageType;
        private final String[] messageLines = new String[MAX_LINES];
        private final String[] tableRows = new String[MAX_LINES];
        private final IaqTouchButton[] pageButtons = new IaqTouchButton[MAX_BUTTONS];

        IaqTouchPage(int pageType) {
            this.pageType = pageType;
        }

        int pageType() {
            return pageType;
        }

        void putMessageLine(int index, String text) {
            if (index >= 0 && index < MAX_LINES) {
                messageLines[index] = text;
            }
        }

        @Nullable
        String messageLine(int index) {
            return index >= 0 && index < MAX_LINES ? messageLines[index] : null;
        }

        void putTableRow(int index, String text) {
            if (index >= 0 && index < MAX_LINES) {
                tableRows[index] = text;
            }
        }

        void putButton(int index, IaqTouchButton button) {
            if (index >= 0 && index < MAX_BUTTONS) {
                pageButtons[index] = button;
            }
        }

        List<IaqTouchButton> buttons() {
            List<IaqTouchButton> result = new ArrayList<>();
            for (IaqTouchButton button : pageButtons) {
                if (button != null) {
                    result.add(button);
                }
            }
            return result;
        }

        @Nullable
        IaqTouchButton buttonAt(int index) {
            return index >= 0 && index < MAX_BUTTONS ? pageButtons[index] : null;
        }

        /** The assembled, non-blank message lines followed by table rows, in index order. */
        List<String> displayLines() {
            List<String> lines = new ArrayList<>();
            for (String line : messageLines) {
                if (line != null && !line.isBlank()) {
                    lines.add(line);
                }
            }
            for (String row : tableRows) {
                if (row != null && !row.isBlank()) {
                    lines.add(row);
                }
            }
            return lines;
        }
    }
}
