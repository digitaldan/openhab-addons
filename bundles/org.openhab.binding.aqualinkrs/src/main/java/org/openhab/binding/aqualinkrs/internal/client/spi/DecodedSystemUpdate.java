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

import java.time.Instant;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * A sparse, system-level update. Every field is {@link Optional}; only freshly decoded fields are present. Build
 * instances via {@link #builder()}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record DecodedSystemUpdate(Optional<Temperature> poolTemp, Optional<Temperature> spaTemp,
        Optional<Temperature> airTemp, Optional<Temperature> freezeSetpoint, Optional<TemperatureUnit> unit,
        Optional<Boolean> serviceMode, Optional<Boolean> batteryLow, Optional<String> lastMessage,
        Optional<Instant> panelTime, Optional<String> panelModel) {

    /**
     * @return a new builder for a sparse system update.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Mutable builder for {@link DecodedSystemUpdate}.
     */
    public static final class Builder {
        private Optional<Temperature> poolTemp = Optional.empty();
        private Optional<Temperature> spaTemp = Optional.empty();
        private Optional<Temperature> airTemp = Optional.empty();
        private Optional<Temperature> freezeSetpoint = Optional.empty();
        private Optional<TemperatureUnit> unit = Optional.empty();
        private Optional<Boolean> serviceMode = Optional.empty();
        private Optional<Boolean> batteryLow = Optional.empty();
        private Optional<String> lastMessage = Optional.empty();
        private Optional<Instant> panelTime = Optional.empty();
        private Optional<String> panelModel = Optional.empty();

        private Builder() {
        }

        public Builder poolTemp(Temperature value) {
            this.poolTemp = Optional.of(value);
            return this;
        }

        public Builder spaTemp(Temperature value) {
            this.spaTemp = Optional.of(value);
            return this;
        }

        public Builder airTemp(Temperature value) {
            this.airTemp = Optional.of(value);
            return this;
        }

        public Builder freezeSetpoint(Temperature value) {
            this.freezeSetpoint = Optional.of(value);
            return this;
        }

        public Builder unit(TemperatureUnit value) {
            this.unit = Optional.of(value);
            return this;
        }

        public Builder serviceMode(boolean value) {
            this.serviceMode = Optional.of(value);
            return this;
        }

        public Builder batteryLow(boolean value) {
            this.batteryLow = Optional.of(value);
            return this;
        }

        public Builder lastMessage(String value) {
            this.lastMessage = Optional.of(value);
            return this;
        }

        public Builder panelTime(Instant value) {
            this.panelTime = Optional.of(value);
            return this;
        }

        public Builder panelModel(String value) {
            this.panelModel = Optional.of(value);
            return this;
        }

        /**
         * @return an immutable {@link DecodedSystemUpdate} from the accumulated fields.
         */
        public DecodedSystemUpdate build() {
            return new DecodedSystemUpdate(poolTemp, spaTemp, airTemp, freezeSetpoint, unit, serviceMode, batteryLow,
                    lastMessage, panelTime, panelModel);
        }
    }
}
