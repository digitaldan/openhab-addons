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
package org.openhab.binding.aqualinkrs.internal;

import static org.openhab.binding.aqualinkrs.internal.AqualinkRSBindingConstants.*;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import javax.measure.quantity.Temperature;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.ClientFacade;
import org.openhab.binding.aqualinkrs.internal.client.ClientSettings;
import org.openhab.binding.aqualinkrs.internal.client.DefaultPoolController;
import org.openhab.binding.aqualinkrs.internal.client.PoolController;
import org.openhab.binding.aqualinkrs.internal.client.command.Commands;
import org.openhab.binding.aqualinkrs.internal.client.command.PanelCommand;
import org.openhab.binding.aqualinkrs.internal.client.device.AuxiliaryCircuit;
import org.openhab.binding.aqualinkrs.internal.client.device.ChemistryMonitor;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.device.ColorLight;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.device.FilterPump;
import org.openhab.binding.aqualinkrs.internal.client.device.Heater;
import org.openhab.binding.aqualinkrs.internal.client.device.JandyHeaterUnit;
import org.openhab.binding.aqualinkrs.internal.client.device.SolarHeater;
import org.openhab.binding.aqualinkrs.internal.client.device.SpaCircuit;
import org.openhab.binding.aqualinkrs.internal.client.device.VariableSpeedPump;
import org.openhab.binding.aqualinkrs.internal.client.device.VirtualButton;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.TemperatureSettable;
import org.openhab.binding.aqualinkrs.internal.client.equipment.DeviceReadFlag;
import org.openhab.binding.aqualinkrs.internal.client.event.ConnectionPhase;
import org.openhab.binding.aqualinkrs.internal.client.event.ConnectionStateChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.DeviceStateChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelEvent;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelMessage;
import org.openhab.binding.aqualinkrs.internal.client.event.SystemStatusChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.ThermalChanged;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.sensor.SystemStatus;
import org.openhab.binding.aqualinkrs.internal.client.sensor.Thermal;
import org.openhab.binding.aqualinkrs.internal.client.transport.LinkSettings;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.binding.aqualinkrs.internal.transport.AqualinkLinkFactory;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link AqualinkRSPanelHandler} is the bridge handler for an Aqualink RS pool/spa panel. It opens the RS485 link
 * (serial or serial-over-tcp), drives a {@link PoolController}, maps panel events onto channel states and translates
 * channel commands into high-level {@link Commands}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class AqualinkRSPanelHandler extends BaseBridgeHandler {

    private static final Duration CONNECT_RETRY = Duration.ofSeconds(30);
    private static final Pattern KEYPAD_AUX_ID = Pattern.compile("Aux([1-7])");
    private static final Pattern BUS_PUMP_ID = Pattern.compile("pump([1-4])");

    private final Logger logger = LoggerFactory.getLogger(AqualinkRSPanelHandler.class);

    private final SerialPortManager serialPortManager;
    private final Duration connectRetry;

    private static final String ORDER_SEPARATOR = "|";
    /** The control interface the stored order belongs to. Each interface names the devices differently. */
    private static final String ORDER_INTERFACE_PROPERTY = "orderInterface";
    /** Thing properties that keep the slot order of the numbered channel groups across restarts. */
    private static final Map<DeviceKind, String> ORDER_PROPERTIES = Map.of(DeviceKind.AUXILIARY, "auxOrder",
            DeviceKind.VARIABLE_SPEED_PUMP, "pumpOrder", DeviceKind.COLOR_LIGHT, "lightOrder",
            DeviceKind.VIRTUAL_BUTTON, "sceneOrder");

    /** Guards the connection fields, so a connect that finishes after dispose is discarded. */
    private final Object connectionLock = new Object();
    private int connectionId;
    private @Nullable ScheduledFuture<?> connectJob;
    private volatile @Nullable PoolController controller;
    private volatile @Nullable ClientFacade facade;

    private volatile TemperatureUnit panelUnit = TemperatureUnit.FAHRENHEIT;
    /** The last chlorinator output above zero, restored when it is switched on. Zero if not known. */
    private volatile int lastChlorinatorOutput;

    /**
     * Devices of each numbered kind in the order they were first seen. Entries are never removed, so a device keeps its
     * channel group. Guarded by itself.
     */
    private final Map<DeviceKind, List<DeviceId>> deviceOrder = new EnumMap<>(DeviceKind.class);

    /** Devices whose names have been applied to the channel labels. */
    private final Set<DeviceId> labeledDeviceIds = ConcurrentHashMap.newKeySet();

    public AqualinkRSPanelHandler(Bridge bridge, SerialPortManager serialPortManager) {
        this(bridge, serialPortManager, CONNECT_RETRY);
    }

    AqualinkRSPanelHandler(Bridge bridge, SerialPortManager serialPortManager, Duration connectRetry) {
        super(bridge);
        this.serialPortManager = serialPortManager;
        this.connectRetry = connectRetry;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------------------------

    @Override
    public void initialize() {
        AqualinkRSPanelConfiguration config = getConfigAs(AqualinkRSPanelConfiguration.class);
        String connection = config.connection.trim();
        if (connection.isBlank()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "Connection must be set");
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);
        loadDeviceOrder(interfaceKind(config.controlInterface));
        labeledDeviceIds.clear();

        synchronized (connectionLock) {
            int id = ++connectionId;
            connectJob = scheduler.schedule(() -> connect(config, connection, id), 0, TimeUnit.SECONDS);
        }
    }

    private void connect(AqualinkRSPanelConfiguration config, String connection, int id) {
        try {
            InterfaceKind interfaceKind = interfaceKind(config.controlInterface);
            EnumSet<DeviceReadFlag> readFlags = readFlags(config);
            TemperatureUnit unit = "C".equalsIgnoreCase(config.tempUnit) ? TemperatureUnit.CELSIUS
                    : TemperatureUnit.FAHRENHEIT;
            panelUnit = unit;

            ClientSettings settings = new ClientSettings(interfaceKind, readFlags, unit,
                    Duration.ofMillis(Math.max(0, config.frameDelay)), ClientSettings.DEFAULT_RECONNECT_BACKOFF,
                    emulatedAddress(interfaceKind, config.deviceId), config.enableIaqualink);

            AqualinkLinkFactory factory = new AqualinkLinkFactory(serialPortManager, getThing().getUID().toString());
            LinkSettings base = LinkSettings.defaults(connection);
            LinkSettings linkSettings = new LinkSettings(base.uri(), base.baud(), base.dataBits(), base.parity(),
                    base.stopBits(), base.readTimeout(), settings.frameDelay());
            Rs485Link openedLink = factory.open(linkSettings);

            // Auto-reconnect: the facade reopens the link via the factory after a link blip (e.g. a ser2net restart);
            // the BusEngine owns the backoff loop and drives the connection-state events, so the handler never tears
            // down and recreates the client on a transient error.
            ClientFacade clientFacade = new ClientFacade(openedLink, settings, () -> factory.open(linkSettings));
            DefaultPoolController poolController = new DefaultPoolController(clientFacade);
            poolController.addListener(event -> {
                if (poolController.equals(controller)) {
                    onEvent(event);
                }
            });
            synchronized (connectionLock) {
                if (id != connectionId) {
                    poolController.close();
                    return;
                }
                controller = poolController;
                facade = clientFacade;
                poolController.start();
            }

            // Connection state is reflected via ConnectionStateChanged events; remain UNKNOWN until the panel responds.
            logger.debug("Aqualink RS panel '{}' started on '{}' (interface {})", getThing().getUID(), connection,
                    interfaceKind);
        } catch (IOException e) {
            synchronized (connectionLock) {
                if (id != connectionId) {
                    return;
                }
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                connectJob = scheduler.schedule(() -> connect(config, connection, id), connectRetry.toMillis(),
                        TimeUnit.MILLISECONDS);
            }
        } catch (RuntimeException e) {
            logger.warn("Failed to start Aqualink RS panel '{}'", getThing().getUID(), e);
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
    }

    @Override
    public void dispose() {
        PoolController poolController;
        synchronized (connectionLock) {
            connectionId++;
            ScheduledFuture<?> job = connectJob;
            connectJob = null;
            if (job != null) {
                job.cancel(false);
            }
            poolController = controller;
            controller = null;
            facade = null;
        }
        if (poolController != null) {
            try {
                poolController.close();
            } catch (RuntimeException e) {
                logger.debug("Error closing controller", e);
            }
        }
    }

    private static InterfaceKind interfaceKind(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "allbutton" -> InterfaceKind.KEYPAD;
            case "onetouch" -> InterfaceKind.THREE_BUTTON;
            case "iaqtouch" -> InterfaceKind.TOUCHSCREEN;
            case "pda" -> InterfaceKind.HANDHELD;
            // "auto" (and any unrecognised value) emulates an AllButton keypad: it is the interface the panel actively
            // polls (so commands actually actuate) and whose STATUS LED bytes give circuit on/off passively, mirroring
            // AqualinkD's device_id=0x0a default. A touchscreen eavesdropper is added alongside (see ClientFacade) for
            // the richer iAqualink status a gateway elicits.
            default -> InterfaceKind.KEYPAD;
        };
    }

    /**
     * The default single bus address a touchscreen (iAqualinkTouch) emulation binds to when {@code deviceId} is unset.
     * A real AqualinkTouch panel is commonly at 0x33, so the binding takes an otherwise-unused slot in the 0x30-0x33
     * range; users can override {@code deviceId} if 0x31 is already taken.
     */
    private static final int DEFAULT_TOUCHSCREEN_ADDRESS = 0x31;

    /**
     * The default single bus address an AllButton keypad emulation binds to when {@code deviceId} is unset. Matches
     * AqualinkD's {@code device_id=0x0a} - an otherwise-unused AllButton slot (0x08-0x0b) the panel polls, so we never
     * collide with a physical keypad commonly at 0x08. Users can override {@code deviceId} if 0x0a is taken.
     */
    private static final int DEFAULT_KEYPAD_ADDRESS = 0x0a;

    /**
     * Resolves the bus address to emulate. An explicit {@code deviceId} (hex like {@code 0x31} or {@code 31}) always
     * wins. When unset, the touchscreen defaults to {@link #DEFAULT_TOUCHSCREEN_ADDRESS} and the keypad to
     * {@link #DEFAULT_KEYPAD_ADDRESS} (each must bind a single unused slot the panel polls), while the remaining
     * interfaces emulate their whole address range ({@link ClientSettings#AUTO_ADDRESS}).
     */
    private static int emulatedAddress(InterfaceKind interfaceKind, String deviceId) {
        Optional<Integer> explicit = parseHexAddress(deviceId);
        if (explicit.isPresent()) {
            return explicit.get();
        }
        return switch (interfaceKind) {
            case TOUCHSCREEN -> DEFAULT_TOUCHSCREEN_ADDRESS;
            case KEYPAD -> DEFAULT_KEYPAD_ADDRESS;
            default -> ClientSettings.AUTO_ADDRESS;
        };
    }

    /**
     * Parses an optional {@code deviceId} config (hex like {@code 0x31} or {@code 31}), returning empty when blank or
     * unparseable.
     */
    private static Optional<Integer> parseHexAddress(String deviceId) {
        String value = deviceId.trim();
        if (value.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional
                    .of(value.toLowerCase(Locale.ROOT).startsWith("0x") ? Integer.parseInt(value.substring(2), 16)
                            : Integer.parseInt(value, 16));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static EnumSet<DeviceReadFlag> readFlags(AqualinkRSPanelConfiguration config) {
        EnumSet<DeviceReadFlag> flags = EnumSet.noneOf(DeviceReadFlag.class);
        if (config.readChlorinator) {
            flags.add(DeviceReadFlag.CHLORINATOR);
        }
        if (config.readPumps) {
            flags.add(DeviceReadFlag.JANDY_PUMP);
            flags.add(DeviceReadFlag.PENTAIR_PUMP);
        }
        if (config.readHeaters) {
            flags.add(DeviceReadFlag.JXI_HEATER);
            flags.add(DeviceReadFlag.LX_HEATER);
            flags.add(DeviceReadFlag.HEAT_PUMP);
        }
        if (config.readChemistry) {
            flags.add(DeviceReadFlag.CHEM_FEEDER);
            flags.add(DeviceReadFlag.CHEM_ANALYZER);
        }
        if (config.readLights) {
            flags.add(DeviceReadFlag.INFINITE_LIGHT);
        }
        return flags;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Event -> channel mapping
    // ---------------------------------------------------------------------------------------------------------------

    private void onEvent(PanelEvent event) {
        try {
            if (event instanceof ConnectionStateChanged connection) {
                updateConnection(connection.phase());
            } else if (event instanceof DeviceStateChanged deviceChanged) {
                updateDevice(deviceChanged.snapshot());
                // A newly-seen device can shift the indexed-group assignments (aux/pump/light/scene), so refresh the
                // dynamic channel labels (e.g. "Auxiliary 3" -> "Booster Pump") whenever a device first appears.
                if (labeledDeviceIds.add(deviceChanged.deviceId())) {
                    refreshDynamicChannelLabels();
                    republishIndexedDevices();
                }
            } else if (event instanceof ThermalChanged thermalChanged) {
                updateThermal(thermalChanged.thermal());
            } else if (event instanceof SystemStatusChanged statusChanged) {
                updateSystemStatus(statusChanged.status());
            } else if (event instanceof PanelMessage message) {
                updateState(channel(GROUP_SYSTEM, CHANNEL_LAST_MESSAGE), new StringType(message.text()));
            }
        } catch (RuntimeException e) {
            logger.debug("Error handling event {}", event, e);
        }
    }

    /**
     * Maps a client {@link ConnectionPhase} onto the bridge {@link ThingStatus}: CONNECTING stays UNKNOWN (the link is
     * up but the panel has not answered yet), CONNECTED is ONLINE, and ERROR/DISCONNECTED are OFFLINE with a
     * communication-error detail. The {@code connection} channel reports the phase name verbatim. Because the
     * {@link org.openhab.binding.aqualinkrs.internal.client.BusEngine} reconnects on its own, a transient blip drives
     * the Thing UNKNOWN/OFFLINE and back ONLINE without recreating the client.
     */
    private void updateConnection(ConnectionPhase phase) {
        switch (phase) {
            case CONNECTING -> updateStatus(ThingStatus.UNKNOWN);
            case CONNECTED -> updateStatus(ThingStatus.ONLINE);
            case ERROR -> updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, "Panel link error");
            case DISCONNECTED ->
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, "Panel disconnected");
        }
        updateState(channel(GROUP_SYSTEM, CHANNEL_CONNECTION), new StringType(phase.name()));
    }

    private void updateThermal(Thermal thermal) {
        updateTemperature(channel(GROUP_POOL, CHANNEL_TEMPERATURE), thermal.poolTemp());
        updateTemperature(channel(GROUP_SPA, CHANNEL_TEMPERATURE), thermal.spaTemp());
        updateTemperature(channel(GROUP_TEMPS, CHANNEL_AIR), thermal.airTemp());
        updateTemperature(channel(GROUP_TEMPS, CHANNEL_FREEZE_SETPOINT), thermal.freezeSetpoint());
    }

    private void updateSystemStatus(SystemStatus status) {
        updateState(channel(GROUP_SYSTEM, CHANNEL_SERVICE_MODE), OnOffType.from(status.serviceMode()));
        updateState(channel(GROUP_SYSTEM, CHANNEL_BATTERY), new StringType(status.batteryLow() ? "LOW" : "OK"));
        updateState(channel(GROUP_SYSTEM, CHANNEL_LAST_MESSAGE), new StringType(status.lastMessage()));
        updateState(channel(GROUP_SYSTEM, CHANNEL_PANEL_MODEL), new StringType(status.panelModel()));
    }

    private void updateDevice(Device device) {
        String group = groupForDevice(device);
        if (group.isEmpty()) {
            logger.trace("No channel group for device {} ({})", device.id().value(), device.kind());
            return;
        }
        switch (device) {
            case FilterPump pump -> updatePower(group, pump);
            case SpaCircuit spa -> updatePower(group, spa);
            case AuxiliaryCircuit aux -> updatePower(group, aux);
            case VirtualButton scene -> updatePower(group, scene);
            case Heater heater -> updateHeater(heater);
            case SolarHeater solar -> updateState(channel(GROUP_HEATERS, CHANNEL_SOLAR_HEATER),
                    OnOffType.from(solar.power() == PowerState.ON));
            case JandyHeaterUnit unit ->
                updateState(channel(GROUP_HEATERS, CHANNEL_ERROR), new StringType(unit.fault().name()));
            case Chlorinator swg -> updateChlorinator(swg);
            case VariableSpeedPump vsp -> updatePump(group, vsp);
            case ColorLight light -> updateLight(group, light);
            case ChemistryMonitor chem -> updateChemistry(chem);
            default -> logger.trace("Unhandled device kind {} for {}", device.kind(), device.id().value());
        }
    }

    private void updatePower(String group, Switchable device) {
        updateState(channel(group, CHANNEL_POWER), OnOffType.from(device.power() == PowerState.ON));
    }

    private void updateHeater(Heater heater) {
        OnOffType power = OnOffType.from(heater.power() == PowerState.ON);
        switch (heater.kind()) {
            case POOL_HEATER -> {
                updateState(channel(GROUP_HEATERS, CHANNEL_POOL_HEATER), power);
                updateTemperature(channel(GROUP_POOL, CHANNEL_SETPOINT), heater.setpoint().target());
            }
            case SPA_HEATER -> {
                updateState(channel(GROUP_HEATERS, CHANNEL_SPA_HEATER), power);
                updateTemperature(channel(GROUP_SPA, CHANNEL_SETPOINT), heater.setpoint().target());
            }
            default -> {
            }
        }
    }

    private void updateChlorinator(Chlorinator swg) {
        if (swg.output().value() > 0 && !swg.boostActive()) {
            lastChlorinatorOutput = swg.output().value();
        }
        updateState(channel(GROUP_SWG, CHANNEL_ENABLED), OnOffType.from(swg.output().value() > 0));
        updateState(channel(GROUP_SWG, CHANNEL_PERCENT), new PercentType(swg.output().value()));
        updateState(channel(GROUP_SWG, CHANNEL_SALT),
                new QuantityType<>(swg.salinity().ppm(), Units.PARTS_PER_MILLION));
        updateState(channel(GROUP_SWG, CHANNEL_STATUS), new StringType(swg.status().name()));
        updateState(channel(GROUP_SWG, CHANNEL_BOOST), OnOffType.from(swg.boostActive()));
    }

    private void updatePump(String group, VariableSpeedPump pump) {
        // UNDEF clears readings left by another pump that had this slot before.
        ChannelUID rpmChannel = channel(group, CHANNEL_RPM);
        pump.rpm().ifPresentOrElse(rpm -> updateState(rpmChannel, new DecimalType(rpm.value())),
                () -> updateState(rpmChannel, UnDefType.UNDEF));
        ChannelUID gpmChannel = channel(group, CHANNEL_GPM);
        pump.gpm().ifPresentOrElse(gpm -> updateState(gpmChannel, new DecimalType(gpm.value())),
                () -> updateState(gpmChannel, UnDefType.UNDEF));
        ChannelUID wattsChannel = channel(group, CHANNEL_WATTS);
        pump.watts().ifPresentOrElse(watts -> updateState(wattsChannel, new QuantityType<>(watts.value(), Units.WATT)),
                () -> updateState(wattsChannel, UnDefType.UNDEF));
        updateState(channel(group, CHANNEL_STATUS), new StringType(pump.status().name()));
    }

    private void updateLight(String group, ColorLight light) {
        updateState(channel(group, CHANNEL_POWER), OnOffType.from(light.power() == PowerState.ON));
        light.currentMode()
                .ifPresent(mode -> updateState(channel(group, CHANNEL_MODE), new StringType(mode.displayName())));
    }

    private void updateChemistry(ChemistryMonitor chem) {
        chem.ph().ifPresent(ph -> updateState(channel(GROUP_CHEM, CHANNEL_PH), new DecimalType(ph.value())));
        chem.orp().ifPresent(orp -> updateState(channel(GROUP_CHEM, CHANNEL_ORP), new DecimalType(orp.millivolts())));
    }

    private void updateTemperature(ChannelUID channelUID,
            org.openhab.binding.aqualinkrs.internal.client.value.Temperature temperature) {
        if (!temperature.isKnown()) {
            // The panel reports no reading for this body (e.g. water temp while no body is circulating - the home line
            // shows "--"). Publish UNDEF rather than leaving a stale value, so the channel reflects "currently
            // unknown".
            updateState(channelUID, UnDefType.UNDEF);
            return;
        }
        javax.measure.Unit<Temperature> ohUnit = temperature.unit() == TemperatureUnit.CELSIUS ? SIUnits.CELSIUS
                : ImperialUnits.FAHRENHEIT;
        updateState(channelUID, new QuantityType<>(temperature.value(), ohUnit));
    }

    private ChannelUID channel(String group, String channelId) {
        return new ChannelUID(getThing().getUID(), group, channelId);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Command handling
    // ---------------------------------------------------------------------------------------------------------------

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            // The model is event-driven; nothing to actively poll.
            return;
        }
        PoolController poolController = this.controller;
        if (poolController == null) {
            return;
        }
        String group = channelUID.getGroupId();
        String id = channelUID.getIdWithoutGroup();
        if (group == null) {
            return;
        }
        try {
            handleGroupCommand(poolController, group, id, command);
        } catch (RuntimeException e) {
            logger.debug("Error handling command {} on {}", command, channelUID, e);
        }
    }

    private void handleGroupCommand(PoolController pc, String group, String id, Command command) {
        if (GROUP_SYSTEM.equals(group) && CHANNEL_SYNC_TIME.equals(id) && command == OnOffType.ON) {
            submit(pc, Commands.syncClock(Instant.now()));
            return;
        }
        if (GROUP_POOL.equals(group)) {
            if (CHANNEL_POWER.equals(id)) {
                pc.filterPump().ifPresent(p -> switchDevice(pc, p, command));
            } else if (CHANNEL_SETPOINT.equals(id)) {
                pc.poolHeater().ifPresent(h -> setpoint(pc, h, command));
            }
            return;
        }
        if (GROUP_SPA.equals(group)) {
            if (CHANNEL_POWER.equals(id)) {
                pc.spa().ifPresent(s -> switchDevice(pc, s, command));
            } else if (CHANNEL_SETPOINT.equals(id)) {
                pc.spaHeater().ifPresent(h -> setpoint(pc, h, command));
            }
            return;
        }
        if (GROUP_HEATERS.equals(group)) {
            if (CHANNEL_POOL_HEATER.equals(id)) {
                pc.poolHeater().ifPresent(h -> switchDevice(pc, h, command));
            } else if (CHANNEL_SPA_HEATER.equals(id)) {
                pc.spaHeater().ifPresent(h -> switchDevice(pc, h, command));
            }
            return;
        }
        if (GROUP_SWG.equals(group)) {
            pc.chlorinator().ifPresent(swg -> handleChlorinatorCommand(pc, swg, id, command));
            return;
        }
        if (group.startsWith(GROUP_AUX_PREFIX)) {
            if (CHANNEL_POWER.equals(id)) {
                findByGroup(pc, DeviceKind.AUXILIARY, AuxiliaryCircuit.class, group)
                        .ifPresent(aux -> switchDevice(pc, aux, command));
            }
            return;
        }
        if (group.startsWith(GROUP_LIGHT_PREFIX)) {
            findByGroup(pc, DeviceKind.COLOR_LIGHT, ColorLight.class, group).ifPresent(light -> {
                if (CHANNEL_POWER.equals(id)) {
                    switchDevice(pc, light, command);
                } else if (CHANNEL_MODE.equals(id) && command instanceof StringType mode) {
                    // Resolve the mode name against the family configured on this light's channel (the bus cannot
                    // report it); falls back to the light's guessed family when none is configured.
                    submitFor(pc, light,
                            configuredLightFamily(group, id)
                                    .map(family -> Commands.color(light, family, mode.toString()))
                                    .orElseGet(() -> Commands.color(light, mode.toString())));
                }
            });
            return;
        }
        if (group.startsWith(GROUP_SCENE_PREFIX)) {
            // Switching a scene on runs its OneTouch macro (the domain lowers a virtual button's power command to a
            // macro run on the OneTouch page). Refresh scene state afterwards since the panel does not push it.
            findByGroup(pc, DeviceKind.VIRTUAL_BUTTON, VirtualButton.class, group).ifPresent(scene -> {
                if (CHANNEL_POWER.equals(id)) {
                    switchDevice(pc, scene, command);
                    scheduleSceneRefresh();
                }
            });
        }
    }

    private void handleChlorinatorCommand(PoolController pc, Chlorinator swg, String id, Command command) {
        if (CHANNEL_BOOST.equals(id)) {
            if (command instanceof OnOffType onOff) {
                submitFor(pc, swg, Commands.boost(swg, onOff == OnOffType.ON));
            }
        } else if (CHANNEL_PERCENT.equals(id) && command instanceof PercentType percent) {
            submitFor(pc, swg, Commands.chlorinate(swg, percent.intValue()));
        } else if ((CHANNEL_PERCENT.equals(id) || CHANNEL_ENABLED.equals(id)) && command instanceof OnOffType onOff) {
            int output = onOff == OnOffType.ON ? lastChlorinatorOutput : 0;
            if (onOff == OnOffType.ON && output == 0) {
                logger.debug("No earlier chlorinator output to restore, set {} first", CHANNEL_PERCENT);
                updateChlorinator(swg);
                return;
            }
            submitFor(pc, swg, Commands.chlorinate(swg, output));
        }
    }

    private CompletableFuture<?> submit(PoolController pc, PanelCommand<?> command) {
        return pc.submit(command).whenComplete((result, error) -> {
            if (error != null) {
                Throwable cause = error.getCause();
                logger.warn("Pool panel command failed: {}", (cause != null ? cause : error).getMessage());
            }
        });
    }

    /** Submits a command, then publishes the real state because openHAB already predicted the requested one. */
    private void submitFor(PoolController pc, Device device, PanelCommand<?> command) {
        submit(pc, command).whenComplete(
                (result, error) -> pc.findDevice(Device.class, device.id()).ifPresent(this::updateDevice));
    }

    private void switchDevice(PoolController pc, Switchable device, Command command) {
        if (command instanceof OnOffType onOff) {
            submitFor(pc, device, onOff == OnOffType.ON ? Commands.turnOn(device) : Commands.turnOff(device));
        }
    }

    private void setpoint(PoolController pc, TemperatureSettable device, Command command) {
        double degrees;
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> converted = quantity
                    .toUnit(panelUnit == TemperatureUnit.CELSIUS ? SIUnits.CELSIUS : ImperialUnits.FAHRENHEIT);
            if (converted == null) {
                return;
            }
            degrees = converted.doubleValue();
        } else if (command instanceof DecimalType decimal) {
            degrees = decimal.doubleValue();
        } else {
            return;
        }
        submitFor(pc, device, Commands.setpoint(device,
                new org.openhab.binding.aqualinkrs.internal.client.value.Temperature(degrees, panelUnit)));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Device -> channel-group mapping
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Maps a device to its channel-group id. Singleton kinds (filter pump, spa, heaters, chlorinator, chemistry) map to
     * fixed groups. Auxiliaries, pumps, lights and scenes keep the slot they were first given in
     * {@code aux1..aux7}/{@code auxB1..auxB8}, {@code pump1..pump4} and {@code light1..light4}.
     *
     * @param device the device to map
     * @return the channel-group id, or the empty string if the device has no group.
     */
    private String groupForDevice(Device device) {
        return switch (device.kind()) {
            case FILTER_PUMP -> GROUP_POOL;
            case SPA -> GROUP_SPA;
            case POOL_HEATER, SPA_HEATER, SOLAR_HEATER, CHILLER, HEATER_UNIT -> GROUP_HEATERS;
            case CHLORINATOR -> GROUP_SWG;
            case CHEMISTRY_MONITOR -> GROUP_CHEM;
            case AUXILIARY, VARIABLE_SPEED_PUMP, COLOR_LIGHT, DIMMABLE_LIGHT, VIRTUAL_BUTTON -> slotGroup(device);
            default -> "";
        };
    }

    private String slotGroup(Device device) {
        DeviceKind kind = device.kind() == DeviceKind.DIMMABLE_LIGHT ? DeviceKind.COLOR_LIGHT : device.kind();
        List<DeviceId> order;
        boolean added;
        synchronized (deviceOrder) {
            List<DeviceId> known = deviceOrder.computeIfAbsent(kind, k -> new ArrayList<>());
            added = !known.contains(device.id());
            if (added) {
                known.add(device.id());
            }
            order = List.copyOf(known);
        }
        if (added) {
            updateProperty(Objects.requireNonNull(ORDER_PROPERTIES.get(kind)),
                    order.stream().map(DeviceId::value).collect(Collectors.joining(ORDER_SEPARATOR)));
        }
        return groupFromOrder(kind, order, device.id());
    }

    private void loadDeviceOrder(InterfaceKind interfaceKind) {
        Map<String, String> properties = getThing().getProperties();
        if (!interfaceKind.name().equals(properties.get(ORDER_INTERFACE_PROPERTY))) {
            synchronized (deviceOrder) {
                deviceOrder.clear();
            }
            ORDER_PROPERTIES.values().forEach(property -> updateProperty(property, null));
            updateProperty(ORDER_INTERFACE_PROPERTY, interfaceKind.name());
            return;
        }
        synchronized (deviceOrder) {
            deviceOrder.clear();
            ORDER_PROPERTIES.forEach((kind, property) -> {
                String saved = properties.get(property);
                if (saved != null && !saved.isBlank()) {
                    deviceOrder.put(kind, Arrays.stream(saved.split(Pattern.quote(ORDER_SEPARATOR))).map(DeviceId::new)
                            .collect(Collectors.toCollection(ArrayList::new)));
                }
            });
        }
    }

    static String groupFromOrder(DeviceKind kind, List<DeviceId> order, DeviceId id) {
        return switch (kind) {
            case AUXILIARY -> auxGroupFromOrder(order, id);
            case VARIABLE_SPEED_PUMP -> pumpGroupFromOrder(order, id);
            case COLOR_LIGHT -> indexedGroup(GROUP_LIGHT_PREFIX, LIGHT_COUNT, order, id);
            case VIRTUAL_BUTTON -> indexedGroup(GROUP_SCENE_PREFIX, SCENE_COUNT, order, id);
            default -> "";
        };
    }

    static String auxGroupFromOrder(List<DeviceId> ordered, DeviceId id) {
        int index = slotIndex(KEYPAD_AUX_ID, ordered, id);
        if (index < 0) {
            return "";
        }
        if (index < AUX_COUNT) {
            return GROUP_AUX_PREFIX + (index + 1);
        }
        int bIndex = index - AUX_COUNT;
        if (bIndex < AUXB_COUNT) {
            return GROUP_AUXB_PREFIX + (bIndex + 1);
        }
        return "";
    }

    static String pumpGroupFromOrder(List<DeviceId> ordered, DeviceId id) {
        int index = slotIndex(BUS_PUMP_ID, ordered, id);
        return index < 0 || index >= PUMP_COUNT ? "" : GROUP_PUMP_PREFIX + (index + 1);
    }

    /**
     * Finds the slot for a device. Ids that carry their own number keep it, anything else takes the remaining slots in
     * order.
     *
     * @return the zero-based slot, or -1 if the device is not in the list
     */
    private static int slotIndex(Pattern numberedId, List<DeviceId> ordered, DeviceId id) {
        int number = slotNumber(numberedId, id);
        if (number > 0) {
            return number - 1;
        }
        int position = ordered.stream().filter(other -> slotNumber(numberedId, other) == 0).toList().indexOf(id);
        if (position < 0) {
            return -1;
        }
        Set<Integer> taken = ordered.stream().map(other -> slotNumber(numberedId, other) - 1)
                .collect(Collectors.toSet());
        return IntStream.iterate(0, i -> i + 1).filter(i -> !taken.contains(i)).skip(position).findFirst()
                .orElseThrow();
    }

    /** @return the number in an id such as {@code Aux4} or {@code pump2}, or 0 */
    private static int slotNumber(Pattern numberedId, DeviceId id) {
        Matcher matcher = numberedId.matcher(id.value());
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static String indexedGroup(String prefix, int max, List<DeviceId> ordered, DeviceId id) {
        int index = ordered.indexOf(id);
        if (index < 0 || index >= max) {
            return "";
        }
        return prefix + (index + 1);
    }

    private <T extends Device> Optional<T> findByGroup(PoolController pc, DeviceKind kind, Class<T> type,
            String group) {
        List<DeviceId> order;
        synchronized (deviceOrder) {
            order = List.copyOf(deviceOrder.getOrDefault(kind, List.of()));
        }
        Optional<T> found = pc.devicesOfType(type).stream()
                .filter(device -> group.equals(groupFromOrder(kind, order, device.id()))).findFirst();
        if (found.isEmpty()) {
            logger.debug("Ignoring command for {}, the panel has not reported it", group);
        }
        return found;
    }

    /**
     * Relabels the channels of the indexed groups (aux / pump / light / scene) to reflect the actual decoded device
     * name - so e.g. {@code aux3#power} shows as "Booster Pump" and {@code light1#mode} as "Pool Light Mode" instead of
     * the generic static labels. Channel UIDs are unchanged so existing item links are preserved; only labels update,
     * and {@link #updateThing} is called once and only if at least one label actually changed.
     */
    private void refreshDynamicChannelLabels() {
        PoolController pc = this.controller;
        if (pc == null) {
            return;
        }
        Map<String, String> nameByGroup = new HashMap<>();
        for (Device device : pc.devices()) {
            String group = groupForDevice(device);
            if (isIndexedGroup(group)) {
                nameByGroup.put(group, device.label().isBlank() ? device.name() : device.label());
            }
        }
        if (nameByGroup.isEmpty()) {
            return;
        }
        List<Channel> rebuilt = new ArrayList<>();
        boolean changed = false;
        for (Channel ch : getThing().getChannels()) {
            String group = ch.getUID().getGroupId();
            String name = group != null ? nameByGroup.get(group) : null;
            if (name != null) {
                String want = channelLabel(name, ch.getUID().getIdWithoutGroup());
                if (!want.equals(ch.getLabel())) {
                    rebuilt.add(ChannelBuilder.create(ch).withLabel(want).build());
                    changed = true;
                    continue;
                }
            }
            rebuilt.add(ch);
        }
        if (changed) {
            updateThing(editThing().withChannels(rebuilt).build());
        }
    }

    /** A new device can move others to a different slot, so publish them all again. */
    private void republishIndexedDevices() {
        PoolController pc = this.controller;
        if (pc == null) {
            return;
        }
        for (Device device : pc.devices()) {
            if (isIndexedGroup(groupForDevice(device))) {
                updateDevice(device);
            }
        }
    }

    private static boolean isIndexedGroup(String group) {
        return group.startsWith(GROUP_AUX_PREFIX) || group.startsWith(GROUP_PUMP_PREFIX)
                || group.startsWith(GROUP_LIGHT_PREFIX) || group.startsWith(GROUP_SCENE_PREFIX);
    }

    /** Builds a per-channel display label from a device name and the channel id (e.g. "Pool Light" + mode). */
    private static String channelLabel(String deviceName, String channelId) {
        return switch (channelId) {
            case CHANNEL_POWER -> deviceName;
            case CHANNEL_MODE -> deviceName + " Mode";
            case CHANNEL_RPM -> deviceName + " RPM";
            case CHANNEL_GPM -> deviceName + " GPM";
            case CHANNEL_WATTS -> deviceName + " Watts";
            case CHANNEL_STATUS -> deviceName + " Status";
            default -> deviceName + " " + channelId;
        };
    }

    /**
     * Asks the facade to refresh OneTouch scene state by visiting the OneTouch page (the panel never pushes it). Runs
     * on
     * the handler's scheduler and is best-effort - a failure (e.g. no OneTouch page on this panel) is only logged.
     */
    private void scheduleSceneRefresh() {
        ClientFacade clientFacade = this.facade;
        if (clientFacade == null) {
            return;
        }
        scheduler.execute(() -> clientFacade.refreshScenes().exceptionally(error -> {
            logger.debug("OneTouch scene refresh did not complete: {}", error.getMessage());
            return null;
        }));
    }

    /**
     * @param group the light channel group (e.g. {@code light1})
     * @param id the channel id within the group (e.g. {@code mode})
     * @return the {@link LightFamily} configured on that channel ({@code lightFamily}), if any. The RS bus does not
     *         report a color light's make, so the family is a per-light channel configuration.
     */
    private Optional<LightFamily> configuredLightFamily(String group, String id) {
        Channel channel = getThing().getChannel(new ChannelUID(getThing().getUID(), group, id));
        if (channel == null) {
            return Optional.empty();
        }
        Object configured = channel.getConfiguration().get(CONFIG_LIGHT_FAMILY);
        return LightFamily.fromConfigName(configured instanceof String s ? s : null);
    }
}
