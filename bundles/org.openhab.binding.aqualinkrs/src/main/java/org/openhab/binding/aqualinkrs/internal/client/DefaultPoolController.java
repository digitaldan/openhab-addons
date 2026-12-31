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

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.capability.CapabilityProfile;
import org.openhab.binding.aqualinkrs.internal.client.capability.CapabilityProfileFactory;
import org.openhab.binding.aqualinkrs.internal.client.capability.PanelFeature;
import org.openhab.binding.aqualinkrs.internal.client.capability.PanelModel;
import org.openhab.binding.aqualinkrs.internal.client.command.CommandOutcome;
import org.openhab.binding.aqualinkrs.internal.client.command.PanelCommand;
import org.openhab.binding.aqualinkrs.internal.client.command.exception.CapabilityNotPresentException;
import org.openhab.binding.aqualinkrs.internal.client.command.exception.CommandException;
import org.openhab.binding.aqualinkrs.internal.client.command.exception.OutOfRangeException;
import org.openhab.binding.aqualinkrs.internal.client.command.exception.UnsupportedCommandException;
import org.openhab.binding.aqualinkrs.internal.client.device.AuxiliaryCircuit;
import org.openhab.binding.aqualinkrs.internal.client.device.ChemicalFeeder;
import org.openhab.binding.aqualinkrs.internal.client.device.ChemistryMonitor;
import org.openhab.binding.aqualinkrs.internal.client.device.ChillerHeater;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.device.ColorLight;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.device.DimmableLight;
import org.openhab.binding.aqualinkrs.internal.client.device.FilterPump;
import org.openhab.binding.aqualinkrs.internal.client.device.FreezeProtection;
import org.openhab.binding.aqualinkrs.internal.client.device.Heater;
import org.openhab.binding.aqualinkrs.internal.client.device.JandyHeaterUnit;
import org.openhab.binding.aqualinkrs.internal.client.device.PoolHeater;
import org.openhab.binding.aqualinkrs.internal.client.device.SolarHeater;
import org.openhab.binding.aqualinkrs.internal.client.device.SpaCircuit;
import org.openhab.binding.aqualinkrs.internal.client.device.SpaHeater;
import org.openhab.binding.aqualinkrs.internal.client.device.VariableSpeedPump;
import org.openhab.binding.aqualinkrs.internal.client.device.VirtualButton;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Boostable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Dimmable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.OutputAdjustable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.SpeedControllable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.TemperatureSettable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Timed;
import org.openhab.binding.aqualinkrs.internal.client.event.ConnectionPhase;
import org.openhab.binding.aqualinkrs.internal.client.event.ConnectionStateChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.DeviceStateChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelEvent;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelEventListener;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelMessage;
import org.openhab.binding.aqualinkrs.internal.client.event.Registration;
import org.openhab.binding.aqualinkrs.internal.client.event.StateField;
import org.openhab.binding.aqualinkrs.internal.client.event.SystemStatusChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.ThermalChanged;
import org.openhab.binding.aqualinkrs.internal.client.sensor.SystemStatus;
import org.openhab.binding.aqualinkrs.internal.client.sensor.Thermal;
import org.openhab.binding.aqualinkrs.internal.client.spi.AdjustSetpointIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedDeviceUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.DecodedSystemUpdate;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayConnectionState;
import org.openhab.binding.aqualinkrs.internal.client.spi.GatewayIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelDescriptor;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelGateway;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.spi.RunMacroIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetBoostIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetBrightnessIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetChlorinatorOutputIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetClockIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetColorModeIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetPowerIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetSetpointIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetSpeedIntent;
import org.openhab.binding.aqualinkrs.internal.client.spi.SetTimerIntent;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.DimmerResolution;
import org.openhab.binding.aqualinkrs.internal.client.value.Gpm;
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterUnitType;
import org.openhab.binding.aqualinkrs.internal.client.value.Orp;
import org.openhab.binding.aqualinkrs.internal.client.value.Percentage;
import org.openhab.binding.aqualinkrs.internal.client.value.Ph;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpProtocol;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpType;
import org.openhab.binding.aqualinkrs.internal.client.value.Rpm;
import org.openhab.binding.aqualinkrs.internal.client.value.Salinity;
import org.openhab.binding.aqualinkrs.internal.client.value.Setpoint;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;
import org.openhab.binding.aqualinkrs.internal.client.value.Watts;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;

