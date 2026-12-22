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
package org.openhab.binding.gemini.internal;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.core.ConfigOptionProvider;
import org.openhab.core.config.core.ParameterOption;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * The {@link GeminiModelOptionProvider} provides the available models from Gemini as configuration options of the
 * Thing it belongs to and of its channels.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Only provide the models of its own Thing
 */
@Component(scope = ServiceScope.PROTOTYPE, service = GeminiModelOptionProvider.class)
@NonNullByDefault
public class GeminiModelOptionProvider implements ThingHandlerService, ConfigOptionProvider {
    private @Nullable ThingHandler thingHandler;

    @Override
    public void setThingHandler(ThingHandler handler) {
        this.thingHandler = handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return thingHandler;
    }

    @Override
    public @Nullable Collection<ParameterOption> getParameterOptions(URI uri, String param, @Nullable String context,
            @Nullable Locale locale) {
        if (!"model".equals(param) || !(thingHandler instanceof GeminiHandler geminiHandler)
                || !isOwnUri(uri, geminiHandler.getThing().getUID())) {
            return null;
        }
        List<ParameterOption> options = new ArrayList<>();
        geminiHandler.getModels().forEach(model -> {
            String name = model.name();
            if (name != null) {
                String cleanName = name.replace("models/", "");
                String displayName = model.displayName();
                options.add(new ParameterOption(cleanName, displayName != null ? displayName : cleanName));
            }
        });
        return options;
    }

    private static boolean isOwnUri(URI uri, ThingUID thingUID) {
        String ssp = uri.getSchemeSpecificPart();
        if ("thing".equals(uri.getScheme())) {
            return thingUID.getAsString().equals(ssp);
        }
        if ("channel".equals(uri.getScheme())) {
            try {
                return new ChannelUID(ssp).getThingUID().equals(thingUID);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return false;
    }
}
