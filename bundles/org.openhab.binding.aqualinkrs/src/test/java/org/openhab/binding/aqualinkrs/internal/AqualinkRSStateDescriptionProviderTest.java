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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;

/**
 * Tests that {@link AqualinkRSStateDescriptionProvider} serves a light's configured family as the {@code mode}
 * channel's
 * options, and leaves non-mode or unconfigured channels untouched.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class AqualinkRSStateDescriptionProviderTest {

    private final AqualinkRSStateDescriptionProvider provider = new AqualinkRSStateDescriptionProvider();
    private static final ChannelTypeUID MODE_TYPE = new ChannelTypeUID(AqualinkRSBindingConstants.BINDING_ID,
            AqualinkRSBindingConstants.CHANNEL_MODE);

    private static Channel modeChannel(Configuration config) {
        return ChannelBuilder.create(new ChannelUID("aqualinkrs:panel:test:light1#mode"), "String").withType(MODE_TYPE)
                .withConfiguration(config).build();
    }

    @Test
    void servesConfiguredFamilyOptionsWithoutOff() {
        Configuration config = new Configuration();
        config.put(AqualinkRSBindingConstants.CONFIG_LIGHT_FAMILY, "INTELLIBRITE");

        StateDescription description = provider.getStateDescription(modeChannel(config), null, null);

        assertNotNull(description);
        List<StateOption> options = description.getOptions();
        List<String> values = options.stream().map(StateOption::getValue).toList();
        assertTrue(values.contains("Royal"), "Intellibrite catalog should be offered");
        assertTrue(values.contains("Magenta"));
        assertFalse(values.contains("Off"), "the Off entry must be omitted (power is a separate channel)");
    }

    @Test
    void leavesChannelWithoutFamilyConfigUntouched() {
        assertNull(provider.getStateDescription(modeChannel(new Configuration()), null, null));
    }

    @Test
    void ignoresNonModeChannels() {
        Channel powerChannel = ChannelBuilder.create(new ChannelUID("aqualinkrs:panel:test:light1#power"), "Switch")
                .withType(new ChannelTypeUID(AqualinkRSBindingConstants.BINDING_ID,
                        AqualinkRSBindingConstants.CHANNEL_POWER))
                .build();
        assertNull(provider.getStateDescription(powerChannel, null, null));
    }
}