/**
 * Default {@link PoolController}. It is both the public aggregate root and the {@link PanelUpdateSink} the gateway
 * pushes
 * decoded updates into.
 * <p>
 * <b>Threading.</b> The gateway reader thread calls the {@code on*} sink methods; those mutate a thread-safe device map
 * and compute change sets, but never run listener code. Each event is handed off to a dedicated single-thread executor
 * so listeners always observe events in arrival order and exactly once, and the reader thread never blocks on a slow
 * consumer (which would stall the synchronous bus ack).
 * <p>
 * <b>Device lifecycle.</b> Devices are created lazily on the first {@link DecodedDeviceUpdate} that references them
 * (the
 * descriptor only sets the model/profile). Each device is an immutable snapshot; an update produces a new snapshot via
 * the device's {@code with*} methods, and a {@link DeviceStateChanged} event is emitted only when at least one
 * {@link StateField} actually changed.
 * <p>
 * <b>Commands.</b> {@link #submit(PanelCommand)} validates locally (device exists, has the required capability, the
 * panel advertises the feature, the value is in range), lowers the command to the matching {@link GatewayIntent}, and
 * dispatches it. Confirmation is best-effort: the returned future and the {@code CommandCompleted} event reflect
 * completion of the gateway dispatch.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class DefaultPoolController implements PoolController, PanelUpdateSink {

    private static final Temperature UNKNOWN_TEMP = Temperature.UNKNOWN;
    /** The target stays unknown until the panel reports it. */
    private static final Setpoint DEFAULT_SETPOINT = new Setpoint(UNKNOWN_TEMP, Temperature.fahrenheit(34),
            Temperature.fahrenheit(104));
    private static final Rpm DEFAULT_MIN_RPM = new Rpm(600);
    private static final Rpm DEFAULT_MAX_RPM = new Rpm(3450);

    private final PanelGateway gateway;
    private final CapabilityProfileFactory profileFactory;
    private final Executor eventExecutor;
    private final boolean ownsExecutor;
    private final Clock clock;

    private final ConcurrentHashMap<DeviceId, Device> devices = new ConcurrentHashMap<>();
    private final List<PanelEventListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean online = new AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicReference<ConnectionPhase> phase = new java.util.concurrent.atomic.AtomicReference<>(
            ConnectionPhase.DISCONNECTED);

    private volatile PanelModel model = unknownModel();
    private volatile CapabilityProfile profile;
    private volatile Thermal thermal = new Thermal(UNKNOWN_TEMP, UNKNOWN_TEMP, UNKNOWN_TEMP, UNKNOWN_TEMP,
            TemperatureUnit.FAHRENHEIT);
    private volatile SystemStatus systemStatus = new SystemStatus(false, false, "", Optional.empty(), "");

    /**
     * Creates a controller with sensible defaults (a fresh single-thread event executor and the system UTC clock).
     *
     * @param gateway the gateway to drive
     */
    public DefaultPoolController(PanelGateway gateway) {
        this(gateway, new CapabilityProfileFactory(), null, Clock.systemUTC());
    }

    /**
     * Creates a controller with explicit collaborators. When {@code eventExecutor} is {@code null} the controller
     * creates and owns a dedicated single-thread executor (shut down by {@link #close()}); when supplied, the caller
     * retains ownership.
     *
     * @param gateway the gateway to drive
     * @param profileFactory the factory used to build the capability profile from the discovered descriptor
     * @param eventExecutor the executor used to deliver events, or {@code null} to create an owned single-thread one
     * @param clock the clock used to timestamp events
     */
    public DefaultPoolController(PanelGateway gateway, CapabilityProfileFactory profileFactory,
            @Nullable Executor eventExecutor, Clock clock) {
        this.gateway = gateway;
        this.profileFactory = profileFactory;
        this.clock = clock;
        this.profile = profileFactory.fromDescriptor(new PanelDescriptor(model.size(), model.topology(),
                model.revision(), model.cpuRevision(), model.pdaPanel(), Set.of()));
        if (eventExecutor == null) {
            this.eventExecutor = Executors.newSingleThreadExecutor(daemonFactory());
            this.ownsExecutor = true;
        } else {
            this.eventExecutor = eventExecutor;
            this.ownsExecutor = false;
        }
    }

    private static ThreadFactory daemonFactory() {
        return runnable -> {
            Thread t = new Thread(runnable, "aqualinkrs-events");
            t.setDaemon(true);
            return t;
        };
    }

    private static PanelModel unknownModel() {
        return new PanelModel(org.openhab.binding.aqualinkrs.internal.client.capability.PanelSize.RS8,
                org.openhab.binding.aqualinkrs.internal.client.capability.EquipmentTopology.COMBO, "", "", false);
    }

    /**
     * Starts the gateway, wiring this controller in as the update sink.
     */
    public void start() {
        gateway.start(this);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // PanelUpdateSink (called on the gateway reader thread)
    // ---------------------------------------------------------------------------------------------------------------

    @Override
    public void onDescriptorDiscovered(PanelDescriptor descriptor) {
        CapabilityProfile newProfile = profileFactory.fromDescriptor(descriptor);
        this.profile = newProfile;
        this.model = newProfile.model();
    }

    @Override
    public void onDeviceUpdate(DecodedDeviceUpdate update) {
        Device existing = devices.get(update.deviceId());
        // Rebuild from the new kind if the decoded kind changed: a OneTouch scene first seen as a plain button on the
        // Devices continuation page (AUXILIARY) is reclassified as a VIRTUAL_BUTTON once the OneTouch page identifies
        // it.
        // Keeping the stale concrete type would route it to the wrong channels and ignore the corrected kind.
        Device baseline = (existing != null && existing.kind() == update.kind()) ? existing : create(update);
        Device updated = apply(baseline, update);
        Device previous = devices.put(update.deviceId(), updated);

        // For a first sighting, diff against the freshly-created baseline so only the fields the update actually
        // populated are reported (rather than every field of a default snapshot). Always emit for a new device so
        // consumers learn it exists.
        boolean firstSighting = previous == null;
        Set<StateField> changed = diff(baseline, updated);
        if (firstSighting || !changed.isEmpty()) {
            emit(new DeviceStateChanged(now(), update.deviceId(), updated, changed));
        }
    }

    @Override
    public void onSystemUpdate(DecodedSystemUpdate update) {
        Thermal oldThermal = thermal;
        Thermal newThermal = mergeThermal(oldThermal, update);
        if (!newThermal.equals(oldThermal)) {
            thermal = newThermal;
            emit(new ThermalChanged(now(), newThermal));
        }

        SystemStatus oldStatus = systemStatus;
        SystemStatus newStatus = mergeStatus(oldStatus, update);
        if (!newStatus.equals(oldStatus)) {
            systemStatus = newStatus;
            emit(new SystemStatusChanged(now(), newStatus));
        }

        update.lastMessage().ifPresent(text -> emit(new PanelMessage(now(), text, false)));
    }

    @Override
    public void onConnectionState(GatewayConnectionState state) {
        ConnectionPhase newPhase = phaseOf(state);
        online.set(newPhase == ConnectionPhase.CONNECTED);
        ConnectionPhase previous = phase.getAndSet(newPhase);
        if (previous != newPhase) {
            emit(new ConnectionStateChanged(now(), newPhase));
        }
    }

    private static ConnectionPhase phaseOf(GatewayConnectionState state) {
        return switch (state) {
            case CONNECTING -> ConnectionPhase.CONNECTING;
            case CONNECTED -> ConnectionPhase.CONNECTED;
            case ERROR -> ConnectionPhase.ERROR;
            case DISCONNECTED -> ConnectionPhase.DISCONNECTED;
        };
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Device creation + update application
    // ---------------------------------------------------------------------------------------------------------------

    private Device create(DecodedDeviceUpdate update) {
        DeviceId id = update.deviceId();
        String name = id.value();
        String label = update.label().isPresent() ? update.label().get() : name;
        return switch (update.kind()) {
            case FILTER_PUMP -> FilterPump.initial(id, name, label);
            case SPA -> SpaCircuit.initial(id, name, label);
            case AUXILIARY -> AuxiliaryCircuit.initial(id, name, label);
            case POOL_HEATER -> PoolHeater.initial(id, name, label, DEFAULT_SETPOINT);
            case SPA_HEATER -> SpaHeater.initial(id, name, label, DEFAULT_SETPOINT);
            case CHILLER -> ChillerHeater.initial(id, name, label, DEFAULT_SETPOINT);
            case SOLAR_HEATER -> SolarHeater.initial(id, name, label);
            case FREEZE_PROTECTION -> FreezeProtection.initial(id, name, label, DEFAULT_SETPOINT);
            case VARIABLE_SPEED_PUMP -> VariableSpeedPump.initial(id, name, label, PumpType.UNKNOWN, PumpProtocol.JANDY,
                    DEFAULT_MIN_RPM, DEFAULT_MAX_RPM);
            case CHLORINATOR -> Chlorinator.initial(id, name, label);
            case HEATER_UNIT -> JandyHeaterUnit.initial(id, name, label, HeaterUnitType.JXI);
            case CHEMISTRY_MONITOR -> ChemistryMonitor.initial(id, name, label);
            case CHEMICAL_FEEDER -> ChemicalFeeder.initial(id, name, label);
            case COLOR_LIGHT -> ColorLight.initial(id, name, label, LightFamily.JANDY_COLOR);
            case DIMMABLE_LIGHT -> DimmableLight.initial(id, name, label, DimmerResolution.CONTINUOUS);
            case VIRTUAL_BUTTON -> VirtualButton.initial(id, name, label);
        };
    }

    private Device apply(Device device, DecodedDeviceUpdate u) {
        Device d = device;
        if (d instanceof FilterPump p) {
            if (u.indicator().isPresent()) {
                p = p.withIndicator(u.indicator().get());
            }
            if (u.remaining().isPresent()) {
                p = p.withRemaining(u.remaining().get());
            }
            return p;
        }
        if (d instanceof SpaCircuit c) {
            return u.indicator().isPresent() ? c.withIndicator(u.indicator().get()) : c;
        }
        if (d instanceof AuxiliaryCircuit c) {
            if (u.indicator().isPresent()) {
                c = c.withIndicator(u.indicator().get());
            }
            if (u.remaining().isPresent()) {
                c = c.withRemaining(u.remaining().get());
            }
            return c;
        }
        if (d instanceof SolarHeater h) {
            return u.indicator().isPresent() ? h.withIndicator(u.indicator().get()) : h;
        }
        if (d instanceof VirtualButton b) {
            return u.indicator().isPresent() ? b.withIndicator(u.indicator().get()) : b;
        }
        if (d instanceof ChemicalFeeder f) {
            return u.indicator().isPresent() ? f.withIndicator(u.indicator().get()) : f;
        }
        if (d instanceof PoolHeater h) {
            if (u.indicator().isPresent()) {
                h = h.withIndicator(u.indicator().get());
            }
            if (u.setpoint().isPresent()) {
                h = h.withSetpoint(withTarget(h.setpoint(), u.setpoint().get()));
            }
            return h;
        }
        if (d instanceof SpaHeater h) {
            if (u.indicator().isPresent()) {
                h = h.withIndicator(u.indicator().get());
            }
            if (u.setpoint().isPresent()) {
                h = h.withSetpoint(withTarget(h.setpoint(), u.setpoint().get()));
            }
            return h;
        }
        if (d instanceof ChillerHeater h) {
            if (u.indicator().isPresent()) {
                h = h.withIndicator(u.indicator().get());
            }
            if (u.setpoint().isPresent()) {
                h = h.withSetpoint(withTarget(h.setpoint(), u.setpoint().get()));
            }
            return h;
        }
        if (d instanceof FreezeProtection h) {
            if (u.indicator().isPresent()) {
                h = h.withIndicator(u.indicator().get());
            }
            if (u.setpoint().isPresent()) {
                h = h.withSetpoint(withTarget(h.setpoint(), u.setpoint().get()));
            }
            if (u.remaining().isPresent()) {
                h = h.withRemaining(u.remaining().get());
            }
            return h;
        }
        if (d instanceof VariableSpeedPump p) {
            if (u.indicator().isPresent()) {
                p = p.withIndicator(u.indicator().get());
            }
            if (u.pumpStatus().isPresent()) {
                p = p.withStatus(u.pumpStatus().get());
            }
            if (u.rpm().isPresent()) {
                p = p.withRpm(new Rpm(u.rpm().get()));
            }
            if (u.gpm().isPresent()) {
                p = p.withGpm(new Gpm(u.gpm().get()));
            }
            if (u.watts().isPresent()) {
                p = p.withWatts(new Watts(u.watts().get()));
            }
            return p;
        }
        if (d instanceof Chlorinator c) {
            if (u.outputPercent().isPresent()) {
                c = c.withOutput(Percentage.of(u.outputPercent().get()));
            }
            if (u.salinityPpm().isPresent()) {
                c = c.withSalinity(new Salinity(u.salinityPpm().get()));
            }
            if (u.chlorinatorStatus().isPresent()) {
                c = c.withStatus(u.chlorinatorStatus().get());
            }
            if (u.boostActive().isPresent()) {
                c = c.withBoostRemaining(u.boostActive().get() ? u.remaining().orElse(Duration.ZERO) : null);
            } else if (u.remaining().isPresent()) {
                c = c.withBoostRemaining(u.remaining().get());
            }
            return c;
        }
        if (d instanceof JandyHeaterUnit unit) {
            return u.heaterFault().isPresent() ? unit.withFault(u.heaterFault().get()) : unit;
        }
        if (d instanceof ChemistryMonitor m) {
            if (u.ph().isPresent()) {
                m = m.withPh(new Ph(u.ph().get()));
            }
            if (u.orp().isPresent()) {
                m = m.withOrp(new Orp(u.orp().get()));
            }
            return m;
        }
        if (d instanceof ColorLight light) {
            if (u.indicator().isPresent()) {
                light = light.withIndicator(u.indicator().get());
            }
            if (u.colorModeIndex().isPresent()) {
                light = light.withCurrentMode(light.family().modeByIndex(u.colorModeIndex().get()).orElse(null));
            }
            if (u.outputPercent().isPresent()) {
                light = light.withBrightness(Percentage.of(u.outputPercent().get()));
            }
            return light;
        }
        if (d instanceof DimmableLight light) {
            if (u.indicator().isPresent()) {
                light = light.withIndicator(u.indicator().get());
            }
            if (u.outputPercent().isPresent()) {
                light = light.withBrightness(Percentage.of(u.outputPercent().get()));
            }
            return light;
        }
        return d;
    }

    private static Setpoint withTarget(Setpoint base, Temperature target) {
        return new Setpoint(target, base.min(), base.max());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Diffing
    // ---------------------------------------------------------------------------------------------------------------

    private Set<StateField> diff(Device before, Device after) {
        EnumSet<StateField> changed = EnumSet.noneOf(StateField.class);
        if (before instanceof Switchable b && after instanceof Switchable a) {
            if (b.indicator() != a.indicator()) {
                changed.add(StateField.INDICATOR);
            }
            if (b.power() != a.power()) {
                changed.add(StateField.POWER);
            }
        }
        if (before instanceof Timed b && after instanceof Timed a && !b.remaining().equals(a.remaining())) {
            changed.add(StateField.TIMER);
        }
        if (before instanceof TemperatureSettable b && after instanceof TemperatureSettable a
                && !b.setpoint().equals(a.setpoint())) {
            changed.add(StateField.SETPOINT);
        }
        if (before instanceof Dimmable b && after instanceof Dimmable a && !b.brightness().equals(a.brightness())) {
            changed.add(StateField.BRIGHTNESS);
        }
        if (before instanceof OutputAdjustable b && after instanceof OutputAdjustable a
                && !b.output().equals(a.output())) {
            changed.add(StateField.OUTPUT);
        }
        if (before instanceof Boostable b && after instanceof Boostable a
                && (b.boostActive() != a.boostActive() || !b.boostRemaining().equals(a.boostRemaining()))) {
            changed.add(StateField.BOOST);
        }
        if (before instanceof org.openhab.binding.aqualinkrs.internal.client.device.capability.ColorSelectable b
                && after instanceof org.openhab.binding.aqualinkrs.internal.client.device.capability.ColorSelectable a
                && !b.currentMode().equals(a.currentMode())) {
            changed.add(StateField.COLOR_MODE);
        }
        if (before instanceof SpeedControllable b && after instanceof SpeedControllable a) {
            if (!b.rpm().equals(a.rpm()) || !b.gpm().equals(a.gpm()) || !b.watts().equals(a.watts())) {
                changed.add(StateField.SPEED);
            }
        }
        if (before instanceof VariableSpeedPump b && after instanceof VariableSpeedPump a && b.status() != a.status()) {
            changed.add(StateField.STATUS);
        }
        if (before instanceof Chlorinator b && after instanceof Chlorinator a) {
            if (!b.salinity().equals(a.salinity())) {
                changed.add(StateField.SALINITY);
            }
            if (b.status() != a.status()) {
                changed.add(StateField.STATUS);
            }
        }
        if (before instanceof JandyHeaterUnit b && after instanceof JandyHeaterUnit a && b.fault() != a.fault()) {
            changed.add(StateField.STATUS);
        }
        if (before instanceof ChemistryMonitor b && after instanceof ChemistryMonitor a) {
            if (!b.ph().equals(a.ph())) {
                changed.add(StateField.PH);
            }
            if (!b.orp().equals(a.orp())) {
                changed.add(StateField.ORP);
            }
        }
        return changed;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // System merge
    // ---------------------------------------------------------------------------------------------------------------

    private Thermal mergeThermal(Thermal base, DecodedSystemUpdate u) {
        return new Thermal(or(u.poolTemp(), base.poolTemp()), or(u.spaTemp(), base.spaTemp()),
                or(u.airTemp(), base.airTemp()), or(u.freezeSetpoint(), base.freezeSetpoint()),
                or(u.unit(), base.unit()));
    }

    private SystemStatus mergeStatus(SystemStatus base, DecodedSystemUpdate u) {
        return new SystemStatus(or(u.serviceMode(), base.serviceMode()), or(u.batteryLow(), base.batteryLow()),
                or(u.lastMessage(), base.lastMessage()), u.panelTime().isPresent() ? u.panelTime() : base.panelTime(),
                or(u.panelModel(), base.panelModel()));
    }

    private static <T> T or(Optional<T> value, T fallback) {
        return value.isPresent() ? value.get() : fallback;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Command submission
    // ---------------------------------------------------------------------------------------------------------------

    @Override
    @SuppressWarnings("unchecked")
    public <R> CompletableFuture<R> submit(PanelCommand<R> command) {
        try {
            Lowered<R> lowered = lower(command);
            return gateway.dispatch(lowered.intent()).handle((ignored, error) -> {
                CommandOutcome outcome = error == null ? CommandOutcome.SUCCESS : CommandOutcome.REJECTED;
                emit(new org.openhab.binding.aqualinkrs.internal.client.event.CommandCompleted(now(), command.id(),
                        outcome));
                if (error != null) {
                    throw new java.util.concurrent.CompletionException(error);
                }
                return lowered.result();
            });
        } catch (CommandException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private record Lowered<R>(GatewayIntent intent, @Nullable R result) {
    }

    @SuppressWarnings("unchecked")
    private <R> Lowered<R> lower(PanelCommand<R> command) {
        if (command instanceof PanelCommand.SetPower c) {
            requireCapability(c.device(), Switchable.class, "switchable");
            // A OneTouch scene (virtual button) is toggled on its own OneTouch page, not the Devices page; lower a
            // power
            // command on one to a macro run so the protocol layer routes it to the OneTouch-page sequence.
            if (requireDevice(c.device()) instanceof VirtualButton) {
                GatewayIntent intent = new RunMacroIntent(c.device());
                return new Lowered<>(intent, (R) Boolean.valueOf(c.on()));
            }
            GatewayIntent intent = new SetPowerIntent(c.device(), c.on());
            return new Lowered<>(intent, (R) Boolean.valueOf(c.on()));
        }
        if (command instanceof PanelCommand.SetSpeed c) {
            requireCapability(c.device(), SpeedControllable.class, "speed-controllable");
            requireFeature(PanelFeature.VARIABLE_SPEED_PUMP, "variable-speed pump");
            SpeedControllable pump = (SpeedControllable) requireDevice(c.device());
            if (revisionKnown() && !profile.canSetVariableSpeed()) {
                throw new UnsupportedCommandException("Panel cannot set variable-speed pump speed");
            }
            int min = pump.minRpm().value();
            int max = pump.maxRpm().value();
            if (c.value() < min || c.value() > max) {
                throw new OutOfRangeException(
                        "Speed " + c.value() + " out of range [" + min + ".." + max + "] for " + c.device().value());
            }
            GatewayIntent intent = new SetSpeedIntent(c.device(), c.mode(), c.value());
            return new Lowered<>(intent, (R) Integer.valueOf(c.value()));
        }
        if (command instanceof PanelCommand.SetBrightness c) {
            requireCapability(c.device(), Dimmable.class, "dimmable");
            GatewayIntent intent = new SetBrightnessIntent(c.device(), c.brightness().value());
            return new Lowered<>(intent, (R) c.brightness());
        }
        if (command instanceof PanelCommand.SetColorMode c) {
            // The decoded ColorSelectable device IS the ground-truth evidence that this panel has a colour light: a
            // ColorLight is only instantiated when the panel reports it. The revision-letter feature flags
            // (COLOR_LIGHTS / canSelectLightColor) are a fallback for when no device is visible and depend on the panel
            // model/revision, which is frequently unavailable over the touchscreen (panelModel empty) - gating on them
            // wrongly rejected colour commands for panels that plainly have colour lights. Trust the device capability;
            // an unsupported selection simply fails when the colour-page mode button is not found.
            requireCapability(c.device(),
                    org.openhab.binding.aqualinkrs.internal.client.device.capability.ColorSelectable.class, "color");
            GatewayIntent intent = new SetColorModeIntent(c.device(), c.mode().index(), c.mode().displayName());
            return new Lowered<>(intent, (R) c.mode());
        }
        if (command instanceof PanelCommand.SetSetpoint c) {
            TemperatureSettable settable = requireCapability(c.device(), TemperatureSettable.class,
                    "temperature-settable");
            if (!settable.setpoint().isWithinRange(c.value())) {
                throw new OutOfRangeException(
                        "Setpoint " + c.value().value() + " out of range for " + c.device().value());
            }
            GatewayIntent intent = new SetSetpointIntent(c.device(), c.value());
            return new Lowered<>(intent, (R) c.value());
        }
        if (command instanceof PanelCommand.AdjustSetpoint c) {
            requireCapability(c.device(), TemperatureSettable.class, "temperature-settable");
            GatewayIntent intent = new AdjustSetpointIntent(c.device(), c.deltaDegrees());
            return new Lowered<>(intent, (R) Integer.valueOf(c.deltaDegrees()));
        }
        if (command instanceof PanelCommand.SetChlorinatorOutput c) {
            OutputAdjustable adjustable = requireCapability(c.device(), OutputAdjustable.class, "output-adjustable");
            requireFeature(PanelFeature.SALT_CHLORINATOR, "salt chlorinator");
            if (revisionKnown() && !profile.canControlChlorinator()) {
                throw new UnsupportedCommandException("Panel cannot control chlorinator");
            }
            int value = c.output().value();
            if (value < adjustable.minOutput().value() || value > adjustable.maxOutput().value()) {
                throw new OutOfRangeException("Output " + value + " out of range for " + c.device().value());
            }
            GatewayIntent intent = new SetChlorinatorOutputIntent(c.device(), value);
            return new Lowered<>(intent, (R) c.output());
        }
        if (command instanceof PanelCommand.SetBoost c) {
            requireCapability(c.device(), Boostable.class, "boostable");
            GatewayIntent intent = new SetBoostIntent(c.device(), c.enabled(), c.duration());
            return new Lowered<>(intent, (R) Boolean.valueOf(c.enabled()));
        }
        if (command instanceof PanelCommand.SetTimer c) {
            requireCapability(c.device(), Timed.class, "timed");
            GatewayIntent intent = new SetTimerIntent(c.device(), c.duration());
            return new Lowered<>(intent, (R) c.duration());
        }
        if (command instanceof PanelCommand.SetClock c) {
            GatewayIntent intent = new SetClockIntent(c.time());
            return new Lowered<>(intent, (R) c.time());
        }
        if (command instanceof PanelCommand.RunMacro c) {
            requireDevice(c.device());
            GatewayIntent intent = new RunMacroIntent(c.device());
            return new Lowered<>(intent, null);
        }
        throw new UnsupportedCommandException("Unknown command: " + command);
    }

    private Device requireDevice(DeviceId id) {
        Device device = devices.get(id);
        if (device == null) {
            throw new UnsupportedCommandException("No such device: " + id.value());
        }
        return device;
    }

    private <T> T requireCapability(DeviceId id, Class<T> capability, String label) {
        Device device = requireDevice(id);
        if (!capability.isInstance(device)) {
            throw new CapabilityNotPresentException(
                    "Device " + id.value() + " (" + device.kind() + ") is not " + label);
        }
        return capability.cast(device);
    }

    /**
     * Most interfaces never report the revision. A device seen on the bus is then proof enough that it is supported.
     */
    private boolean revisionKnown() {
        return !model.revision().isEmpty();
    }

    private void requireFeature(PanelFeature feature, String label) {
        if (revisionKnown() && !profile.supports(feature)) {
            throw new UnsupportedCommandException("Panel does not support " + label);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Event delivery
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Hands {@code event} off to the event executor for delivery to every registered listener, exactly once and in
     * arrival order. This is called from the reader thread (via the {@code on*} sink methods) and must never block on a
     * consumer: the executor's submission queue absorbs bursts so the reader thread returns immediately to ack the bus.
     */
    private void emit(PanelEvent event) {
        eventExecutor.execute(() -> {
            for (PanelEventListener listener : listeners) {
                listener.onEvent(event);
            }
        });
    }

    private java.time.Instant now() {
        return clock.instant();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // PoolController accessors
    // ---------------------------------------------------------------------------------------------------------------

    @Override
    public PanelModel model() {
        return model;
    }

    @Override
    public CapabilityProfile capabilities() {
        return profile;
    }

    @Override
    public Collection<Device> devices() {
        return List.copyOf(devices.values());
    }

    @Override
    public Optional<Device> device(DeviceId id) {
        return Optional.ofNullable(devices.get(id));
    }

    @Override
    public <T extends Device> Collection<T> devicesOfType(Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Device device : devices.values()) {
            if (type.isInstance(device)) {
                result.add(type.cast(device));
            }
        }
        return result;
    }

    @Override
    public <T extends Device> Optional<T> findDevice(Class<T> type, DeviceId id) {
        Device device = devices.get(id);
        if (device != null && type.isInstance(device)) {
            return Optional.of(type.cast(device));
        }
        return Optional.empty();
    }

    @Override
    public Optional<FilterPump> filterPump() {
        return first(FilterPump.class);
    }

    @Override
    public Optional<SpaCircuit> spa() {
        return first(SpaCircuit.class);
    }

    @Override
    public Optional<Heater> poolHeater() {
        return first(PoolHeater.class).map(Heater.class::cast);
    }

    @Override
    public Optional<Heater> spaHeater() {
        return first(SpaHeater.class).map(Heater.class::cast);
    }

    @Override
    public Optional<Chlorinator> chlorinator() {
        return first(Chlorinator.class);
    }

    @Override
    public Collection<AuxiliaryCircuit> auxiliaryCircuits() {
        return devicesOfType(AuxiliaryCircuit.class);
    }

    @Override
    public Collection<VariableSpeedPump> pumps() {
        return devicesOfType(VariableSpeedPump.class);
    }

    @Override
    public Collection<ColorLight> colorLights() {
        return devicesOfType(ColorLight.class);
    }

    private <T extends Device> Optional<T> first(Class<T> type) {
        for (Device device : devices.values()) {
            if (type.isInstance(device)) {
                return Optional.of(type.cast(device));
            }
        }
        return Optional.empty();
    }

    @Override
    public Thermal thermal() {
        return thermal;
    }

    @Override
    public SystemStatus systemStatus() {
        return systemStatus;
    }

    @Override
    public Registration addListener(PanelEventListener listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    @Override
    public boolean isOnline() {
        return online.get();
    }

    @Override
    public void close() {
        try {
            gateway.close();
        } finally {
            if (ownsExecutor && eventExecutor instanceof java.util.concurrent.ExecutorService service) {
                service.shutdown();
            }
        }
    }
}
