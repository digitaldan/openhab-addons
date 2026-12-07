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
package org.openhab.voice.glinerhli.internal.retrieval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.ItemRegistryChangeListener;
import org.openhab.core.items.ItemUtil;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.Location;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.Tag;
import org.openhab.core.types.CommandDescription;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;
import org.openhab.core.voice.security.ItemPermission;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;
import org.openhab.voice.glinerhli.internal.mapping.CommandMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live semantic vector index over openHAB's {@link ItemRegistry} and Semantic Model.
 * Automatically tracks item additions, updates, and removals via {@link ItemRegistryChangeListener},
 * indexes localized {@link StateDescription} and {@link CommandDescription} option labels alongside
 * Location/Equipment group hierarchy, and performs cosine-similarity search with intent type filtering
 * and quantifier ("all") scope expansion.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class SemanticItemIndex implements ItemRegistryChangeListener {

    private static final int MAX_GROUP_DEPTH = 3;
    private static final float ALL_SCOPE_SIMILARITY_MARGIN = 0.05f;

    private final Logger logger = LoggerFactory.getLogger(SemanticItemIndex.class);
    private final ItemRegistry itemRegistry;
    private final SemanticTagRegistry semanticTagRegistry;
    private final ItemPermissionResolver itemPermissionResolver;
    private final TextEmbedder embedder;
    /**
     * Runs all index mutations; it must execute tasks sequentially, so that concurrent mutations cannot get lost or
     * applied out of order. Without an executor, mutations are applied synchronously by the calling thread.
     */
    private final @Nullable ExecutorService indexExecutor;
    private final LocaleProvider localeProvider;
    /** The locale of the indexed option labels. */
    private volatile Locale indexLocale;
    private volatile ConcurrentHashMap<String, IndexedItem> index = new ConcurrentHashMap<>();
    private volatile boolean active = true;
    /**
     * Held for reading around every embedder call, so that {@link #deactivate()} can wait for in-flight embeddings
     * before the native embedder session is closed.
     */
    private final ReentrantReadWriteLock embedderLock = new ReentrantReadWriteLock();
    private final Runnable accessChangeListener = this::onItemAccessChanged;
    private final AtomicBoolean accessReconciliationPending = new AtomicBoolean();
    private final AtomicBoolean localeRebuildPending = new AtomicBoolean();

    /**
     * Holds the item name rather than the item, as the registry replaces the item instance on updates and the old
     * instance no longer receives state updates.
     *
     * @param groundingTokens target tokens excluding location tokens, i.e. the words that name what the item is
     * @param namingTokens label and tag tokens excluding location tokens
     * @param labelTokens label tokens excluding location tokens
     */
    private record IndexedItem(String itemName, String documentText, float[] embedding, Set<String> locationTokens,
            Set<String> targetTokens, Set<String> groundingTokens, Set<String> namingTokens, Set<String> labelTokens) {
    }

    public record ScoredItem(Item item, float score, String documentText) {
    }

    public SemanticItemIndex(ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry,
            ItemPermissionResolver itemPermissionResolver, TextEmbedder embedder,
            @Nullable ExecutorService indexExecutor, LocaleProvider localeProvider) {
        this.itemRegistry = itemRegistry;
        this.semanticTagRegistry = semanticTagRegistry;
        this.itemPermissionResolver = itemPermissionResolver;
        this.embedder = embedder;
        this.indexExecutor = indexExecutor;
        this.localeProvider = localeProvider;
        this.indexLocale = LanguageRegistry.effectiveLocale(localeProvider.getLocale());
    }

    /**
     * Starts tracking item registry and item access changes and builds the index, waiting until it is built.
     * <p>
     * The listeners are registered first and the build is queued behind the changes they notify, so that no change
     * between reading the registry and registering the listeners gets lost.
     */
    public void activate() {
        itemRegistry.addRegistryChangeListener(this);
        itemPermissionResolver.addItemAccessChangeListener(accessChangeListener);
        ExecutorService executor = this.indexExecutor;
        if (executor == null) {
            rebuildIndex();
            return;
        }
        try {
            executor.submit(this::rebuildIndex).get();
        } catch (InterruptedException e) {
            // Initialization was cancelled, the caller checks whether it is still current
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to build the item index", e.getCause());
        }
    }

    /**
     * Rebuilds the index from all currently registered openHAB Items, with the option labels in the system locale, or
     * in English if the system locale is not supported. Must only be called from the index executor, or directly if
     * there is none.
     */
    public void rebuildIndex() {
        Locale locale = LanguageRegistry.effectiveLocale(localeProvider.getLocale());
        // Build a new index and swap it in, so concurrent searches never see a partially built index
        ConcurrentHashMap<String, IndexedItem> rebuilt = new ConcurrentHashMap<>();
        for (Item item : itemRegistry.getAll()) {
            if (!active) {
                return;
            }
            indexInto(rebuilt, item.getName(), locale);
        }
        indexLocale = locale;
        index = rebuilt;
        logger.debug("Indexed {} openHAB items in SemanticItemIndex", rebuilt.size());
    }

    /**
     * Stops tracking changes and marks this index inactive so pending async listener callbacks stop mutating or
     * invoking the embedder, and waits for embeddings in progress, after which the embedder may be closed.
     */
    public void deactivate() {
        active = false;
        itemRegistry.removeRegistryChangeListener(this);
        itemPermissionResolver.removeItemAccessChangeListener(accessChangeListener);
        embedderLock.writeLock().lock();
        embedderLock.writeLock().unlock();
        index.clear();
    }

    /**
     * @return the locale the items are indexed in
     */
    public Locale locale() {
        return indexLocale;
    }

    public int size() {
        return index.size();
    }

    /**
     * Serializes an openHAB Item and its Semantic Model hierarchy (up to 3 parent group levels) into a descriptive
     * document string, including localized {@link StateDescription} and {@link CommandDescription} options.
     *
     * @param item item to serialize
     * @param itemRegistry registry for resolving parent groups
     * @param semanticTagRegistry semantic tag registry for resolving custom/default semantic tags
     * @param locale locale used when reading {@link StateDescription} and {@link CommandDescription}
     * @return serialized semantic description
     */
    public static String serializeItem(Item item, ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry,
            @Nullable Locale locale) {
        return describeItem(item, itemRegistry, semanticTagRegistry, locale).text();
    }

    private static ItemDocument describeItem(Item item, ItemRegistry itemRegistry,
            SemanticTagRegistry semanticTagRegistry, @Nullable Locale locale) {
        LinkedHashSet<String> locations = new LinkedHashSet<>();
        LinkedHashSet<String> equipment = new LinkedHashSet<>();
        Set<String> visited = new HashSet<>();
        visited.add(item.getName());

        traverseParentGroups(itemRegistry, semanticTagRegistry, item.getGroupNames(), 1, locations, equipment, visited);

        String label = item.getLabel();
        String point = (label != null && !label.isBlank()) ? label.trim() : item.getName();
        List<String> tags = item.getTags().stream().sorted().toList();
        return new ItemDocument(item.getName(), List.copyOf(locations), List.copyOf(equipment), point, item.getType(),
                tags, List.copyOf(collectDescriptionOptions(item, locale)));
    }

    /**
     * The semantic description of an item, from which both the embedded document text and the tokens for lexical
     * matching are derived.
     *
     * @param locations labels of the parent Location groups, nearest first
     * @param equipment labels of the parent Equipment groups, nearest first
     * @param point the item label, or the item name if it has no label
     * @param options state and command option labels
     */
    private record ItemDocument(String itemName, List<String> locations, List<String> equipment, String point,
            String type, List<String> tags, List<String> options) {

        String text() {
            StringBuilder sb = new StringBuilder();
            sb.append("Location: ").append(locations.isEmpty() ? "General" : String.join(", ", locations))
                    .append(" | Equipment: ").append(equipment.isEmpty() ? "Standalone" : String.join(", ", equipment))
                    .append(" | Point: ").append(point).append(" | Type: ").append(type).append(" | Semantic Tags: ")
                    .append(String.join(", ", tags));
            if (!options.isEmpty()) {
                sb.append(" | Options: ").append(String.join(", ", options));
            }
            return sb.toString();
        }

        Set<String> locationTokens() {
            Set<String> tokens = new HashSet<>();
            locations.forEach(location -> tokenizeInto(null, location, tokens));
            return Set.copyOf(tokens);
        }

        /**
         * Collects the words naming what the item is: its name, equipment, point label, type, and semantic tags.
         * Option labels are values, not names, and are left out.
         */
        Set<String> targetTokens() {
            Set<String> tokens = new HashSet<>(namingTokens());
            tokenizeInto(null, itemName, tokens);
            equipment.forEach(name -> tokenizeInto(null, name, tokens));
            tokenizeInto(null, type, tokens);
            return Set.copyOf(tokens);
        }

        /**
         * Collects the words that name the item itself: its point label and semantic tags.
         */
        Set<String> namingTokens() {
            Set<String> tokens = new HashSet<>();
            tokenizeInto(null, point, tokens);
            tags.forEach(tag -> tokenizeInto(null, tag, tokens));
            return Set.copyOf(tokens);
        }
    }

    private static void traverseParentGroups(ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry,
            List<String> groupNames, int depth, Set<String> locations, Set<String> equipment, Set<String> visited) {
        if (depth > MAX_GROUP_DEPTH || groupNames.isEmpty()) {
            return;
        }
        for (String groupName : groupNames) {
            if (!visited.add(groupName)) {
                continue;
            }
            Item group = itemRegistry.get(groupName);
            if (group == null) {
                continue;
            }
            String groupLabel = group.getLabel();
            String displayName = groupLabel != null && !groupLabel.isBlank() ? groupLabel.trim() : group.getName();
            if (isLocationItem(group, semanticTagRegistry)) {
                locations.add(displayName);
            } else if (isEquipmentItem(group, semanticTagRegistry)) {
                equipment.add(displayName);
            }
            traverseParentGroups(itemRegistry, semanticTagRegistry, group.getGroupNames(), depth + 1, locations,
                    equipment, visited);
        }
    }

    private static Set<String> collectDescriptionOptions(Item item, @Nullable Locale locale) {
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        StateDescription stateDesc = item.getStateDescription(locale);
        if (stateDesc != null) {
            for (StateOption option : stateDesc.getOptions()) {
                String label = option.getLabel();
                if (label != null && !label.isBlank()) {
                    labels.add(label.trim());
                } else if (!option.getValue().isBlank()) {
                    labels.add(option.getValue().trim());
                }
            }
        }
        CommandDescription cmdDesc = item.getCommandDescription(locale);
        if (cmdDesc != null) {
            for (CommandOption option : cmdDesc.getCommandOptions()) {
                String label = option.getLabel();
                if (label != null && !label.isBlank()) {
                    labels.add(label.trim());
                } else if (!option.getCommand().isBlank()) {
                    labels.add(option.getCommand().trim());
                }
            }
        }
        return labels;
    }

    /**
     * Searches the live index for items matching the parsed utterance, filtered by intent compatibility and ranked by
     * embedding similarity boosted by location/target metadata overlap.
     * <p>
     * Returns no match unless the utterance names the item's device or property (location words alone do not count)
     * and identifies a single item: if another candidate matches the utterance words at least as well, the request is
     * ambiguous and rejected to prevent a wrong item being controlled.
     * <p>
     * If the speaker's location is known, items in that location that match the requested device are preferred. A
     * spoken location or an "all" request overrides the location. If the spoken location matches several rooms, e.g.
     * "the office" with a front and a back office, the speaker's location decides. Words of the floor around the
     * speaker's location name other rooms too and do not count. A spoken "this room" or "here" limits the request to
     * the speaker's location: it is rejected if nothing there matches or the location is unknown.
     *
     * @param parsed Stage 1 extraction result
     * @param rawUtterance original user utterance, used for lexical matching and when device/location slots are missing
     * @param locale active user utterance locale
     * @param topK maximum results for normal single-target queries
     * @param speakerLocation location group item of the speaker, if known
     * @return descending score-sorted matches, with the selected item first
     */
    public List<ScoredItem> search(ParsedUtterance parsed, @Nullable String rawUtterance, Locale locale, int topK,
            @Nullable String speakerLocation) {
        Intent intent = parsed.intent();
        if (intent == null) {
            return List.of();
        }
        checkLocale();
        String rawLocation = parsed.location();
        String requiredLocation = null;
        Set<String> speakerRoomTokens = new HashSet<>();
        if (rawLocation != null && LanguageRegistry.forLocale(locale).namesSpeakerRoom(rawLocation,
                rawUtterance != null ? rawUtterance : rawLocation)) {
            // Never falls back to other locations, as the request explicitly targets the speaker's location
            if (speakerLocation == null) {
                return List.of();
            }
            requiredLocation = speakerLocation;
            tokenizeInto(locale, rawLocation, speakerRoomTokens);
            rawLocation = null;
        }
        String rawDevice = parsed.device();
        String targetPart = rawDevice != null && !rawDevice.isBlank() ? rawDevice.trim()
                : (rawUtterance != null ? rawUtterance.trim() : "");
        String queryText = rawLocation != null && !rawLocation.isBlank()
                ? "Location: " + rawLocation.trim() + " | Target: " + targetPart
                : targetPart;
        float[] queryVector;
        embedderLock.readLock().lock();
        try {
            if (!active) {
                return List.of();
            }
            queryVector = embedder.embedQuery(queryText);
        } finally {
            embedderLock.readLock().unlock();
        }

        Set<String> queryLocationTokens = rawLocation != null && !rawLocation.isBlank()
                ? tokenizeQuery(locale, rawLocation)
                : Set.of();
        Set<String> queryTargetTokens = without(rawDevice != null && !rawDevice.isBlank()
                ? tokenizeQuery(locale, rawDevice)
                : (rawUtterance != null && !rawUtterance.isBlank() ? tokenizeQuery(locale, rawUtterance) : Set.of()),
                speakerRoomTokens);
        Set<String> utteranceTieTokens = Set.of();
        if (rawDevice != null && !rawDevice.isBlank() && rawUtterance != null && !rawUtterance.isBlank()) {
            Set<String> extra = new HashSet<>(tokenizeQuery(locale, rawUtterance));
            extra.removeAll(queryTargetTokens);
            extra.removeAll(queryLocationTokens);
            extra.removeAll(speakerRoomTokens);
            utteranceTieTokens = Set.copyOf(extra);
        }
        // Embedding similarity alone cannot reject out-of-domain utterances (unrelated text still scores high cosine
        // similarity), so a candidate must share at least one word naming its device or property with the utterance.
        List<QueryTerm> queryTerms = extractQueryTerms(locale, intent, rawDevice, rawLocation, rawUtterance).stream()
                .filter(term -> !speakerRoomTokens.contains(term.token())).toList();
        if (queryTerms.stream().noneMatch(QueryTerm::names)) {
            return List.of();
        }
        List<QueryTerm> locationTerms = rawLocation != null ? extractQueryTerms(locale, intent, null, rawLocation, null)
                : List.of();
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        // "Thermostat" is a temperature, not the color temperature of a light
        boolean temperatureByRelatedWord = queryTerms.stream()
                .noneMatch(term -> language.namesTemperature(term.token()))
                && queryTerms.stream().filter(term -> !term.actionWord()).flatMap(term -> term.alternatives().stream())
                        .flatMap(List::stream).anyMatch(language::namesTemperature);
        String rawValue = parsed.value();
        boolean isColorValue = rawValue != null && !rawValue.isBlank() && language.parseColor(rawValue) != null;
        // The value of a relative change is the amount, which must fit the item's unit just as an absolute value
        QuantityType<?> valueQuantity = rawValue != null
                && (intent == Intent.SET_VALUE || intent == Intent.INCREASE || intent == Intent.DECREASE)
                        ? CommandMapper.parseQuantity(language.normalizeValue(rawValue))
                        : null;
        String preferredLocation = parsed.isAllScope() ? null : speakerLocation;
        List<QueryTerm> deviceTerms = List.of();
        Set<String> outerLocationTokens = Set.of();
        if (preferredLocation != null) {
            outerLocationTokens = outerLocationTokens(preferredLocation);
            // The device slot may miss words such as "outside" in "outside light". All words but the value count.
            Set<String> valueTokens = new HashSet<>();
            if (rawValue != null) {
                tokenizeInto(locale, rawValue, valueTokens);
            }
            deviceTerms = queryTerms.stream().filter(term -> !valueTokens.contains(term.token())).toList();
        }

        List<Candidate> candidates = new ArrayList<>();
        for (IndexedItem indexed : index.values()) {
            Item item = itemRegistry.get(indexed.itemName());
            if (item == null) {
                // Removed, and the removal is still queued
                continue;
            }
            float targetEvidence = targetEvidence(queryTerms, indexed.groundingTokens());
            // A named location must be matched, by the item's location or its own name (e.g. "front door"), otherwise
            // an item elsewhere (or a group spanning all locations) would be controlled
            if (!locationTerms.isEmpty() && locationEvidence(locationTerms,
                    union(indexed.locationTokens(), indexed.targetTokens())) == 0.0f) {
                continue;
            }
            // Reading the options is slow. Only do it for the items the request names.
            boolean throughOption = targetEvidence > 0.0f && switchesThroughOption(intent, item, locale);
            if (!isAccessible(item) || !(isIntentCompatible(intent, item) || throughOption) || targetEvidence == 0.0f
                    || (isColorValue && intent == Intent.SET_VALUE
                            && !CoreItemFactory.COLOR.equals(ItemUtil.getMainItemType(item.getType())))
                    || !isValueUnitCompatible(valueQuantity, item)
                    || (temperatureByRelatedWord && isColorTemperature(item, language))
                    || (requiredLocation != null && !isBelowGroup(item, requiredLocation, Integer.MAX_VALUE))) {
                continue;
            }
            Set<String> itemTokens = union(indexed.targetTokens(), indexed.locationTokens());
            boolean fitsSpeakerLocation = preferredLocation != null
                    && isBelowGroup(item, preferredLocation, Integer.MAX_VALUE)
                    && unexplainedTerms(deviceTerms,
                            union(indexed.targetTokens(), without(indexed.locationTokens(), outerLocationTokens)))
                            .isEmpty();
            float score = dotProduct(queryVector, indexed.embedding());
            if (!queryLocationTokens.isEmpty()) {
                float locRatio = overlapRatio(queryLocationTokens, indexed.locationTokens());
                if (locRatio > 0.0f) {
                    score += 0.15f * locRatio;
                } else if (indexed.locationTokens().isEmpty()) {
                    score += 0.06f * overlapRatio(queryLocationTokens, indexed.targetTokens());
                }
            } else if (fitsSpeakerLocation) {
                // Scored like a spoken location to meet the same threshold as when the room is named
                score += 0.15f;
            }
            if (!queryTargetTokens.isEmpty()) {
                score += 0.12f * overlapRatio(queryTargetTokens, indexed.targetTokens());
            }
            if (!utteranceTieTokens.isEmpty()) {
                score += 0.06f * overlapRatio(utteranceTieTokens, indexed.targetTokens());
            }
            if (isColorValue && CoreItemFactory.COLOR.equals(ItemUtil.getMainItemType(item.getType()))) {
                score += 0.06f;
            }
            if (parsed.isAllScope() && item instanceof GroupItem groupItem && groupItem.getFunction() != null
                    && groupItem.getBaseItem() != null) {
                score += 0.05f;
            }
            int pointPreference = pointPreference(intent, item);
            score += 0.04f * pointPreference;
            candidates.add(new Candidate(new ScoredItem(item, score, indexed.documentText()), itemTokens,
                    targetEvidence, locationEvidence(queryTerms, indexed.locationTokens()),
                    coverage(queryTerms, indexed.labelTokens()), fitsSpeakerLocation, pointPreference, throughOption));
        }
        // Skip options of equipment that has its own on/off switch, e.g. a speaker's repeat mode. Keep the option if
        // the request names it.
        List<Candidate> switches = candidates.stream().filter(candidate -> !candidate.throughOption()).toList();
        candidates.removeIf(candidate -> candidate.throughOption() && switches.stream()
                .anyMatch(other -> equipmentOf(other.scored().item()).equals(equipmentOf(candidate.scored().item()))
                        && other.targetEvidence() >= candidate.targetEvidence()
                        && other.labelCoverage() >= candidate.labelCoverage()));

        candidates.sort(Comparator.comparingDouble((Candidate c) -> c.scored().score()).reversed());
        if (candidates.isEmpty()) {
            return List.of();
        }

        if (parsed.isAllScope()) {
            List<Candidate> matches = resolveAllScopeMatches(candidates);
            if (intent == Intent.QUERY_STATE) {
                // As for a single item, every matched item must explain the whole question, otherwise a general
                // knowledge question such as "how warm are all the planets" would be answered with sensor values
                for (Candidate match : matches) {
                    List<String> unexplained = unexplainedTerms(queryTerms, match.itemTokens());
                    if (!unexplained.isEmpty()) {
                        logger.debug("Rejecting state query '{}' as {} does not explain {}", rawUtterance,
                                match.scored().item().getName(), unexplained);
                        return List.of();
                    }
                }
            }
            return matches.stream().map(Candidate::scored).toList();
        }

        List<Candidate> selectable = candidates;
        if (requiredLocation != null) {
            // Without the fallback to other locations, an item explaining only part of the device, e.g. the ceiling
            // light for "the porch light here", would be the only candidate left
            selectable = candidates.stream().filter(Candidate::fitsSpeakerLocation).toList();
            if (selectable.isEmpty()) {
                logger.debug("Rejecting '{}' as no item in the speaker's location fits", rawUtterance);
                return List.of();
            }
        } else if (queryLocationTokens.isEmpty()) {
            // Items fitting the speaker's location are selected as if it had been named
            List<Candidate> fitting = candidates.stream().filter(Candidate::fitsSpeakerLocation).toList();
            if (!fitting.isEmpty()) {
                selectable = fitting;
            }
        }
        Candidate best = selectLexicallyBest(selectable);
        if (best == null) {
            logger.debug("Rejecting ambiguous match for '{}': {}", rawUtterance,
                    selectable.stream().limit(3).map(c -> c.scored().item().getName()).toList());
            return List.of();
        }
        if (intent == Intent.QUERY_STATE) {
            // A state query must be about the item as a whole: in "how much electricity does a power plant produce" or
            // "how warm is the sun", words remain that the item does not explain, so the question is about something
            // else, e.g. general knowledge
            List<String> unexplained = unexplainedTerms(queryTerms, best.itemTokens());
            if (!unexplained.isEmpty()) {
                logger.debug("Rejecting state query '{}' as {} does not explain {}", rawUtterance,
                        best.scored().item().getName(), unexplained);
                return List.of();
            }
        }
        List<ScoredItem> result = new ArrayList<>();
        result.add(best.scored());
        for (Candidate candidate : candidates) {
            if (result.size() >= Math.max(1, topK)) {
                break;
            }
            if (!candidate.equals(best)) {
                result.add(candidate.scored());
            }
        }
        return List.copyOf(result);
    }

    /**
     * Returns all items in the location that accept the intent and whose own label or tags name the device. Their
     * equipment, name and type do not count. Other device words must name its location. Words of the floor around the
     * location name other rooms too and do not count. Measurements, status and color
     * temperature points are left out. So are items that voice control may not change.
     * <p>
     * A relative change or a new value applies to the setpoints among the matches if there are any. Of the points of
     * one
     * equipment, it applies to the ones whose labels the device word covers best, e.g. "Volume" rather than "Slave
     * Volume" of a speaker. A new value only applies to items that take a number. A relative change leaves out items
     * with an unknown state. There is nothing to change them relative to.
     * <p>
     * As for "all" requests, the matched items are commanded rather than a group containing them. Such a group may
     * contain other items too. A group is only returned if none of its members matches, e.g. because they have no
     * label.
     *
     * @param device word naming the items, or {@code null} to select them by the intent alone
     * @param location location group item
     */
    public List<Item> findInLocation(Intent intent, @Nullable String device, Locale locale, String location) {
        checkLocale();
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        List<QueryTerm> deviceTerms = device != null ? extractQueryTerms(locale, intent, device, null, null)
                : List.of();
        boolean temperature = device != null && language.namesTemperature(device);
        boolean relative = intent == Intent.INCREASE || intent == Intent.DECREASE;
        Set<String> outerLocationTokens = outerLocationTokens(location);
        Map<Item, Float> coverageByItem = new LinkedHashMap<>();
        for (IndexedItem indexed : index.values()) {
            Item item = itemRegistry.get(indexed.itemName());
            if (item == null || !isBelowGroup(item, location, Integer.MAX_VALUE) || !isIntentCompatible(intent, item)
                    || itemPermissionResolver.getPermission(item) != ItemPermission.READ_WRITE
                    || item.getTags().contains("Measurement") || item.getTags().contains("Status")
                    || isColorTemperature(item, language) || (!temperature && isLabeledTemperature(item, language))
                    || (relative && item.getState() instanceof UnDefType)
                    || (intent == Intent.SET_VALUE && !acceptsNumber(item))
                    || (device != null
                            && (targetEvidence(deviceTerms, indexed.namingTokens()) == 0.0f
                                    || !unexplainedTerms(deviceTerms,
                                            union(indexed.namingTokens(),
                                                    without(indexed.locationTokens(), outerLocationTokens)))
                                            .isEmpty()))) {
                continue;
            }
            coverageByItem.put(item, coverage(deviceTerms, indexed.labelTokens()));
        }
        if (relative || intent == Intent.SET_VALUE) {
            // E.g. "Heat Setpoint" rather than "Temperature Calibration"
            if (coverageByItem.keySet().stream().anyMatch(SemanticItemIndex::isSetpoint)) {
                coverageByItem.keySet().removeIf(item -> !isSetpoint(item));
            }
            Map<String, Float> bestByEquipment = new HashMap<>();
            coverageByItem.forEach((item, coverage) -> bestByEquipment.merge(equipmentOf(item), coverage, Math::max));
            coverageByItem.entrySet()
                    .removeIf(entry -> !entry.getValue().equals(bestByEquipment.get(equipmentOf(entry.getKey()))));
        }
        Set<Item> matches = coverageByItem.keySet();
        return matches.stream()
                .filter(item -> !(item instanceof GroupItem group)
                        || matches.stream().noneMatch(member -> isBelowGroup(member, group.getName(), MAX_GROUP_DEPTH)))
                .toList();
    }

    /**
     * Returns the name of the equipment the item is a point of, or the item's own name if it is none.
     */
    private String equipmentOf(Item item) {
        for (String groupName : item.getGroupNames()) {
            Item group = itemRegistry.get(groupName);
            if (group != null && isEquipmentItem(group, semanticTagRegistry)) {
                return groupName;
            }
        }
        return item.getName();
    }

    private static boolean isSetpoint(Item item) {
        return item.getTags().contains("Setpoint");
    }

    private static boolean acceptsNumber(Item item) {
        Item effective = resolveEffectiveItem(item);
        return effective != null && effective.getAcceptedCommandTypes().stream()
                .anyMatch(type -> type == PercentType.class || type == DecimalType.class || type == QuantityType.class);
    }

    private static boolean isColorTemperature(Item item, LanguageSupport language) {
        String label = item.getLabel();
        return item.getTags().contains("ColorTemperature") || (label != null && language.namesColorTemperature(label));
    }

    /**
     * The color temperature of a light is often labeled with an abbreviation only, e.g. "Hue Lamp 1 Temp". Setpoints
     * have such labels too. This check therefore does not apply when the device is a temperature.
     */
    private static boolean isLabeledTemperature(Item item, LanguageSupport language) {
        String label = item.getLabel();
        return label != null && language.namesTemperature(label);
    }

    /**
     * @param itemTokens target and location tokens of the item
     * @param fitsSpeakerLocation whether the item is in the speaker's location and explains every device word
     * @param throughOption whether the item is switched on or off through one of its options
     */
    private record Candidate(ScoredItem scored, Set<String> itemTokens, float targetEvidence, float locationEvidence,
            float labelCoverage, boolean fitsSpeakerLocation, int pointPreference, boolean throughOption) {

        /**
         * Compares the lexical evidence. Ties are broken by the speaker's location, then by the point type.
         */
        boolean matchesAtLeastAsWellAs(Candidate other) {
            boolean lexicallyAtLeast = targetEvidence >= other.targetEvidence
                    && locationEvidence >= other.locationEvidence && labelCoverage >= other.labelCoverage;
            boolean lexicallyEqual = targetEvidence == other.targetEvidence
                    && locationEvidence == other.locationEvidence && labelCoverage == other.labelCoverage;
            if (!lexicallyEqual) {
                return lexicallyAtLeast;
            }
            if (fitsSpeakerLocation != other.fitsSpeakerLocation) {
                return fitsSpeakerLocation;
            }
            return pointPreference >= other.pointPreference;
        }

        boolean dominates(Candidate other) {
            return matchesAtLeastAsWellAs(other) && !other.matchesAtLeastAsWellAs(this);
        }
    }

    /**
     * An utterance word with the alternative phrases it may refer to (see {@link LanguageSupport#synonyms}). Action,
     * query, and scope keywords never name a target themselves, but their synonyms may (e.g. "warmer" names a
     * temperature).
     */
    private record QueryTerm(String token, Set<List<String>> alternatives, boolean actionWord) {

        boolean names() {
            return !actionWord || !alternatives.isEmpty();
        }

        boolean hitsExactly(Set<String> itemTokens) {
            return !actionWord && itemTokens.contains(token);
        }

        boolean hitsAny(Set<String> itemTokens) {
            return hitsExactly(itemTokens)
                    || alternatives.stream().flatMap(List::stream).anyMatch(itemTokens::contains);
        }

        /**
         * Scores 1 for an exact hit, otherwise up to 0.5 by the fraction of an alternative's words found, so that
         * "living room" prefers "Living Room" over another "... Room". Alternatives are interchangeable,
         * so only the best one counts unless {@code combineAlternatives} is set: a location matching several
         * alternatives (e.g. a word translated as both "cellar" and "basement") is more specific.
         */
        float match(Set<String> itemTokens, boolean combineAlternatives) {
            if (hitsExactly(itemTokens)) {
                return 1.0f;
            }
            float best = 0.0f;
            float sum = 0.0f;
            for (List<String> alternative : alternatives) {
                float fraction = (float) alternative.stream().filter(itemTokens::contains).count() / alternative.size();
                best = Math.max(best, fraction);
                sum += fraction;
            }
            return 0.5f * (combineAlternatives ? sum : best);
        }
    }

    /**
     * Starts from the best embedding match and moves to any candidate that matches the utterance words strictly
     * better. Returns {@code null} if another candidate matches at least as well as the selected one: the ranking
     * then only reflects embedding noise and the utterance does not identify a single item.
     */
    private static @Nullable Candidate selectLexicallyBest(List<Candidate> sortedCandidates) {
        Candidate best = sortedCandidates.getFirst();
        for (Candidate candidate : sortedCandidates) {
            if (candidate.dominates(best)) {
                best = candidate;
            }
        }
        for (Candidate candidate : sortedCandidates) {
            if (!candidate.equals(best) && candidate.matchesAtLeastAsWellAs(best)) {
                return null;
            }
        }
        return best;
    }

    /**
     * Returns the utterance words, other than action words, that the item does not explain. The plural and singular
     * forms the tokenizer emits for a word count as one: "temperatures" is explained by a "Temperature" item.
     */
    private static List<String> unexplainedTerms(List<QueryTerm> queryTerms, Set<String> itemTokens) {
        Set<String> explained = new HashSet<>();
        for (QueryTerm term : queryTerms) {
            if (term.actionWord() || term.hitsAny(itemTokens)) {
                explained.add(term.token());
            }
        }
        return queryTerms.stream().map(QueryTerm::token)
                .filter(token -> !explained.contains(token) && !explained.contains(singular(token))).toList();
    }

    /**
     * Sums how well the utterance words that may name a device or property match the given item tokens.
     */
    private static float targetEvidence(List<QueryTerm> queryTerms, Set<String> itemTokens) {
        float evidence = 0.0f;
        for (QueryTerm term : queryTerms) {
            if (term.names()) {
                evidence += term.match(itemTokens, false);
            }
        }
        return evidence;
    }

    private static float locationEvidence(List<QueryTerm> queryTerms, Set<String> itemTokens) {
        float evidence = 0.0f;
        for (QueryTerm term : queryTerms) {
            evidence += term.match(itemTokens, true);
        }
        return evidence;
    }

    /**
     * Returns the fraction of the item's (non-location) label words mentioned in the utterance.
     */
    private static float coverage(List<QueryTerm> queryTerms, Set<String> labelTokens) {
        if (labelTokens.isEmpty()) {
            return 0.0f;
        }
        long covered = labelTokens.stream()
                .filter(token -> queryTerms.stream().anyMatch(term -> term.hitsAny(Set.of(token)))).count();
        return (float) covered / labelTokens.size();
    }

    private static int pointPreference(Intent intent, Item item) {
        Set<String> tags = item.getTags();
        if (intent == Intent.QUERY_STATE) {
            return tags.contains("Measurement") || tags.contains("Status") ? 1 : 0;
        }
        if (tags.contains("Setpoint") || tags.contains("Control")) {
            return 1;
        }
        return tags.contains("Measurement") ? -1 : 0;
    }

    /**
     * Selects the items an "all" request applies to: a matched group with a group function on its own, otherwise all
     * candidates scoring close to the best one. The matched items are commanded directly rather than through a common
     * parent group, as such a group may contain more items, e.g. all lights of the house for "all kitchen lights".
     */
    private static List<Candidate> resolveAllScopeMatches(List<Candidate> sortedCandidates) {
        Candidate first = sortedCandidates.getFirst();
        if (first.scored().item() instanceof GroupItem groupItem && groupItem.getFunction() != null
                && groupItem.getBaseItem() != null) {
            return List.of(first);
        }

        float cutoff = first.scored().score() - ALL_SCOPE_SIMILARITY_MARGIN;
        List<Candidate> withinMargin = new ArrayList<>();
        for (Candidate candidate : sortedCandidates) {
            if (candidate.scored().score() < cutoff) {
                break;
            }
            withinMargin.add(candidate);
        }
        return withinMargin;
    }

    static boolean isIntentCompatible(Intent intent, Item item) {
        Item effective = resolveEffectiveItem(item);
        if (effective == null) {
            return false;
        }
        if (intent != Intent.QUERY_STATE && isReadOnlySensor(effective)) {
            return false;
        }
        String baseType = ItemUtil.getMainItemType(effective.getType());

        return switch (intent) {
            case TURN_ON, TURN_OFF ->
                effective.getAcceptedCommandTypes().contains(OnOffType.class) || CoreItemFactory.SWITCH.equals(baseType)
                        || CoreItemFactory.DIMMER.equals(baseType) || CoreItemFactory.COLOR.equals(baseType);
            case SET_VALUE -> CoreItemFactory.DIMMER.equals(baseType) || CoreItemFactory.ROLLERSHUTTER.equals(baseType)
                    || CoreItemFactory.NUMBER.equals(baseType) || CoreItemFactory.COLOR.equals(baseType)
                    || (CoreItemFactory.STRING.equals(baseType) && hasDescriptionOptions(effective))
                    || effective.getAcceptedCommandTypes().contains(PercentType.class)
                    || effective.getAcceptedCommandTypes().contains(DecimalType.class)
                    || effective.getAcceptedCommandTypes().contains(QuantityType.class)
                    || effective.getAcceptedCommandTypes().contains(HSBType.class);
            case INCREASE,
                    DECREASE ->
                CoreItemFactory.DIMMER.equals(baseType) || CoreItemFactory.ROLLERSHUTTER.equals(baseType)
                        || CoreItemFactory.NUMBER.equals(baseType)
                        || effective.getAcceptedCommandTypes().contains(IncreaseDecreaseType.class)
                        || effective.getAcceptedCommandTypes().contains(PercentType.class)
                        || effective.getAcceptedCommandTypes().contains(UpDownType.class)
                        || effective.getAcceptedCommandTypes().contains(DecimalType.class);
            case OPEN, CLOSE -> CoreItemFactory.ROLLERSHUTTER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(UpDownType.class);
            case STOP -> CoreItemFactory.ROLLERSHUTTER.equals(baseType) || CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(StopMoveType.class)
                    || effective.getAcceptedCommandTypes().contains(PlayPauseType.class);
            case TOGGLE -> CoreItemFactory.SWITCH.equals(baseType) || CoreItemFactory.DIMMER.equals(baseType)
                    || CoreItemFactory.COLOR.equals(baseType) || CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(OnOffType.class)
                    || effective.getAcceptedCommandTypes().contains(PlayPauseType.class);
            case PLAY, PAUSE -> CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(PlayPauseType.class);
            case NEXT, PREVIOUS -> CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(NextPreviousType.class);
            case QUERY_STATE -> true;
        };
    }

    /**
     * Rejects items that cannot take the unit of the spoken value, e.g. a percentage for a {@code Number:Temperature}
     * or a temperature for a {@code Dimmer}. Plain {@code Number} items take any unit.
     *
     * @param value spoken value with its unit, or {@code null} if it has none
     */
    static boolean isValueUnitCompatible(@Nullable QuantityType<?> value, Item item) {
        Item effective = resolveEffectiveItem(item);
        if (value == null || effective == null) {
            return true;
        }
        Unit<?> valueUnit = value.getUnit();
        if (effective instanceof NumberItem numberItem && numberItem.getDimension() != null) {
            Unit<?> itemUnit = numberItem.getUnit();
            return itemUnit == null || valueUnit.isCompatible(itemUnit) || valueUnit.inverse().isCompatible(itemUnit);
        }
        return CoreItemFactory.NUMBER.equals(effective.getType()) || valueUnit.isCompatible(Units.ONE);
    }

    /**
     * Free-text String items (e.g. a weather warning description) are informational; only String items offering
     * selectable options such as an input source are treated as settable by voice.
     */
    private static boolean hasDescriptionOptions(Item item) {
        CommandDescription commandDescription = item.getCommandDescription();
        if (commandDescription != null && !commandDescription.getCommandOptions().isEmpty()) {
            return true;
        }
        StateDescription stateDescription = item.getStateDescription();
        return stateDescription != null && !stateDescription.getOptions().isEmpty();
    }

    /**
     * Returns {@code true} if the item does not take ON or OFF but has an "Off" option, e.g. a thermostat. To be
     * turned on, it needs an "On" option too. A fan mode of "Auto" or "On" is not switched on and off.
     */
    private static boolean switchesThroughOption(Intent intent, Item item, Locale locale) {
        if ((intent != Intent.TURN_ON && intent != Intent.TURN_OFF) || isIntentCompatible(intent, item)) {
            return false;
        }
        Item effective = resolveEffectiveItem(item);
        return effective != null && !isReadOnlySensor(effective)
                && CommandMapper.matchOnOffOption(item, OnOffType.OFF, locale) != null
                && (intent == Intent.TURN_OFF || CommandMapper.matchOnOffOption(item, OnOffType.ON, locale) != null);
    }

    private static boolean isReadOnlySensor(Item item) {
        StateDescription stateDescription = item.getStateDescription();
        return stateDescription != null && stateDescription.isReadOnly();
    }

    /**
     * Items without a label are usually technical items that users do not address by voice. Inaccessible items are
     * not indexed; {@link #reconcileAccess()} keeps the index in sync with permission changes, and {@link #search}
     * checks access again, as it may change before the index is updated.
     */
    private boolean isIndexable(Item item) {
        String label = item.getLabel();
        if (label == null || label.isBlank() || !isAccessible(item) || CoreItemFactory.IMAGE.equals(item.getType())) {
            return false;
        }
        if (item instanceof GroupItem groupItem) {
            // Skip pure semantic container groups without a base item
            return groupItem.getBaseItem() != null;
        }
        return true;
    }

    private boolean isAccessible(Item item) {
        return itemPermissionResolver.isAccessible(item);
    }

    private void indexSingleItem(String itemName) {
        indexInto(index, itemName, indexLocale);
    }

    /**
     * Indexes the item currently registered under the given name, or removes it from the index if it is not
     * registered or not indexable (anymore), e.g. because it has become inaccessible. The item is looked up when the
     * queued task runs rather than taken from the change notification, so an outdated instance is never indexed.
     */
    private void indexInto(ConcurrentHashMap<String, IndexedItem> target, String itemName, Locale locale) {
        if (!active) {
            return;
        }
        Item item = itemRegistry.get(itemName);
        if (item == null) {
            target.remove(itemName);
            return;
        }
        String label = item.getLabel();
        if (label == null || label.isBlank()) {
            logger.debug("Not indexing item '{}' as it has no label", itemName);
            target.remove(itemName);
            return;
        }
        if (!isIndexable(item)) {
            target.remove(itemName);
            return;
        }
        embedderLock.readLock().lock();
        try {
            if (!active) {
                return;
            }
            ItemDocument document = describeItem(item, itemRegistry, semanticTagRegistry, locale);
            String docText = document.text();
            String title = label.trim();
            float[] embedding = embedder.embedDocument(title, docText);
            Set<String> locationTokens = document.locationTokens();
            Set<String> targetTokens = document.targetTokens();
            Set<String> groundingTokens = new HashSet<>(targetTokens);
            groundingTokens.removeAll(locationTokens);
            Set<String> namingTokens = new HashSet<>(document.namingTokens());
            namingTokens.removeAll(locationTokens);
            Set<String> labelTokens = new HashSet<>();
            tokenizeInto(null, title, labelTokens);
            labelTokens.removeAll(locationTokens);
            target.put(itemName, new IndexedItem(itemName, docText, embedding, locationTokens, targetTokens,
                    Set.copyOf(groundingTokens), Set.copyOf(namingTokens), Set.copyOf(labelTokens)));
        } catch (RuntimeException e) {
            // Do not keep a stale entry for an item that could not be reindexed
            target.remove(item.getName());
            logger.debug("Failed indexing item '{}': {}", item.getName(), e.getMessage());
        } finally {
            embedderLock.readLock().unlock();
        }
    }

    private boolean isSemanticGroup(Item item) {
        return item instanceof GroupItem
                && (isLocationItem(item, semanticTagRegistry) || isEquipmentItem(item, semanticTagRegistry));
    }

    /**
     * Returns the words of the locations the given location is in, e.g. "ground floor" for a living room. Such words
     * name other rooms too. Words of the location's own label are left out.
     */
    private Set<String> outerLocationTokens(String location) {
        Item group = itemRegistry.get(location);
        if (group == null) {
            return Set.of();
        }
        Set<String> outerLocations = new LinkedHashSet<>();
        traverseParentGroups(itemRegistry, semanticTagRegistry, group.getGroupNames(), 1, outerLocations,
                new HashSet<>(), new HashSet<>(Set.of(location)));
        Set<String> tokens = new HashSet<>();
        outerLocations.forEach(label -> tokenizeInto(null, label, tokens));
        String label = group.getLabel();
        Set<String> ownTokens = new HashSet<>();
        tokenizeInto(null, label != null && !label.isBlank() ? label : location, ownTokens);
        tokens.removeAll(ownTokens);
        return tokens;
    }

    /**
     * Reindexes the indexed items whose documents name the given group as Location or Equipment. The items are found
     * by their group names, as the item registry removes all members from a group before notifying its removal or
     * update.
     */
    private void reindexItemsBelow(String groupName) {
        for (String itemName : List.copyOf(index.keySet())) {
            if (!active) {
                return;
            }
            Item item = itemRegistry.get(itemName);
            if (item == null) {
                index.remove(itemName);
            } else if (isBelowGroup(item, groupName, MAX_GROUP_DEPTH)) {
                indexSingleItem(itemName);
            }
        }
    }

    private boolean isBelowGroup(Item item, String groupName, int maxDepth) {
        Set<String> visited = new HashSet<>();
        List<String> layer = item.getGroupNames();
        for (int depth = 1; depth <= maxDepth && !layer.isEmpty(); depth++) {
            List<String> nextLayer = new ArrayList<>();
            for (String name : layer) {
                if (name.equals(groupName)) {
                    return true;
                }
                Item group = itemRegistry.get(name);
                if (visited.add(name) && group != null) {
                    nextLayer.addAll(group.getGroupNames());
                }
            }
            layer = nextLayer;
        }
        return false;
    }

    /**
     * Indexes items that have become accessible and removes items that have become inaccessible, without
     * re-embedding the unchanged items.
     */
    private void reconcileAccess() {
        for (Item item : itemRegistry.getAll()) {
            if (!active) {
                return;
            }
            if (index.containsKey(item.getName()) != isIndexable(item)) {
                indexSingleItem(item.getName());
            }
        }
    }

    private void onItemAccessChanged() {
        // The resolver notifies about every item registry change, so coalesce the notifications of a burst
        if (accessReconciliationPending.compareAndSet(false, true)) {
            dispatchAsync(() -> {
                accessReconciliationPending.set(false);
                reconcileAccess();
            });
        }
    }

    /**
     * Rebuilds the index when the system locale has changed, as the option labels are indexed in that locale. The
     * {@link LocaleProvider} does not notify changes, so this is checked on each search and by the interpreter.
     */
    public void checkLocale() {
        if (!LanguageRegistry.effectiveLocale(localeProvider.getLocale()).equals(indexLocale)
                && localeRebuildPending.compareAndSet(false, true)) {
            dispatchAsync(() -> {
                try {
                    rebuildIndex();
                } finally {
                    localeRebuildPending.set(false);
                }
            });
        }
    }

    private void dispatchAsync(Runnable task) {
        if (!active) {
            return;
        }
        ExecutorService executor = this.indexExecutor;
        if (executor != null) {
            try {
                executor.execute(() -> {
                    if (active) {
                        task.run();
                    }
                });
            } catch (RejectedExecutionException e) {
                // The executor is shut down on deactivation, which may race a registry notification
                logger.debug("Dropping index update as the index executor is shut down");
            }
        } else {
            task.run();
        }
    }

    @Override
    public void added(Item element) {
        dispatchAsync(() -> {
            indexSingleItem(element.getName());
            if (isSemanticGroup(element)) {
                reindexItemsBelow(element.getName());
            }
        });
    }

    @Override
    public void removed(Item element) {
        // Queued like all mutations, so that an indexing task queued before cannot add the item again
        dispatchAsync(() -> {
            index.remove(element.getName());
            if (isSemanticGroup(element)) {
                // The members stay indexed, but their documents must no longer name the removed group
                reindexItemsBelow(element.getName());
            }
        });
    }

    @Override
    public void updated(Item oldElement, Item element) {
        dispatchAsync(() -> {
            indexSingleItem(element.getName());
            // A group that is no longer semantic must be removed from its members' documents as well
            if (isSemanticGroup(oldElement) || isSemanticGroup(element)) {
                reindexItemsBelow(element.getName());
            }
        });
    }

    @Override
    public void allItemsChanged(Collection<String> oldItemNames) {
        dispatchAsync(this::rebuildIndex);
    }

    public static @Nullable Item resolveEffectiveItem(Item item) {
        if (item instanceof GroupItem groupItem) {
            return groupItem.getBaseItem();
        }
        return item;
    }

    private static boolean isLocationItem(Item item, SemanticTagRegistry semanticTagRegistry) {
        return hasSemanticTag(item, semanticTagRegistry, Location.class);
    }

    private static boolean isEquipmentItem(Item item, SemanticTagRegistry semanticTagRegistry) {
        return hasSemanticTag(item, semanticTagRegistry, Equipment.class);
    }

    private static boolean hasSemanticTag(Item item, SemanticTagRegistry semanticTagRegistry,
            Class<? extends Tag> type) {
        for (String tag : item.getTags()) {
            Class<? extends Tag> tagClass = semanticTagRegistry.getTagClassById(tag);
            if (tagClass != null && type.isAssignableFrom(tagClass)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Splits the device slot, location slot, and full utterance into words with their synonym expansions (and, for
     * state queries, property adjectives such as "warm").
     */
    private static List<QueryTerm> extractQueryTerms(Locale locale, Intent intent, @Nullable String device,
            @Nullable String location, @Nullable String utterance) {
        Set<String> rawTokens = new LinkedHashSet<>();
        if (device != null) {
            tokenizeInto(locale, device, rawTokens);
        }
        if (location != null) {
            tokenizeInto(locale, location, rawTokens);
        }
        if (utterance != null) {
            tokenizeInto(locale, utterance, rawTokens);
        }
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        List<QueryTerm> terms = new ArrayList<>(rawTokens.size());
        for (String token : rawTokens) {
            Set<List<String>> alternatives = new HashSet<>(language.synonyms(token, intent == Intent.QUERY_STATE));
            alternatives.remove(List.of(token));
            terms.add(new QueryTerm(token, Set.copyOf(alternatives), language.isActionWord(token)));
        }
        return terms;
    }

    private static Set<String> tokenizeQuery(Locale locale, String text) {
        Set<String> tokens = new HashSet<>();
        tokenizeInto(locale, text, tokens);
        return LanguageRegistry.forLocale(locale).expandSemanticTokens(Set.copyOf(tokens));
    }

    private static void tokenizeInto(@Nullable Locale stopWordLocale, String text, Set<String> target) {
        // Split camelCase boundaries (e.g. item names) in addition to keeping the words as written, as splitting
        // abbreviations such as "SoC" would lose them
        String spaced = text + " " + text.replaceAll("([a-z\\d])([A-Z])", "$1 $2");
        String[] parts = spaced.split("[^\\p{L}\\p{Nd}]+");
        for (String part : parts) {
            if (part.length() < 2) {
                continue;
            }
            String lower = part.toLowerCase(Locale.ROOT);
            if (stopWordLocale != null && LanguageRegistry.forLocale(stopWordLocale).isQueryStopWord(lower)) {
                continue;
            }
            target.add(lower);
            if (lower.length() > 3 && lower.endsWith("s")) {
                target.add(lower.substring(0, lower.length() - 1));
            }
        }
    }

    private static String singular(String token) {
        return token.length() > 3 && token.endsWith("s") ? token.substring(0, token.length() - 1) : token;
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> union = new HashSet<>(first);
        union.addAll(second);
        return union;
    }

    private static Set<String> without(Set<String> tokens, Set<String> removed) {
        Set<String> rest = new HashSet<>(tokens);
        rest.removeAll(removed);
        return rest;
    }

    private static float overlapRatio(Set<String> queryTokens, Set<String> itemTokens) {
        if (queryTokens.isEmpty() || itemTokens.isEmpty()) {
            return 0.0f;
        }
        int hits = 0;
        for (String token : queryTokens) {
            if (itemTokens.contains(token)) {
                hits++;
            }
        }
        return (float) hits / queryTokens.size();
    }

    private static float dotProduct(float[] a, float[] b) {
        int len = Math.min(a.length, b.length);
        double sum = 0.0;
        for (int i = 0; i < len; i++) {
            sum += (double) a[i] * b[i];
        }
        return (float) sum;
    }
}
