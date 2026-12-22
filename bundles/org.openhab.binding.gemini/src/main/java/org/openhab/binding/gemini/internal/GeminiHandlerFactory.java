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

import static org.openhab.binding.gemini.internal.GeminiBindingConstants.THING_TYPE_ACCOUNT;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.openhab.core.voice.text.interpreter.llm.ToolLoop;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link GeminiHandlerFactory} is responsible for creating things and thing
 * handlers.
 * <p>
 * The services of the interpreter are referenced here rather than by the interpreter, so that no Thing is created
 * before they are available and every Thing gets its interpreter.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Pass the tool loop and translations to the handlers
 */
@NonNullByDefault
@Component(configurationPid = "binding.gemini", service = ThingHandlerFactory.class)
public class GeminiHandlerFactory extends BaseThingHandlerFactory {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_ACCOUNT);
    private final HttpClientFactory httpClientFactory;
    private final ToolLoop toolLoop;
    private final TranslationProvider i18nProvider;

    @Activate
    public GeminiHandlerFactory(@Reference HttpClientFactory httpClientFactory, @Reference ToolLoop toolLoop,
            @Reference TranslationProvider i18nProvider) {
        this.httpClientFactory = httpClientFactory;
        this.toolLoop = toolLoop;
        this.i18nProvider = i18nProvider;
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES_UIDS.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        ThingTypeUID thingTypeUID = thing.getThingTypeUID();

        if (THING_TYPE_ACCOUNT.equals(thingTypeUID)) {
            return new GeminiHandler(thing, httpClientFactory, toolLoop, i18nProvider);
        }

        return null;
    }
}
