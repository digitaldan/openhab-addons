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

import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.capability.CapabilityProfile;
import org.openhab.binding.aqualinkrs.internal.client.capability.PanelModel;
import org.openhab.binding.aqualinkrs.internal.client.command.PanelCommand;
import org.openhab.binding.aqualinkrs.internal.client.device.AuxiliaryCircuit;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.device.ColorLight;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.device.FilterPump;
import org.openhab.binding.aqualinkrs.internal.client.device.Heater;
import org.openhab.binding.aqualinkrs.internal.client.device.SpaCircuit;
import org.openhab.binding.aqualinkrs.internal.client.device.VariableSpeedPump;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelEvent;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelEventListener;
import org.openhab.binding.aqualinkrs.internal.client.event.Registration;
import org.openhab.binding.aqualinkrs.internal.client.sensor.SystemStatus;
import org.openhab.binding.aqualinkrs.internal.client.sensor.Thermal;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;

/**
 * The aggregate root of the Aqualink RS client: a live, observable model of one pool panel and the entry point for
 * controlling it.
 * <p>
 * A controller exposes the discovered {@link PanelModel}/{@link CapabilityProfile}, the current set of immutable
 * {@link Device} snapshots, the latest {@link Thermal}/{@link SystemStatus} readings, {@link PanelEvent}s delivered to
 * registered {@link PanelEventListener}s, and a {@link #submit(PanelCommand)} method that validates, lowers and
 * dispatches high-level commands.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface PoolController extends AutoCloseable {

    /**
     * @return the discovered panel model, or {@link PanelModel} of an unknown shape before discovery completes.
     */
    PanelModel model();

    /**
     * @return the capability profile derived from the discovered descriptor.
     */
    CapabilityProfile capabilities();

    /**
     * @return an immutable snapshot of all currently-known devices.
     */
    Collection<Device> devices();

    /**
     * @param id the device id
     * @return the current snapshot of the device with the given id, if known.
     */
    Optional<Device> device(DeviceId id);

    /**
     * @param type the device (sub)type to filter by
     * @param <T> the device type
     * @return all known devices assignable to {@code type}.
     */
    <T extends Device> Collection<T> devicesOfType(Class<T> type);

    /**
     * @param type the device (sub)type
     * @param id the device id
     * @param <T> the device type
     * @return the device with the given id if it exists and is assignable to {@code type}.
     */
    <T extends Device> Optional<T> findDevice(Class<T> type, DeviceId id);

    /**
     * @return the main filter pump, if the panel exposes one.
     */
    Optional<FilterPump> filterPump();

    /**
     * @return the spa circuit, if the panel exposes one.
     */
    Optional<SpaCircuit> spa();

    /**
     * @return the pool heater, if the panel exposes one.
     */
    Optional<Heater> poolHeater();

    /**
     * @return the spa heater, if the panel exposes one.
     */
    Optional<Heater> spaHeater();

    /**
     * @return the salt chlorinator, if the panel exposes one.
     */
    Optional<Chlorinator> chlorinator();

    /**
     * @return all auxiliary circuits.
     */
    Collection<AuxiliaryCircuit> auxiliaryCircuits();

    /**
     * @return all variable-speed pumps.
     */
    Collection<VariableSpeedPump> pumps();

    /**
     * @return all color lights.
     */
    Collection<ColorLight> colorLights();

    /**
     * @return the latest thermal (water/air temperature) readings.
     */
    Thermal thermal();

    /**
     * @return the latest system status.
     */
    SystemStatus systemStatus();

    /**
     * Registers a listener for all panel events.
     *
     * @param listener the listener to register
     * @return a {@link Registration} that removes the listener when closed.
     */
    Registration addListener(PanelEventListener listener);

    /**
     * Validates, lowers and dispatches a high-level command.
     * <p>
     * The returned future completes with the command's confirmed value when the underlying gateway dispatch completes,
     * or completes exceptionally with a
     * {@link org.openhab.binding.aqualinkrs.internal.client.command.exception.CommandException} when local validation
     * fails (unknown device, missing capability, unsupported feature, value out of range). Confirmation is best-effort:
     * it reflects gateway acceptance, not an independent panel read-back.
     *
     * @param command the command to submit
     * @param <R> the command's result type
     * @return a future completing with the confirmed result, or exceptionally on validation/dispatch failure.
     */
    <R> CompletableFuture<R> submit(PanelCommand<R> command);

    /**
     * @return {@code true} if the gateway currently reports an online connection to the panel.
     */
    boolean isOnline();

    @Override
    void close();
}
