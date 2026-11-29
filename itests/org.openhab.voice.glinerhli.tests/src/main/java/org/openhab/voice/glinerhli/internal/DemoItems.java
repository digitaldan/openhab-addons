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
package org.openhab.voice.glinerhli.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.items.GenericItem;
import org.openhab.core.items.GroupFunction;
import org.openhab.core.items.GroupItem;
import org.openhab.core.library.items.ColorItem;
import org.openhab.core.library.items.ContactItem;
import org.openhab.core.library.items.DateTimeItem;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.ImageItem;
import org.openhab.core.library.items.LocationItem;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.PlayerItem;
import org.openhab.core.library.items.RollershutterItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.types.CommandDescriptionBuilder;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.State;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.TypeParser;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Loads the {@code /demo-items.json} snapshot of {@code demo.openhab.org} (items, states, semantic tags, and
 * state/command descriptions) into a {@link TestItemProvider}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
final class DemoItems {

    private DemoItems() {
    }

    static TestItemProvider load(UnitProvider unitProvider) throws IOException {
        TestItemProvider provider = new TestItemProvider();
        try (InputStream is = DemoItems.class.getResourceAsStream("/demo-items.json")) {
            if (is == null) {
                throw new IOException("Missing /demo-items.json resource");
            }
            JsonArray root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonArray();
            for (JsonElement element : root) {
                addItem(provider, element.getAsJsonObject(), unitProvider);
            }
        }
        return provider;
    }

    // TODO: Use EnrichedItemDTO from core for JSON parsing
    private static void addItem(TestItemProvider provider, JsonObject node, UnitProvider unitProvider) {
        String name = node.get("name").getAsString();
        String type = node.get("type").getAsString();
        GenericItem item;
        if ("Group".equals(type)) {
            String groupType = text(node, "groupType");
            GenericItem baseItem = groupType == null ? null : createLeafItem(groupType, name + "_base", unitProvider);
            item = new GroupItem(name, baseItem,
                    baseItem != null && node.has("function") ? new GroupFunction.Equality() : null);
        } else {
            item = createLeafItem(type, name, unitProvider);
        }

        String label = text(node, "label");
        if (label != null) {
            item.setLabel(label);
        }
        for (String tag : strings(node.getAsJsonArray("tags"))) {
            item.addTag(tag);
        }
        for (String groupName : strings(node.getAsJsonArray("groupNames"))) {
            item.addGroupName(groupName);
        }
        String rawState = text(node, "state");
        if (rawState != null && !"NULL".equals(rawState) && !"UNDEF".equals(rawState)) {
            State state = TypeParser.parseState(item.getAcceptedDataTypes(), rawState);
            if (state != null) {
                item.setState(state);
            }
        }
        provider.add(item);

        if (node.get("stateDescription") instanceof JsonObject stateDescription) {
            StateDescriptionFragmentBuilder builder = StateDescriptionFragmentBuilder.create();
            String pattern = text(stateDescription, "pattern");
            if (pattern != null) {
                builder.withPattern(pattern);
            }
            List<StateOption> options = new ArrayList<>();
            for (JsonElement option : optionArray(stateDescription, "options")) {
                JsonObject o = option.getAsJsonObject();
                options.add(new StateOption(o.get("value").getAsString(), text(o, "label")));
            }
            provider.withStateDescription(name, builder.withOptions(options).build());
        }
        if (node.get("commandDescription") instanceof JsonObject commandDescription) {
            CommandDescriptionBuilder builder = CommandDescriptionBuilder.create();
            for (JsonElement option : optionArray(commandDescription, "commandOptions")) {
                JsonObject o = option.getAsJsonObject();
                builder.withCommandOption(new CommandOption(o.get("command").getAsString(), text(o, "label")));
            }
            provider.withCommandDescription(name, builder.build());
        }
    }

    private static GenericItem createLeafItem(String type, String name, UnitProvider unitProvider) {
        if (type.startsWith("Number")) {
            return new NumberItem(type, name, unitProvider);
        }
        return switch (type) {
            case "Switch" -> new SwitchItem(name);
            case "Dimmer" -> new DimmerItem(name);
            case "Color" -> new ColorItem(name);
            case "Rollershutter" -> new RollershutterItem(name);
            case "Player" -> new PlayerItem(name);
            case "Contact" -> new ContactItem(name);
            case "DateTime" -> new DateTimeItem(name);
            case "Image" -> new ImageItem(name);
            case "Location" -> new LocationItem(name);
            default -> new StringItem(name);
        };
    }

    private static @Nullable String text(JsonObject node, String member) {
        JsonElement element = node.get(member);
        return element == null || element.isJsonNull() || element.getAsString().isEmpty() ? null
                : element.getAsString();
    }

    private static List<String> strings(@Nullable JsonArray array) {
        List<String> values = new ArrayList<>();
        if (array != null) {
            array.forEach(element -> values.add(element.getAsString()));
        }
        return values;
    }

    private static JsonArray optionArray(JsonObject node, String member) {
        return node.get(member) instanceof JsonArray array ? array : new JsonArray();
    }
}
