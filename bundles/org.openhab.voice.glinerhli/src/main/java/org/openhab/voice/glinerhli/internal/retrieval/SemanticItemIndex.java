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
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.ItemRegistryChangeListener;
import org.openhab.core.library.CoreItemFactory;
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
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.Location;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.Tag;
import org.openhab.core.types.CommandDescription;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;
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
    private static final List<String> TARGET_FIELD_PREFIXES = List.of("Equipment: ", "Point: ", "Type: ",
            "Semantic Tags: ");
    private static final float ALL_SCOPE_SIMILARITY_MARGIN = 0.05f;
    private static final Pattern TEMPERATURE_UNIT_PATTERN = Pattern.compile("°\\s*[CF]\\b");

    private final Logger logger = LoggerFactory.getLogger(SemanticItemIndex.class);
    private final ItemRegistry itemRegistry;
    private final SemanticTagRegistry semanticTagRegistry;
    private final ItemPermissionResolver itemPermissionResolver;
    private final TextEmbedder embedder;
    private final @Nullable ExecutorService indexExecutor;
    private final Locale indexLocale;
    private volatile ConcurrentHashMap<String, IndexedItem> index = new ConcurrentHashMap<>();
    private volatile boolean active = true;
    /**
     * Held for reading around every embedder call, so that {@link #deactivate()} can wait for in-flight embeddings
     * before the native embedder session is closed.
     */
    private final ReentrantReadWriteLock embedderLock = new ReentrantReadWriteLock();

    /**
     * @param groundingTokens target tokens excluding location tokens, i.e. the words that name what the item is
     * @param labelTokens label tokens excluding location tokens
     */
    public record IndexedItem(Item item, String documentText, float[] embedding, Set<String> locationTokens,
            Set<String> targetTokens, Set<String> groundingTokens, Set<String> labelTokens) {
    }

    public record ScoredItem(Item item, float score, String documentText) {
    }

    public SemanticItemIndex(ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry,
            ItemPermissionResolver itemPermissionResolver, TextEmbedder embedder,
            @Nullable ExecutorService indexExecutor, Locale indexLocale) {
        this.itemRegistry = itemRegistry;
        this.semanticTagRegistry = semanticTagRegistry;
        this.itemPermissionResolver = itemPermissionResolver;
        this.embedder = embedder;
        this.indexExecutor = indexExecutor;
        this.indexLocale = indexLocale;
    }

    /**
     * Performs an initial full rebuild of the index from all currently registered openHAB Items.
     */
    public void rebuildIndex() {
        // Build a new index and swap it in, so concurrent searches never see a partially built index
        ConcurrentHashMap<String, IndexedItem> rebuilt = new ConcurrentHashMap<>();
        for (Item item : itemRegistry.getAll()) {
            if (!active) {
                return;
            }
            indexInto(rebuilt, item);
        }
        index = rebuilt;
        logger.debug("Indexed {} openHAB items in SemanticItemIndex", rebuilt.size());
    }

    /**
     * Marks this index inactive so pending async listener callbacks stop mutating or invoking the embedder, and waits
     * for
     * embeddings in progress, after which the embedder may be closed.
     */
    public void deactivate() {
        active = false;
        embedderLock.writeLock().lock();
        embedderLock.writeLock().unlock();
        index.clear();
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
        LinkedHashSet<String> locations = new LinkedHashSet<>();
        LinkedHashSet<String> equipment = new LinkedHashSet<>();
        Set<String> visited = new HashSet<>();
        visited.add(item.getName());

        traverseParentGroups(itemRegistry, semanticTagRegistry, item.getGroupNames(), 1, locations, equipment, visited);

        String locationStr = locations.isEmpty() ? "General" : String.join(", ", locations);
        String equipmentStr = equipment.isEmpty() ? "Standalone" : String.join(", ", equipment);
        String label = item.getLabel();
        String pointStr = (label != null && !label.isBlank()) ? label.trim() : item.getName();
        String tagsStr = item.getTags().stream().sorted().collect(Collectors.joining(", "));

        StringBuilder sb = new StringBuilder();
        sb.append("Location: ").append(locationStr).append(" | Equipment: ").append(equipmentStr).append(" | Point: ")
                .append(pointStr).append(" | Type: ").append(item.getType()).append(" | Semantic Tags: ")
                .append(tagsStr);

        Set<String> optionLabels = collectDescriptionOptions(item, locale);
        if (!optionLabels.isEmpty()) {
            sb.append(" | Options: ").append(String.join(", ", optionLabels));
        }
        return sb.toString();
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
     *
     * @param parsed Stage 1 extraction result
     * @param rawUtterance original user utterance, used for lexical matching and when device/location slots are missing
     * @param locale active user utterance locale
     * @param topK maximum results for normal single-target queries
     * @return descending score-sorted matches, with the selected item first
     */
    public List<ScoredItem> search(ParsedUtterance parsed, @Nullable String rawUtterance, Locale locale, int topK) {
        Intent intent = parsed.intent();
        if (intent == null) {
            return List.of();
        }
        String rawLocation = parsed.location();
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
        Set<String> queryTargetTokens = rawDevice != null && !rawDevice.isBlank() ? tokenizeQuery(locale, rawDevice)
                : (rawUtterance != null && !rawUtterance.isBlank() ? tokenizeQuery(locale, rawUtterance) : Set.of());
        Set<String> utteranceTieTokens = Set.of();
        if (rawDevice != null && !rawDevice.isBlank() && rawUtterance != null && !rawUtterance.isBlank()) {
            Set<String> extra = new HashSet<>(tokenizeQuery(locale, rawUtterance));
            extra.removeAll(queryTargetTokens);
            extra.removeAll(queryLocationTokens);
            utteranceTieTokens = Set.copyOf(extra);
        }
        // Embedding similarity alone cannot reject out-of-domain utterances (unrelated text still scores high cosine
        // similarity), so a candidate must share at least one word naming its device or property with the utterance.
        List<QueryTerm> queryTerms = extractQueryTerms(locale, intent, rawDevice, rawLocation, rawUtterance);
        if (queryTerms.stream().noneMatch(QueryTerm::names)) {
            return List.of();
        }
        List<QueryTerm> locationTerms = rawLocation != null ? extractQueryTerms(locale, intent, null, rawLocation, null)
                : List.of();
        String rawValue = parsed.value();
        boolean isColorValue = rawValue != null && !rawValue.isBlank()
                && LanguageRegistry.forLocale(locale).parseColor(rawValue) != null;
        String normalizedValue = rawValue != null && intent == Intent.SET_VALUE
                ? LanguageRegistry.forLocale(locale).normalizeValue(rawValue)
                : "";

        List<Candidate> candidates = new ArrayList<>();
        for (IndexedItem indexed : index.values()) {
            Item item = indexed.item();
            float targetEvidence = targetEvidence(queryTerms, indexed.groundingTokens());
            // A named location must be matched, by the item's location or its own name (e.g. "front door"), otherwise
            // an item elsewhere (or a group spanning all locations) would be controlled
            if (!locationTerms.isEmpty() && locationEvidence(locationTerms,
                    union(indexed.locationTokens(), indexed.targetTokens())) == 0.0f) {
                continue;
            }
            if (!isAccessible(item) || !isIntentCompatible(intent, item) || targetEvidence == 0.0f
                    || (isColorValue && intent == Intent.SET_VALUE && !CoreItemFactory.COLOR.equals(baseItemType(item)))
                    || !isValueUnitCompatible(normalizedValue, item)) {
                continue;
            }
            float score = dotProduct(queryVector, indexed.embedding());
            if (!queryLocationTokens.isEmpty()) {
                float locRatio = overlapRatio(queryLocationTokens, indexed.locationTokens());
                if (locRatio > 0.0f) {
                    score += 0.15f * locRatio;
                } else if (indexed.locationTokens().isEmpty()) {
                    score += 0.06f * overlapRatio(queryLocationTokens, indexed.targetTokens());
                }
            }
            if (!queryTargetTokens.isEmpty()) {
                score += 0.12f * overlapRatio(queryTargetTokens, indexed.targetTokens());
            }
            if (!utteranceTieTokens.isEmpty()) {
                score += 0.06f * overlapRatio(utteranceTieTokens, indexed.targetTokens());
            }
            if (isColorValue && CoreItemFactory.COLOR.equals(baseItemType(item))) {
                score += 0.06f;
            }
            if (parsed.isAllScope() && item instanceof GroupItem groupItem && groupItem.getFunction() != null
                    && groupItem.getBaseItem() != null) {
                score += 0.05f;
            }
            int pointPreference = pointPreference(intent, item);
            score += 0.04f * pointPreference;
            candidates.add(new Candidate(new ScoredItem(item, score, indexed.documentText()),
                    union(indexed.targetTokens(), indexed.locationTokens()), targetEvidence,
                    locationEvidence(queryTerms, indexed.locationTokens()), coverage(queryTerms, indexed.labelTokens()),
                    pointPreference));
        }

        candidates.sort(Comparator.comparingDouble((Candidate c) -> c.scored().score()).reversed());
        if (candidates.isEmpty()) {
            return List.of();
        }

        if (parsed.isAllScope()) {
            return resolveAllScopeMatches(candidates.stream().map(Candidate::scored).toList(), intent);
        }

        Candidate best = selectLexicallyBest(candidates);
        if (best == null) {
            logger.debug("Rejecting ambiguous match for '{}': {}", rawUtterance,
                    candidates.stream().limit(3).map(c -> c.scored().item().getName()).toList());
            return List.of();
        }
        if (intent == Intent.QUERY_STATE) {
            // A state query must be about the item as a whole: in "how much electricity does a power plant produce" or
            // "how warm is the sun", words remain that the item does not explain, so the question is about something
            // else, e.g. general knowledge
            List<String> unexplained = queryTerms.stream()
                    .filter(term -> !term.actionWord() && !term.hitsAny(best.itemTokens())).map(QueryTerm::token)
                    .toList();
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
     * @param itemTokens target and location tokens of the item
     */
    private record Candidate(ScoredItem scored, Set<String> itemTokens, float targetEvidence, float locationEvidence,
            float labelCoverage, int pointPreference) {

        /**
         * Compares the lexical evidence; the point type only decides between candidates named equally well.
         */
        boolean matchesAtLeastAsWellAs(Candidate other) {
            boolean lexicallyAtLeast = targetEvidence >= other.targetEvidence
                    && locationEvidence >= other.locationEvidence && labelCoverage >= other.labelCoverage;
            boolean lexicallyEqual = targetEvidence == other.targetEvidence
                    && locationEvidence == other.locationEvidence && labelCoverage == other.labelCoverage;
            return lexicallyAtLeast && (!lexicallyEqual || pointPreference >= other.pointPreference);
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
         * alternatives (e.g. "Keller" as both "cellar" and "basement") is more specific.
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

    private List<ScoredItem> resolveAllScopeMatches(List<ScoredItem> sortedCandidates, Intent intent) {
        ScoredItem first = sortedCandidates.getFirst();
        if (first.item() instanceof GroupItem groupItem && groupItem.getFunction() != null
                && groupItem.getBaseItem() != null) {
            return List.of(first);
        }

        float topScore = first.score();
        float cutoff = topScore - ALL_SCOPE_SIMILARITY_MARGIN;

        List<ScoredItem> withinMargin = new ArrayList<>();
        for (ScoredItem candidate : sortedCandidates) {
            if (candidate.score() >= cutoff) {
                withinMargin.add(candidate);
            } else {
                break;
            }
        }

        if (withinMargin.size() <= 1) {
            return withinMargin;
        }

        // Check if all matched leaf items share a single parent GroupItem with a GroupFunction and compatible base type
        Set<String> commonGroups = null;
        for (ScoredItem match : withinMargin) {
            if (match.item() instanceof GroupItem) {
                commonGroups = null;
                break;
            }
            Set<String> groups = new HashSet<>(match.item().getGroupNames());
            if (commonGroups == null) {
                commonGroups = groups;
            } else {
                commonGroups.retainAll(groups);
            }
        }

        if (commonGroups != null) {
            for (String groupName : commonGroups) {
                Item groupCandidate = itemRegistry.get(groupName);
                if (groupCandidate instanceof GroupItem groupItem && groupItem.getFunction() != null
                        && groupItem.getBaseItem() != null && isAccessible(groupItem)
                        && isIntentCompatible(intent, groupItem)) {
                    IndexedItem indexedGroup = index.get(groupItem.getName());
                    String doc = indexedGroup != null ? indexedGroup.documentText()
                            : serializeItem(groupItem, itemRegistry, semanticTagRegistry, indexLocale);
                    return List.of(new ScoredItem(groupItem, topScore, doc));
                }
            }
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
        String baseType = baseItemType(effective);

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

    // TODO: Use openHAB Core UoM?? Also, are there better ways of getting the Item's dimension??
    /**
     * Rejects items whose dimension cannot take the spoken unit, e.g. a percentage for a {@code Number:Temperature}.
     */
    private static boolean isValueUnitCompatible(String normalizedValue, Item item) {
        Item effective = resolveEffectiveItem(item);
        if (normalizedValue.isEmpty() || effective == null) {
            return true;
        }
        String type = effective.getType();
        String dimension = type.startsWith(CoreItemFactory.NUMBER + ":")
                ? type.substring(CoreItemFactory.NUMBER.length() + 1)
                : null;
        if (normalizedValue.endsWith("%")) {
            return dimension == null || "Dimensionless".equals(dimension);
        }
        if (TEMPERATURE_UNIT_PATTERN.matcher(normalizedValue).find()) {
            return CoreItemFactory.NUMBER.equals(type) || "Temperature".equals(dimension);
        }
        return true;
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

    private static boolean isReadOnlySensor(Item item) {
        StateDescription stateDescription = item.getStateDescription();
        return stateDescription != null && stateDescription.isReadOnly();
    }

    private boolean isIndexable(Item item) {
        // Items without a label are usually technical items that users do not address by voice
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

    private void indexSingleItem(Item item) {
        indexInto(index, item);
    }

    // TODO: How does this ensure that non-accesible Items are not indexed?
    private void indexInto(ConcurrentHashMap<String, IndexedItem> target, Item item) {
        if (!active) {
            return;
        }
        // Asynchronous reindexing may complete after the item was removed
        if (!isIndexable(item) || itemRegistry.get(item.getName()) == null) {
            target.remove(item.getName());
            return;
        }
        embedderLock.readLock().lock();
        try {
            if (!active) {
                return;
            }
            String docText = serializeItem(item, itemRegistry, semanticTagRegistry, indexLocale);
            // TODO: This will throw NPE, change this to early return with DEBUG log
            String title = Objects.requireNonNull(item.getLabel()).trim();
            float[] embedding = embedder.embedDocument(title, docText);
            Set<String> locationTokens = extractLocationTokens(docText);
            Set<String> targetTokens = extractTargetTokens(item.getName(), docText);
            Set<String> groundingTokens = new HashSet<>(targetTokens);
            groundingTokens.removeAll(locationTokens);
            Set<String> labelTokens = new HashSet<>();
            tokenizeInto(null, title, labelTokens);
            labelTokens.removeAll(locationTokens);
            target.put(item.getName(), new IndexedItem(item, docText, embedding, locationTokens, targetTokens,
                    Set.copyOf(groundingTokens), Set.copyOf(labelTokens)));
        } catch (RuntimeException e) {
            // Do not keep a stale entry for an item that could not be reindexed
            target.remove(item.getName());
            logger.debug("Failed indexing item '{}': {}", item.getName(), e.getMessage());
        } finally {
            embedderLock.readLock().unlock();
        }
    }

    private void reindexMembersIfSemanticGroup(Item item) {
        if (item instanceof GroupItem groupItem && (isLocationItem(groupItem, semanticTagRegistry)
                || isEquipmentItem(groupItem, semanticTagRegistry))) {
            for (Item member : groupItem.getAllMembers()) {
                if (!active) {
                    return;
                }
                indexSingleItem(member);
            }
        }
    }

    private void dispatchAsync(Runnable task) {
        if (!active) {
            return;
        }
        ExecutorService executor = this.indexExecutor;
        if (executor != null) {
            executor.execute(() -> {
                if (active) {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    @Override
    public void added(Item element) {
        dispatchAsync(() -> {
            indexSingleItem(element);
            reindexMembersIfSemanticGroup(element);
        });
    }

    @Override
    public void removed(Item element) {
        index.remove(element.getName());
        if (element instanceof GroupItem) {
            // TODO: Does this remove members from index??
            dispatchAsync(() -> reindexMembersIfSemanticGroup(element));
        }
    }

    @Override
    public void updated(Item oldElement, Item element) {
        dispatchAsync(() -> {
            indexSingleItem(element);
            reindexMembersIfSemanticGroup(element);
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

    // TODO: Is there a built-in method?
    public static String baseItemType(Item item) {
        String type = item.getType();
        int colon = type.indexOf(':');
        return colon >= 0 ? type.substring(0, colon) : type;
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

    // TODO: Why do we extract from string here if we've previously built this string? Why do we serialize and then
    // parse??
    private static Set<String> extractLocationTokens(String docText) {
        int start = docText.indexOf("Location: ");
        int end = docText.indexOf(" | Equipment:");
        if (start < 0 || end <= start + 10) {
            return Set.of();
        }
        String locSegment = docText.substring(start + 10, end).trim();
        if ("General".equalsIgnoreCase(locSegment)) {
            return Set.of();
        }
        Set<String> tokens = new HashSet<>();
        tokenizeInto(null, locSegment, tokens);
        return Set.copyOf(tokens);
    }

    /**
     * Collects the words naming what the item is from its name and the equipment, point label, type, and semantic tag
     * fields of its serialized document; field names and state/command option labels (values, not names) are left out.
     */
    private static Set<String> extractTargetTokens(String itemName, String docText) {
        Set<String> tokens = new HashSet<>();
        tokenizeInto(null, itemName, tokens);
        for (String field : docText.split(" \\| ")) {
            for (String prefix : TARGET_FIELD_PREFIXES) {
                if (field.startsWith(prefix)) {
                    tokenizeInto(null, field.substring(prefix.length()), tokens);
                }
            }
        }
        tokens.remove("standalone");
        return Set.copyOf(tokens);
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

    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> union = new HashSet<>(first);
        union.addAll(second);
        return union;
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
