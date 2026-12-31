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
package org.openhab.binding.aqualinkrs.internal.client.equipment;

import java.util.EnumSet;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame;
import org.openhab.binding.aqualinkrs.internal.client.frame.BusProtocol;
import org.openhab.binding.aqualinkrs.internal.client.spi.PanelUpdateSink;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * Dispatcher that observes RS485 frames and routes two-phase equipment exchanges to the right {@link EquipmentDecoder}.
 * <p>
 * Mirrors the arm-on-poll / dispatch-on-master-frame state machine in AqualinkD's {@code processJandyPacket}
 * ({@code devices_jandy.c} ~lines 82-213) and the self-describing Pentair path in {@code processPentairPacket}
 * ({@code devices_pentair.c}).
 * <p>
 * <b>Jandy sequencing.</b> A frame addressed <em>to</em> an in-range device whose flag is enabled "arms" the
 * dispatcher:
 * it remembers that decoder and the poll frame ({@code interestedInNextAck} / {@code previous_packet_to} in the
 * blueprint). When the very next frame arrives addressed to master (destination {@code 0x00}), the registry delivers
 * {@code EquipmentExchange(poll, thatFrame)} to the armed decoder and disarms. If, while armed, a frame arrives that is
 * <em>not</em> the awaited master response, the registry treats the device as having failed to acknowledge: it notifies
 * the decoder's offline handling (where supported) and disarms <em>without</em> arming on that frame. This matches the
 * blueprint's exclusive {@code if/else if} chain, where an unexpected frame consumes the armed state and is not itself
 * re-evaluated as a new poll in the same pass.
 * <p>
 * <b>Pentair path.</b> Pentair pump status frames are self-describing, so when the {@link DeviceReadFlag#PENTAIR_PUMP}
 * flag is enabled the registry dispatches the frame directly to the Pentair decoder as
 * {@code EquipmentExchange(frame, null)}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class EquipmentDecoderRegistry {

    /** Master / controller address ({@code DEV_MASTER} in the blueprint). */
    private static final int DEV_MASTER = 0x00;

    private final EnumSet<DeviceReadFlag> enabled;
    private final List<EquipmentDecoder> decoders;

    private @Nullable EquipmentDecoder armedDecoder;
    private @Nullable BusFrame armedPoll;

    /**
     * @param enabled the set of enabled read flags; decoders whose {@link EquipmentDecoder#gate()} is absent are
     *            ignored
     * @param decoders the available decoders
     */
    public EquipmentDecoderRegistry(EnumSet<DeviceReadFlag> enabled, List<EquipmentDecoder> decoders) {
        this.enabled = EnumSet.copyOf(enabled);
        this.decoders = List.copyOf(decoders);
    }

    /**
     * Wires all standard decoders, gated by the supplied flags.
     *
     * @param enabled the set of enabled read flags
     * @return a registry with every standard decoder registered
     */
    public static EquipmentDecoderRegistry withAll(EnumSet<DeviceReadFlag> enabled) {
        return withAll(enabled, TemperatureUnit.FAHRENHEIT);
    }

    /**
     * As {@link #withAll(EnumSet)}, for a panel that reports temperatures in {@code unit}.
     */
    public static EquipmentDecoderRegistry withAll(EnumSet<DeviceReadFlag> enabled, TemperatureUnit unit) {
        return new EquipmentDecoderRegistry(enabled,
                List.of(new ChlorinatorDecoder(), new JandyPumpDecoder(), new PentairPumpDecoder(),
                        new JxiHeaterDecoder(unit), new LxHeaterDecoder(), new ChemFeederDecoder(),
                        new ChemAnalyzerDecoder(), new HeatPumpDecoder(), new JandyLightDecoder()));
    }

    /**
     * Feeds a single observed bus frame through the dispatcher.
     *
     * @param frame the observed frame
     * @param sink the sink decoded updates are pushed to
     */
    public void onFrame(BusFrame frame, PanelUpdateSink sink) {
        if (frame.protocol() == BusProtocol.PENTAIR) {
            dispatchPentair(frame, sink);
            return;
        }
        dispatchJandy(frame, sink);
    }

    private void dispatchPentair(BusFrame frame, PanelUpdateSink sink) {
        if (!enabled.contains(DeviceReadFlag.PENTAIR_PUMP)) {
            return;
        }
        for (EquipmentDecoder decoder : decoders) {
            if (decoder.gate() == DeviceReadFlag.PENTAIR_PUMP && decoder.handles(frame.source())) {
                decoder.decode(new EquipmentExchange(frame, null), sink);
                return;
            }
        }
    }

    private void dispatchJandy(BusFrame frame, PanelUpdateSink sink) {
        EquipmentDecoder armed = armedDecoder;
        BusFrame poll = armedPoll;

        if (armed != null && poll != null) {
            if (frame.destination() == DEV_MASTER) {
                // The awaited acknowledgement from the device we polled.
                armed.decode(new EquipmentExchange(poll, frame), sink);
                disarm();
                return;
            }
            // Expected an ack but saw something else: the device did not answer. Disarm (mark offline where supported)
            // and, per the blueprint's exclusive branch chain, do not arm on this frame.
            markOffline(armed, sink);
            disarm();
            return;
        }

        // Not armed: a frame addressed to an in-range, enabled device arms the dispatcher.
        if (frame.destination() == DEV_MASTER) {
            return;
        }
        for (EquipmentDecoder decoder : decoders) {
            if (decoder.gate() == DeviceReadFlag.PENTAIR_PUMP) {
                continue;
            }
            if (enabled.contains(decoder.gate()) && decoder.handles(frame.destination())) {
                armedDecoder = decoder;
                armedPoll = frame;
                return;
            }
        }
    }

    private void markOffline(EquipmentDecoder decoder, PanelUpdateSink sink) {
        if (decoder instanceof ChlorinatorDecoder chlorinator) {
            sink.onDeviceUpdate(chlorinator.offlineUpdate());
        }
        // Other decoders have no blueprint offline action (processMissingAckPacketFromJandyPump is a no-op).
    }

    private void disarm() {
        armedDecoder = null;
        armedPoll = null;
    }
}
