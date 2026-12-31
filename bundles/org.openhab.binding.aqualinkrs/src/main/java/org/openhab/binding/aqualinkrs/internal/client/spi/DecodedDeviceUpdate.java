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
package org.openhab.binding.aqualinkrs.internal.client.spi;

import java.time.Duration;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.device.DeviceKind;
import org.openhab.binding.aqualinkrs.internal.client.value.ChlorinatorStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.DeviceId;
import org.openhab.binding.aqualinkrs.internal.client.value.HeaterFault;
import org.openhab.binding.aqualinkrs.internal.client.value.IndicatorState;
import org.openhab.binding.aqualinkrs.internal.client.value.PumpStatus;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;

/**
 * A sparse, partial update for a single device. Every value field is {@link Optional}; only fields that actually
 * changed
 * (or were freshly decoded) are present. Build instances via {@link #builder(DeviceId, DeviceKind)}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record DecodedDeviceUpdate(DeviceId deviceId, DeviceKind kind, Optional<IndicatorState> indicator,
        Optional<Integer> rpm, Optional<Integer> gpm, Optional<Integer> watts, Optional<Integer> outputPercent,
        Optional<Integer> salinityPpm, Optional<ChlorinatorStatus> chlorinatorStatus, Optional<PumpStatus> pumpStatus,
        Optional<HeaterFault> heaterFault, Optional<Temperature> setpoint, Optional<Integer> colorModeIndex,
        Optional<Double> ph, Optional<Integer> orp, Optional<Boolean> boostActive, Optional<Duration> remaining,
        Optional<String> label) {

    /**
     * @param deviceId the target device id
     * @param kind the device kind
     * @return a new builder for a sparse device update.
     */
    public static Builder builder(DeviceId deviceId, DeviceKind kind) {
        return new Builder(deviceId, kind);
    }

    /**
     * Mutable builder for {@link DecodedDeviceUpdate}. All setters accept raw values and wrap them as present
     * optionals.
     */
    public static final class Builder {
        private final DeviceId deviceId;
        private final DeviceKind kind;
        private Optional<IndicatorState> indicator = Optional.empty();
        private Optional<Integer> rpm = Optional.empty();
        private Optional<Integer> gpm = Optional.empty();
        private Optional<Integer> watts = Optional.empty();
        private Optional<Integer> outputPercent = Optional.empty();
        private Optional<Integer> salinityPpm = Optional.empty();
        private Optional<ChlorinatorStatus> chlorinatorStatus = Optional.empty();
        private Optional<PumpStatus> pumpStatus = Optional.empty();
        private Optional<HeaterFault> heaterFault = Optional.empty();
        private Optional<Temperature> setpoint = Optional.empty();
        private Optional<Integer> colorModeIndex = Optional.empty();
        private Optional<Double> ph = Optional.empty();
        private Optional<Integer> orp = Optional.empty();
        private Optional<Boolean> boostActive = Optional.empty();
        private Optional<Duration> remaining = Optional.empty();
        private Optional<String> label = Optional.empty();

        private Builder(DeviceId deviceId, DeviceKind kind) {
            this.deviceId = deviceId;
            this.kind = kind;
        }

        public Builder indicator(IndicatorState value) {
            this.indicator = Optional.of(value);
            return this;
        }

        public Builder rpm(int value) {
            this.rpm = Optional.of(value);
            return this;
        }

        public Builder gpm(int value) {
            this.gpm = Optional.of(value);
            return this;
        }

        public Builder watts(int value) {
            this.watts = Optional.of(value);
            return this;
        }

        public Builder outputPercent(int value) {
            this.outputPercent = Optional.of(value);
            return this;
        }

        public Builder salinityPpm(int value) {
            this.salinityPpm = Optional.of(value);
            return this;
        }

        public Builder chlorinatorStatus(ChlorinatorStatus value) {
            this.chlorinatorStatus = Optional.of(value);
            return this;
        }

        public Builder pumpStatus(PumpStatus value) {
            this.pumpStatus = Optional.of(value);
            return this;
        }

        public Builder heaterFault(HeaterFault value) {
            this.heaterFault = Optional.of(value);
            return this;
        }

        public Builder setpoint(Temperature value) {
            this.setpoint = Optional.of(value);
            return this;
        }

        public Builder colorModeIndex(int value) {
            this.colorModeIndex = Optional.of(value);
            return this;
        }

        public Builder ph(double value) {
            this.ph = Optional.of(value);
            return this;
        }

        public Builder orp(int value) {
            this.orp = Optional.of(value);
            return this;
        }

        public Builder boostActive(boolean value) {
            this.boostActive = Optional.of(value);
            return this;
        }

        public Builder remaining(Duration value) {
            this.remaining = Optional.of(value);
            return this;
        }

        public Builder label(String value) {
            this.label = Optional.of(value);
            return this;
        }

        /**
         * @return an immutable {@link DecodedDeviceUpdate} from the accumulated fields.
         */
        public DecodedDeviceUpdate build() {
            return new DecodedDeviceUpdate(deviceId, kind, indicator, rpm, gpm, watts, outputPercent, salinityPpm,
                    chlorinatorStatus, pumpStatus, heaterFault, setpoint, colorModeIndex, ph, orp, boostActive,
                    remaining, label);
        }
    }
}
