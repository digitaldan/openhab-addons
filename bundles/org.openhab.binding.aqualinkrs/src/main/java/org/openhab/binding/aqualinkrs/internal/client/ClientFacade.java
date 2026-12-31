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
package org.openhab.binding.aqualinkrs.internal.client;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.equipment.EquipmentDecoderRegistry;
import org.openhab.binding.aqualinkrs.internal.client.iface.AbstractControlInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.ControlInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.IaqTouchInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.iface.KeypadInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.OneTouchInterface;
import org.openhab.binding.aqualinkrs.internal.client.iface.PdaInterface;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.SequenceRunner;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchDeviceOnOffSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchGetSetpointsSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchNavigator;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchSetBoostSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchSetClockSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchSetColorModeSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchSetSetpointSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchSetSpeedSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.iaqtouch.IaqTouchSetSwgSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadKeys;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadPowerSwitch;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadSetChlorinatorSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadSetClockSequence;
import org.openhab.binding.aqualinkrs.internal.client.sequence.keypad.KeypadSetSetpointSequence;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelGateway;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.spi.RunMacroIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetBoostIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetChlorinatorOutputIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetClockIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetColorModeIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetPowerIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetSetpointIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetSpeedIntent;
import org.openhab.binding.aqualinkrs.internal.client.transport.LinkSettings;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485LinkFactory;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link PanelGateway} implementation that ties the whole client together. It is the object a
 * {@link org.openhab.binding.aqualinkrs.internal.client.DefaultPoolController} drives.
 * <p>
 * On construction the facade assembles, from {@link ClientSettings}:
 * <ul>
 * <li>the active {@link ControlInterface} the client emulates on the bus (chosen by
 * {@link ClientSettings#activeInterface()});</li>
 * <li>the passive {@link EquipmentDecoderRegistry} gated by {@link ClientSettings#readDevices()};</li>
 * <li>a {@link BusEngine} owning the reader thread that reads, dispatches and acks bus frames; and</li>
 * <li>a {@link SequenceRunner} that serializes menu-programming sequences against the active interface.</li>
 * </ul>
 *
 * <h2>Intent dispatch</h2>
 * <p>
 * On the keypad, power goes through {@link KeypadPowerSwitch} and setpoints, chlorinator output and the clock through a
 * {@link MenuSequence}. On the touchscreen every intent is a page navigation, see
 * {@link #dispatchTouchscreen(GatewayIntent)}. Commands run one at a time. Anything an interface cannot do, including
 * every command on the OneTouch and PDA interfaces, returns a failed future.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class ClientFacade implements PanelGateway {

    /**
     * Reopens the underlying RS485 link from scratch, used by the {@link BusEngine} reconnect loop. Implementations
     * return a fresh, open {@link Rs485Link} (e.g. by re-running the link factory) or throw if the link cannot
     * currently
     * be opened, in which case the engine backs off and retries.
     */
    @FunctionalInterface
    public interface LinkReopener {
        /**
         * @return a freshly opened replacement link
         * @throws IOException if the link cannot be opened right now
         */
        Rs485Link open() throws IOException;
    }

    private final Logger logger = LoggerFactory.getLogger(ClientFacade.class);

    /**
     * Hard backstop for a single serialized touchscreen navigation. Longer than the longest legitimate navigation
     * (the OneTouch scene page can take ~12 page-views of a few seconds each); a navigation still pending after this is
     * abandoned so it cannot wedge later navigations on the single queue thread.
     */
    private static final Duration NAVIGATION_TIMEOUT = Duration.ofSeconds(90);

    private final ClientSettings settings;
    private final ControlInterface active;
    /**
     * Read-only passive companion interfaces emulated alongside {@link #active} - they own no bus address and only
     * {@linkplain ControlInterface#eavesdrops(BusFrame) eavesdrop}. The touchscreen eavesdropper here decodes the
     * iAqualink binary status ({@code 0x70/71/72}) a gateway elicits, so the rich gateway reads (water temps, scenes,
     * aux labels) flow even when the primary interface is an AllButton keypad. Mirrors AqualinkD reading the iAqualink
     * status passively while its AllButton/OneTouch devices own the bus dialogue.
     */
    private final List<ControlInterface> passiveInterfaces;
    private final EquipmentDecoderRegistry registry;
    private final SequenceRunner sequenceRunner;
    /** Confirmed on/off switching, or {@code null} when the active interface is not a keypad. */
    private final @Nullable KeypadPowerSwitch keypadPowerSwitch;

    /**
     * The link currently in use. Starts as the link passed in / opened at construction and is swapped to each freshly
     * reopened link by the reconnect callback, so {@link #close()} always closes the live link (no leak across
     * reconnects).
     */
    private final AtomicReference<Rs485Link> currentLink;

    /** Reopens the link after a link error, or {@code null} when reconnection is not supported (e.g. a loopback). */
    private final @Nullable LinkReopener reopener;

    private volatile boolean closed;
    /** The last keypad operation. The next one starts when it finishes. */
    private CompletableFuture<@Nullable Void> keypadQueue = CompletableFuture.completedFuture(null);

    private @Nullable BusEngine engine;
    private @Nullable PanelUpdateSink sink;
    private BusEngine.@Nullable FrameTap frameTap;

    /** Lazily created daemon scheduler that bounds iAqualinkTouch page-load waits; owned and closed by this facade. */
    private @Nullable ScheduledExecutorService navigationScheduler;

    /**
     * Single-thread executor that runs touchscreen navigations strictly one-at-a-time (command dispatch,
     * device/setpoint/scene refresh): the panel is a single display the emulated touch device drives, so two
     * overlapping
     * page-navigation sequences would interleave keypresses and corrupt each other (and clobber the single-slot
     * page-wait, wedging both). Each task blocks on its navigation's completion with a hard timeout backstop, so a
     * navigation that never completes cannot wedge the queue - it is abandoned and the next runs. Distinct from
     * {@link #navigationScheduler} (which fires the page-wait timeouts and must never be blocked).
     */
    private @Nullable ExecutorService navigationExecutor;

    /**
     * Builds a facade over an already-open link with no reconnect capability: on a link error the engine reports
     * DISCONNECTED and the reader thread exits, leaving recovery to the owner. Use
     * {@link #ClientFacade(Rs485Link, ClientSettings, LinkReopener)} to enable auto-reconnect.
     *
     * @param link the open RS485 link
     * @param settings the client settings
     */
    public ClientFacade(Rs485Link link, ClientSettings settings) {
        this(link, settings, null);
    }

    /**
     * Builds a facade over an already-open link that auto-reconnects through {@code reopener} after a link error.
     *
     * @param link the open RS485 link
     * @param settings the client settings
     * @param reopener reopens the link after an error, or {@code null} for no reconnect
     */
    public ClientFacade(Rs485Link link, ClientSettings settings, @Nullable LinkReopener reopener) {
        this.currentLink = new AtomicReference<>(link);
        this.reopener = reopener;
        this.settings = settings;
        this.active = buildInterface(settings.activeInterface(), settings.emulatedAddress(), settings.enableIaqualink(),
                settings.temperatureUnit());
        this.passiveInterfaces = buildPassiveInterfaces(settings.activeInterface(), settings.temperatureUnit());
        this.registry = EquipmentDecoderRegistry.withAll(settings.readDevices(), settings.temperatureUnit());
        this.sequenceRunner = new SequenceRunner(active);
        this.keypadPowerSwitch = active instanceof KeypadInterface keypad ? new KeypadPowerSwitch(keypad) : null;
    }

    /**
     * Builds a facade that opens its link from a factory + URI and auto-reconnects by re-opening from the same factory
     * after a link error; the opened link is owned and closed by this facade.
     *
     * @param factory the link factory
     * @param uri the link URI
     * @param settings the client settings
     * @throws IOException if the link cannot be opened
     */
    public ClientFacade(Rs485LinkFactory factory, String uri, ClientSettings settings) throws IOException {
        this(open(factory, uri, settings), settings, () -> open(factory, uri, settings));
    }

    private static Rs485Link open(Rs485LinkFactory factory, String uri, ClientSettings settings) throws IOException {
        LinkSettings base = LinkSettings.defaults(uri);
        LinkSettings linkSettings = new LinkSettings(base.uri(), base.baud(), base.dataBits(), base.parity(),
                base.stopBits(), base.readTimeout(), settings.frameDelay());
        return factory.open(linkSettings);
    }

    private static ControlInterface buildInterface(InterfaceKind kind, int emulatedAddress, boolean enableIaqualink,
            TemperatureUnit unit) {
        if (emulatedAddress == ClientSettings.AUTO_ADDRESS) {
            return switch (kind) {
                case KEYPAD -> new KeypadInterface();
                case THREE_BUTTON -> new OneTouchInterface();
                case TOUCHSCREEN -> new IaqTouchInterface(unit);
                case HANDHELD -> new PdaInterface(AbstractControlInterface.NO_BOUND_ADDRESS, unit);
            };
        }
        return switch (kind) {
            case KEYPAD -> new KeypadInterface(emulatedAddress);
            case THREE_BUTTON -> new OneTouchInterface(emulatedAddress);
            case TOUCHSCREEN -> new IaqTouchInterface(emulatedAddress, enableIaqualink, unit);
            case HANDHELD -> new PdaInterface(emulatedAddress, unit);
        };
    }

    /**
     * Builds the read-only passive companion interfaces (see {@link #passiveInterfaces}) for a given primary interface.
     * Every primary that is not itself a touchscreen gets a touchscreen eavesdropper, so the rich iAqualink binary
     * status ({@code 0x70/71/72}) a gateway elicits is decoded regardless of which device the binding actively
     * emulates.
     * A touchscreen primary already decodes that status itself, so it gets no companion.
     */
    private static List<ControlInterface> buildPassiveInterfaces(InterfaceKind primaryKind, TemperatureUnit unit) {
        if (primaryKind == InterfaceKind.TOUCHSCREEN) {
            return List.of();
        }
        return List.of(IaqTouchInterface.eavesdropOnly(primaryKind != InterfaceKind.KEYPAD, unit));
    }

    @Override
    public void start(PanelUpdateSink sink) {
        this.sink = sink;
        BusEngine.ReopenCallback reopenCallback = reconnectCallback();
        List<ControlInterface> engineInterfaces = new ArrayList<>();
        engineInterfaces.add(active);
        engineInterfaces.addAll(passiveInterfaces);
        BusEngine busEngine = new BusEngine(currentLink.get(), engineInterfaces, registry, sink, reopenCallback,
                settings.reconnectBackoff());
        BusEngine.FrameTap tap = frameTap;
        if (tap != null) {
            busEngine.setFrameTap(tap);
        }
        this.engine = busEngine;
        sink.onConnectionState(GatewayConnectionState.CONNECTING);
        busEngine.start();
    }

    /**
     * Builds the {@link BusEngine.ReopenCallback} the engine uses after a link error, or {@code null} when no
     * {@link LinkReopener} was supplied (the engine then reports DISCONNECTED and exits). The
     * callback closes the stale link before opening a fresh one and publishes the new link into {@link #currentLink} so
     * {@link #close()} always tears down the live link and no stream/thread leaks across reconnects.
     */
    private BusEngine.@Nullable ReopenCallback reconnectCallback() {
        LinkReopener linkReopener = reopener;
        if (linkReopener == null) {
            return null;
        }
        return () -> {
            Rs485Link stale = currentLink.get();
            try {
                stale.close();
            } catch (RuntimeException e) {
                logger.debug("Error closing stale link before reconnect", e);
            }
            Rs485Link fresh = linkReopener.open();
            currentLink.set(fresh);
            if (closed) {
                fresh.close();
                throw new IOException("Client closed while reconnecting");
            }
            return fresh;
        };
    }

    /**
     * Installs a diagnostic {@link BusEngine.FrameTap} that observes inbound frames and outbound replies. Set it before
     * {@link #start(PanelUpdateSink)}; it is forwarded to the engine on start (and applied immediately if already
     * running).
     *
     * @param tap the tap, or {@code null} to clear
     */
    public void setFrameTap(BusEngine.@Nullable FrameTap tap) {
        this.frameTap = tap;
        BusEngine busEngine = engine;
        if (busEngine != null) {
            busEngine.setFrameTap(tap);
        }
    }

    @Override
    public CompletableFuture<@Nullable Void> dispatch(GatewayIntent intent) {
        try {
            if (settings.activeInterface() == InterfaceKind.TOUCHSCREEN) {
                // Serialize with any other navigation: the panel is a single display the
                // emulated touch device drives, so two overlapping page-navigation sequences would interleave
                // keypresses.
                return serializeNavigation(() -> dispatchTouchscreen(intent));
            }
            if (active instanceof KeypadInterface keypad) {
                return serializeKeypad(() -> dispatchKeypad(keypad, intent));
            }
            return failed("The " + settings.activeInterface() + " interface is read-only");
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /**
     * Dispatches an intent on the iAqualinkTouch interface, lowering each supported intent to an
     * {@code ...sequence.iaqtouch} navigation that drives the paged menu. The returned future completes when the panel
     * has accepted (and, for setpoints, confirmed) the command.
     * <ul>
     * <li>{@link SetPowerIntent} / {@link RunMacroIntent}: press the device's button on the Devices page (a toggle, per
     * the panel) via {@link IaqTouchDeviceOnOffSequence}.</li>
     * <li>{@link SetSetpointIntent}: set the pool / spa heater setpoint on the Set Temp page via
     * {@link IaqTouchSetSetpointSequence}.</li>
     * <li>{@link SetChlorinatorOutputIntent}: set the SWG percent on the Set Aquapure page via
     * {@link IaqTouchSetSwgSequence}.</li>
     * <li>{@link SetBoostIntent}: start / stop the SWG Quick Boost on the Set Aquapure page via
     * {@link IaqTouchSetBoostSequence}.</li>
     * <li>{@link SetSpeedIntent}: set a variable-speed pump's speed from its Devices-page speed-adjust button via
     * {@link IaqTouchSetSpeedSequence}.</li>
     * <li>{@link SetColorModeIntent}: select a colour light's mode on the colour-light page via
     * {@link IaqTouchSetColorModeSequence}.</li>
     * <li>{@link SetClockIntent}: set the panel date / time on the Set Time page via
     * {@link IaqTouchSetClockSequence}.</li>
     * </ul>
     * Any intent without a touchscreen lowering returns a failed future rather than silently no-op'ing, so the caller
     * sees the gap.
     */
    private CompletableFuture<@Nullable Void> dispatchTouchscreen(GatewayIntent intent) {
        if (!(active instanceof IaqTouchInterface touch)) {
            return failed("Active touchscreen interface is not an IaqTouchInterface");
        }
        ScheduledExecutorService scheduler = navigationScheduler();
        if (intent instanceof SetPowerIntent power) {
            return new IaqTouchDeviceOnOffSequence(touch, scheduler, power.target().value()).run();
        }
        if (intent instanceof RunMacroIntent macro) {
            // OneTouch scenes are toggled from the Devices page (where they appear as buttons and the panel STAYS),
            // not the OneTouch page (0x4d), which is momentary - the panel shows it for a single render then returns to
            // Home, so a keypress aimed at it lands on the wrong page. Pressing the scene's Devices-page button is the
            // same reliable path as a device on/off toggle.
            return new IaqTouchDeviceOnOffSequence(touch, scheduler, macro.target().value()).run();
        }
        if (intent instanceof SetSetpointIntent setpoint) {
            int degrees = (int) Math.round(displayDegrees(setpoint));
            return new IaqTouchSetSetpointSequence(touch, scheduler, touchBodyFor(setpoint.target()), degrees).run();
        }
        if (intent instanceof SetChlorinatorOutputIntent swg) {
            return new IaqTouchSetSwgSequence(touch, scheduler, swgBodyFor(swg.target()), swg.percent()).run();
        }
        if (intent instanceof SetBoostIntent boost) {
            return new IaqTouchSetBoostSequence(touch, scheduler, boost.enabled()).run();
        }
        if (intent instanceof SetSpeedIntent speed) {
            return new IaqTouchSetSpeedSequence(touch, scheduler, speedButtonLabelsFor(speed.target()), speed.value())
                    .run();
        }
        if (intent instanceof SetColorModeIntent color) {
            return new IaqTouchSetColorModeSequence(touch, scheduler, color.target().value(), color.modeName()).run();
        }
        if (intent instanceof SetClockIntent clock) {
            LocalDateTime local = LocalDateTime.ofInstant(clock.time(), ZoneId.systemDefault());
            return new IaqTouchSetClockSequence(touch, scheduler, local).run();
        }
        return failed("Intent " + intent.getClass().getSimpleName()
                + " is not implemented for the iAqualinkTouch interface yet");
    }

    /**
     * Builds the speed-adjust button label candidates for a pump device, mirroring the {@code "VSPn Spd ADJ"} /
     * {@code "<pumpName> ADJ"} lookup in {@code set_aqualink_iaqtouch_pump_rpm}. The intent carries only the device id,
     * so the id (and its trailing index, if any) drives the labels.
     */
    private static List<String> speedButtonLabelsFor(DeviceId device) {
        String id = device.value();
        String trailingIndex = id.replaceAll("^.*?(\\d+)\\s*$", "$1");
        if (trailingIndex.equals(id) || trailingIndex.isEmpty()) {
            return List.of(id + " ADJ");
        }
        return List.of("VSP" + trailingIndex + " Spd ADJ", id + " ADJ");
    }

    /**
     * Infers the heater body a {@link SetSetpointIntent} targets from its device id (pool default, spa when the id
     * mentions spa), since the intent carries only the device. The freeze setpoint has no Set Temp button and is not
     * supported on the touchscreen.
     */
    private static IaqTouchSetSetpointSequence.Body touchBodyFor(DeviceId device) {
        return device.value().toLowerCase(Locale.ROOT).contains("spa") ? IaqTouchSetSetpointSequence.Body.SPA
                : IaqTouchSetSetpointSequence.Body.POOL;
    }

    /**
     * Infers which SWG body button to select from the chlorinator intent's device id (pool default, spa when named).
     */
    private static IaqTouchSetSwgSequence.Body swgBodyFor(DeviceId device) {
        return device.value().toLowerCase(Locale.ROOT).contains("spa") ? IaqTouchSetSwgSequence.Body.SPA
                : IaqTouchSetSwgSequence.Body.POOL;
    }

    private CompletableFuture<@Nullable Void> dispatchKeypad(KeypadInterface keypad, GatewayIntent intent) {
        if (intent instanceof SetPowerIntent power) {
            return setPower(power);
        }
        if (intent instanceof SetSetpointIntent setpoint) {
            return runKeypad(setpointSequence(setpoint));
        }
        if (intent instanceof SetChlorinatorOutputIntent swg) {
            IndicatorState spa = KeypadInterface.stateForKey(keypad.leds(), KeypadKeys.SPA);
            boolean spaActive = spa.toPowerState() == PowerState.ON;
            return runKeypad(new KeypadSetChlorinatorSequence(swg.percent(), spaActive));
        }
        if (intent instanceof SetClockIntent clock) {
            LocalDateTime local = LocalDateTime.ofInstant(clock.time(), ZoneId.systemDefault());
            return runKeypad(new KeypadSetClockSequence(local));
        }
        if (intent instanceof RunMacroIntent) {
            return failed("Scenes can only be run with the iAqualink Touch control interface");
        }
        return failed(intent.getClass().getSimpleName() + " is not supported by the keypad interface");
    }

    /**
     * Runs keypad operations one at a time. Menu keys and power keys share one keypad, so overlapping them would block
     * the power keys or press menu keys while a light shows its color menu.
     */
    private synchronized CompletableFuture<@Nullable Void> serializeKeypad(
            Supplier<CompletableFuture<@Nullable Void>> operation) {
        // Async, because a sequence must not be submitted from the thread that completed the previous one.
        CompletableFuture<@Nullable Void> next = keypadQueue.handle((ignored, error) -> null)
                .thenComposeAsync(ignored -> operation.get());
        keypadQueue = next;
        return next;
    }

    private CompletableFuture<@Nullable Void> setPower(SetPowerIntent intent) {
        KeypadPowerSwitch powerSwitch = keypadPowerSwitch;
        Optional<Integer> key = KeypadKeys.keyFor(intent.target());
        if (powerSwitch == null || key.isEmpty()) {
            return failed("The keypad has no key for '" + intent.target().value() + "'");
        }
        return powerSwitch.set(intent.target().value(), key.get(), intent.on());
    }

    private KeypadSetSetpointSequence setpointSequence(SetSetpointIntent intent) {
        int degrees = (int) Math.round(displayDegrees(intent));
        return new KeypadSetSetpointSequence(targetFor(intent.target()), degrees);
    }

    /**
     * Converts the requested setpoint to the panel's configured display unit (the unit the keypad menus show), so the
     * numeric stepper compares against the right number.
     */
    private double displayDegrees(SetSetpointIntent intent) {
        return settings.temperatureUnit() == TemperatureUnit.CELSIUS ? intent.value().toCelsius().value()
                : intent.value().toFahrenheit().value();
    }

    /**
     * Infers which setpoint menu a {@link SetSetpointIntent} targets from its device id (pool / spa / freeze), since
     * the
     * intent carries only the device, not the body. Defaults to the pool heater.
     */
    private static KeypadSetSetpointSequence.Target targetFor(DeviceId device) {
        String id = device.value().toLowerCase(Locale.ROOT);
        if (id.contains("freeze") || id.contains("frz")) {
            return KeypadSetSetpointSequence.Target.FREEZE;
        }
        if (id.contains("spa")) {
            return KeypadSetSetpointSequence.Target.SPA;
        }
        return KeypadSetSetpointSequence.Target.POOL;
    }

    /**
     * Reads the pool/spa heater setpoints.
     * <p>
     * Routed by the active interface. The AllButton keypad is a <em>passive</em> no-op: setpoints arrive on their own
     * from the {@code 0x70} main-status broadcast and the JXi/LX heater ping, so there is nothing to actively navigate
     * for. This is deliberate safety: blind menu navigation on a panel we do not truly drive can land keypresses on
     * live
     * equipment buttons and physically toggle them. The touchscreen runs {@link IaqTouchGetSetpointsSequence}
     * (navigates
     * {@code MENU -> SET TEMP}) only because that interface has no passive setpoint source; other interfaces are not
     * yet
     * supported and return a failed future.
     *
     * @return a future completing when the query finishes (immediately, for the passive keypad path)
     */
    public CompletableFuture<@Nullable Void> refreshSetpoints() {
        return switch (settings.activeInterface()) {
            // AllButton keypad: setpoints arrive passively (0x70 main status + the JXi/LX heater ping), so a periodic
            // menu-navigating read is both unnecessary and unsafe - blind menu keypresses can land on live equipment
            // buttons and physically toggle them. Return a success no-op; nothing is navigated on a timer.
            case KEYPAD -> CompletableFuture.completedFuture(null);
            case TOUCHSCREEN -> {
                if (active instanceof IaqTouchInterface touch) {
                    yield serializeNavigation(
                            () -> new IaqTouchGetSetpointsSequence(touch, navigationScheduler()).run());
                }
                yield failed("Active touchscreen interface is not an IaqTouchInterface");
            }
            default ->
                failed("Reading setpoints is not implemented for the " + settings.activeInterface() + " interface");
        };
    }

    /**
     * Diagnostic: navigates to the colour-light mode page for the named light and returns a dump of the page the panel
     * serves (the actual mode catalog: each mode button's slot, keycode, state and label). Pressing the light's button
     * is required to reach the page, so this transiently toggles the light; intended for interactive inspection only.
     *
     * @param lightLabel the light's Devices-page button label (e.g. {@code "Pool Light"})
     * @return a future yielding the page dump, or failing if the interface is not iAqualinkTouch or the page is not
     *         reached
     */
    public CompletableFuture<String> describeColorPage(String lightLabel) {
        if (!(active instanceof IaqTouchInterface touch)) {
            return CompletableFuture.failedFuture(
                    new UnsupportedOperationException("Active touchscreen interface is not an IaqTouchInterface"));
        }
        return new IaqTouchSetColorModeSequence(touch, navigationScheduler(), lightLabel, "").openColorPage()
                .thenApply(ignored -> touch.describeCompletedPage());
    }

    /**
     * Diagnostic: navigates {@code HOME -> DEVICES} and walks the Devices list with {@code NEXT_PAGE}, dumping each
     * page
     * the panel serves (id and its button grid). Used to inspect the real multi-page device layout. Read-only with
     * respect to equipment (only navigation keys are sent).
     *
     * @param maxPages the maximum number of Devices pages to walk
     * @return a future yielding the concatenated page dumps
     */
    public CompletableFuture<String> describeDevicePages(int maxPages) {
        if (!(active instanceof IaqTouchInterface touch)) {
            return CompletableFuture.failedFuture(
                    new UnsupportedOperationException("Active touchscreen interface is not an IaqTouchInterface"));
        }
        IaqTouchNavigator navigator = new IaqTouchNavigator(touch, navigationScheduler());
        StringBuilder sb = new StringBuilder();
        CompletableFuture<@Nullable Void> step = navigator
                .press(IaqTouchInterface.KEY_HOME, IaqTouchInterface.PAGE_HOME)
                .thenCompose(ignored -> navigator.pressForAny(IaqTouchInterface.KEY_DEVICES,
                        IaqTouchInterface.PAGE_DEVICES, IaqTouchInterface.PAGE_DEVICES_ALT,
                        IaqTouchInterface.PAGE_DEVICES2, IaqTouchInterface.PAGE_DEVICES3));
        for (int i = 0; i < maxPages; i++) {
            step = step.thenCompose(ignored -> {
                sb.append("=== device page ===\n").append(touch.describeCompletedPage()).append("\nhasNextArrow=")
                        .append(touch.hasNextDevicePage()).append('\n');
                if (!touch.hasNextDevicePage()) {
                    return CompletableFuture.completedFuture(null);
                }
                return navigator.pressForAny(IaqTouchInterface.KEY_NEXT_PAGE, IaqTouchInterface.PAGE_DEVICES,
                        IaqTouchInterface.PAGE_DEVICES_ALT, IaqTouchInterface.PAGE_DEVICES2,
                        IaqTouchInterface.PAGE_DEVICES3).handle((p, e) -> null);
            });
        }
        return step.thenApply(ignored -> sb.toString());
    }

    /**
     * Refreshes equipment on/off state by visiting the Devices page(s). This panel does not push device on/off
     * passively, so the states are only obtained by actively navigating the Devices pages (whose buttons decode into
     * device updates). Used by the binding's periodic state poll.
     *
     * @return a future completing once the Devices pages have been visited
     */
    public CompletableFuture<@Nullable Void> refreshDevices() {
        if (!(active instanceof IaqTouchInterface touch)) {
            // Non-touchscreen primaries (AllButton keypad, ...) read circuit on/off passively - AllButton STATUS LED
            // bytes plus the eavesdropped iAqualink aux status - so there is nothing to actively navigate for. This is
            // a
            // success no-op rather than a failure so the binding's periodic poll does not log a gap every cycle.
            return CompletableFuture.completedFuture(null);
        }
        return serializeNavigation(() -> new IaqTouchNavigator(touch, navigationScheduler()).visitDevicePages());
    }

    /**
     * Refreshes the OneTouch macros/scenes: navigates to the OneTouch page, whose decode publishes each scene as a
     * virtual-button device update with its current on/off state (the panel never pushes this passively). Used to
     * discover scenes and to read back their state after activating one. A no-op success on non-touchscreen interfaces
     * is not provided - it fails so the caller sees the gap.
     *
     * @return a future completing once the OneTouch page has loaded (and its scenes been emitted)
     */
    public CompletableFuture<@Nullable Void> refreshScenes() {
        if (!(active instanceof IaqTouchInterface touch)) {
            return failed("Refreshing scenes is only implemented for the iAqualinkTouch interface");
        }
        return serializeNavigation(() -> new IaqTouchNavigator(touch, navigationScheduler()).loadOneTouchPage());
    }

    /**
     * Diagnostic: navigates {@code HOME -> OneTouch} and returns a dump of the OneTouch (macros/scenes) page the panel
     * serves, if the panel has one. Read-only (only navigation keys are sent).
     *
     * @return a future yielding the page dump, or failing if not iAqualinkTouch or the page is not reached
     */
    public CompletableFuture<String> describeOneTouchPage() {
        if (!(active instanceof IaqTouchInterface touch)) {
            return CompletableFuture.failedFuture(
                    new UnsupportedOperationException("Active touchscreen interface is not an IaqTouchInterface"));
        }
        IaqTouchNavigator navigator = new IaqTouchNavigator(touch, navigationScheduler());
        return navigator.press(IaqTouchInterface.KEY_HOME, IaqTouchInterface.PAGE_HOME).thenCompose(
                ignored -> navigator.pressForAny(IaqTouchInterface.KEY_ONETOUCH, IaqTouchInterface.PAGE_ONETOUCH))
                .thenApply(ignored -> touch.describeCompletedPage());
    }

    /**
     * Runs {@code operation} on the single {@link #navigationExecutor} thread so it executes strictly after every
     * previously queued navigation has finished, preventing overlapping page navigation on the panel. The executor
     * thread blocks on the navigation's completion with a hard {@link #NAVIGATION_TIMEOUT} backstop: a navigation whose
     * internal page-waits never resolve is abandoned (its future completed exceptionally) rather than wedging the queue
     * for every later navigation.
     *
     * @param operation supplies the navigation future to run when its turn comes
     * @return a future completing when the operation finishes, times out or is rejected
     */
    private CompletableFuture<@Nullable Void> serializeNavigation(
            Supplier<CompletableFuture<@Nullable Void>> operation) {
        CompletableFuture<@Nullable Void> result = new CompletableFuture<>();
        try {
            navigationExecutor().execute(() -> {
                try {
                    operation.get().get(NAVIGATION_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                    result.complete(null);
                } catch (java.util.concurrent.ExecutionException executionError) {
                    Throwable cause = executionError.getCause();
                    result.completeExceptionally(cause != null ? cause : executionError);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    result.completeExceptionally(interrupted);
                } catch (RuntimeException | java.util.concurrent.TimeoutException error) {
                    result.completeExceptionally(error);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException rejected) {
            result.completeExceptionally(rejected);
        }
        return result;
    }

    private synchronized ExecutorService navigationExecutor() {
        ExecutorService current = navigationExecutor;
        if (current == null) {
            current = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "aqualinkrs-iaqt-nav-queue");
                thread.setDaemon(true);
                return thread;
            });
            navigationExecutor = current;
        }
        return current;
    }

    private synchronized ScheduledExecutorService navigationScheduler() {
        ScheduledExecutorService current = navigationScheduler;
        if (current == null) {
            current = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "aqualinkrs-iaqt-nav");
                thread.setDaemon(true);
                return thread;
            });
            navigationScheduler = current;
        }
        return current;
    }

    private CompletableFuture<@Nullable Void> runKeypad(MenuSequence<@Nullable Void> sequence) {
        if (settings.activeInterface() != InterfaceKind.KEYPAD) {
            return failed("Value programming is only implemented for the KEYPAD interface (active is "
                    + settings.activeInterface() + ")");
        }
        return sequenceRunner.submit(sequence).thenApply(ignored -> null);
    }

    private static CompletableFuture<@Nullable Void> failed(String message) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException(message));
    }

    @Override
    public void close() {
        closed = true;
        BusEngine busEngine = engine;
        if (busEngine != null) {
            busEngine.stop();
        }
        sequenceRunner.close();
        KeypadPowerSwitch powerSwitch = keypadPowerSwitch;
        if (powerSwitch != null) {
            powerSwitch.close();
        }
        ExecutorService navQueue = navigationExecutor;
        if (navQueue != null) {
            navQueue.shutdownNow();
        }
        ScheduledExecutorService navScheduler = navigationScheduler;
        if (navScheduler != null) {
            navScheduler.shutdownNow();
        }
        currentLink.get().close();
        logger.debug("ClientFacade closed");
    }
}
