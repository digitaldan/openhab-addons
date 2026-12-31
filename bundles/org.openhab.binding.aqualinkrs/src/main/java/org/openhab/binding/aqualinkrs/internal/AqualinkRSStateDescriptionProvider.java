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

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.value.light.LightFamily;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.thing.type.DynamicStateDescriptionProvider;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.osgi.service.component.annotations.Component;

/**
 * Supplies the selectable color/show modes for a light's {@code mode} channel based on the light family configured on
 * that channel ({@code lightFamily}). The RS bus does not report which make of color light is installed, so the family
 * cannot be auto-detected; the user picks it per light and this provider then offers exactly that family's catalog as
 * the channel's command options. The "Off" entry is omitted - turning a light off is the {@code power} channel's job
 * and
 * the panel's color page has no "Off" button to select.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@Component(service = DynamicStateDescriptionProvider.class)
public class AqualinkRSStateDescriptionProvider implements DynamicStateDescriptionProvider {

    private static final ChannelTypeUID MODE_CHANNEL_TYPE = new ChannelTypeUID(AqualinkRSBindingConstants.BINDING_ID,
            AqualinkRSBindingConstants.CHANNEL_MODE);

    @Override
    public @Nullable StateDescription getStateDescription(Channel channel, @Nullable StateDescription original,
            @Nullable Locale locale) {
        // Per the DynamicStateDescriptionProvider contract, return null (not the original) when there is no override:
        // openHAB rejects a provider that returns the original instance and logs an error for every channel queried.
        if (!MODE_CHANNEL_TYPE.equals(channel.getChannelTypeUID())) {
            return null;
        }
        Object configured = channel.getConfiguration().get(AqualinkRSBindingConstants.CONFIG_LIGHT_FAMILY);
        Optional<LightFamily> family = LightFamily.fromConfigName(configured instanceof String s ? s : null);
        if (family.isEmpty()) {
            return null;
        }
        List<StateOption> options = family.get().modes().stream().filter(mode -> mode.index() != 0)
                .map(mode -> new StateOption(mode.displayName(), mode.displayName())).toList();
        if (options.isEmpty()) {
            return null;
        }
        return StateDescriptionFragmentBuilder.create().withOptions(options).build().toStateDescription();
    }
}
