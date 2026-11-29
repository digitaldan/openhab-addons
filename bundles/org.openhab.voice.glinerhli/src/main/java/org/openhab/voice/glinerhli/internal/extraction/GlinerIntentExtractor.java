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
package org.openhab.voice.glinerhli.internal.extraction;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/**
 * Stage 1 intent classification and entity slot extraction powered directly by ONNX Runtime and GLiNER 2.5
 * ({@code encoder.onnx}, {@code boundary.onnx}, and optional {@code classifier.onnx}).
 * Supports both {@link GlinerMode#GLINER2_DUAL_HEAD} and {@link GlinerMode#GLINER_NER_ONLY} (delegating fallback
 * intent and quantifier resolution to {@link LanguageRegistry}).
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class GlinerIntentExtractor implements IntentExtractor {

    private static final float NER_THRESHOLD = 0.30f;
    private static final float FALLBACK_CONFIDENCE = 0.80f;
    private static final int MAX_SEQUENCE_LENGTH = 512;
    private static final int MIN_WORDS = 2;
    private static final int MAX_OPTION_VALUE_WORDS = 2;

    private static final String INPUT_IDS = "input_ids";
    private static final String ATTENTION_MASK = "attention_mask";
    private static final String TOKEN_TYPE_IDS = "token_type_ids";

    private static final Pattern WORD_PATTERN = Pattern.compile("\\S+");
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[?!.,;:]+$");
    private static final Pattern NUMERIC_VALUE_PATTERN = Pattern.compile(
            "(-?\\d+(?:[.,]\\d+)?(?:\\s*(?:%|°\\s*[CF]|[CcFf]|prozent|percent|grad))?)", Pattern.CASE_INSENSITIVE);

    /**
     * Token IDs of the GLiNER 2 special tokens structuring the prompt.
     *
     * @param sepStruct {@code [SEP_STRUCT]}, separating the task schemas
     * @param sepText {@code [SEP_TEXT]}, separating the schemas from the text
     * @param promptStart {@code [P]}, preceding the task name
     * @param classificationLabel {@code [L]}, preceding each label of a classification task
     * @param entityLabel {@code [E]}, preceding each label of an entity task
     */
    record SpecialTokens(long sepStruct, long sepText, long promptStart, long classificationLabel, long entityLabel) {
    }

    /**
     * A task of the prompt: its name, the marker token preceding each label, and the labels.
     */
    record Schema(String task, long marker, List<String> labels) {
    }

    /**
     * A whitespace-separated word of the utterance.
     *
     * @param startChar index of the first character in the utterance
     * @param endChar index after the last character in the utterance
     * @param lowerText the word in lower case
     */
    record WordSpan(int startChar, int endChar, String lowerText) {
    }

    /**
     * An entity span proposed by the boundary head.
     *
     * @param startWord index of the first word of the span
     * @param endWord index after the last word of the span
     * @param score sigmoid probability of the span being an entity of the label
     */
    record CandidateSpan(int startWord, int endWord, float score) {
    }

    /**
     * The tokenized GLiNER 2 prompt.
     *
     * @param inputIds token IDs of the whole prompt
     * @param markerPositions positions of the label markers, per schema
     * @param wordPositions positions of the first sub-token of each text word
     */
    record EncodedPrompt(long[] inputIds, List<int[]> markerPositions, int[] wordPositions) {
    }

    private final Logger logger = LoggerFactory.getLogger(GlinerIntentExtractor.class);
    private final OrtEnvironment environment;
    private final HuggingFaceTokenizer tokenizer;
    private final OrtSession encoderSession;
    private final Set<String> encoderInputNames;
    private final OrtSession boundarySession;
    private final @Nullable OrtSession classifierSession;
    private final @Nullable String classifierInputName;
    private final SpecialTokens specialTokens;
    private final long bosTokenId;
    private final long eosTokenId;
    private final boolean dualHeadMode;

    /**
     * Loads GLiNER ONNX Runtime sessions and tokenizer from the given model directory.
     *
     * @param modelDir directory containing {@code gliner2_config.json}, {@code tokenizer.json}, and ONNX models
     * @param variant variant key in {@code gliner2_config.json} (e.g. {@code fp32})
     * @param mode {@link GlinerMode#GLINER2_DUAL_HEAD} or {@link GlinerMode#GLINER_NER_ONLY}
     * @throws IOException if configuration or tokenizer loading fails
     * @throws OrtException if ONNX Runtime session creation fails
     */
    public GlinerIntentExtractor(Path modelDir, String variant, GlinerMode mode) throws IOException, OrtException {
        this.dualHeadMode = mode == GlinerMode.GLINER2_DUAL_HEAD;

        Path configPath = modelDir.resolve("gliner2_config.json");
        Gliner2Config config = Gliner2Config.read(configPath);
        this.specialTokens = parseSpecialTokens(config);

        Gliner2Config.OnnxFiles onnxFiles = config.variant(variant, configPath);
        Path encoderPath = resolveSafeModelPath(modelDir, onnxFiles.encoder());
        Path boundaryPath = resolveSafeModelPath(modelDir, onnxFiles.boundary());
        Path classifierPath = dualHeadMode ? resolveSafeModelPath(modelDir, onnxFiles.classifier()) : null;

        ClassLoader previousTccl = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(GlinerIntentExtractor.class.getClassLoader());
        HuggingFaceTokenizer loadedTokenizer = null;
        OrtSession loadedEncoder = null;
        OrtSession loadedBoundary = null;
        OrtSession loadedClassifier = null;
        try {
            this.environment = OrtEnvironment.getEnvironment();
            loadedTokenizer = HuggingFaceTokenizer.newInstance(modelDir.resolve("tokenizer.json"),
                    Map.of("padding", "false", "truncation", "false"));

            long[] emptyIds = loadedTokenizer.encode("", true, false).getIds();
            this.bosTokenId = emptyIds.length >= 1 ? emptyIds[0] : 1L;
            this.eosTokenId = emptyIds.length >= 2 ? emptyIds[emptyIds.length - 1] : 2L;

            try (OrtSession.SessionOptions options = createSessionOptions()) {
                loadedEncoder = environment.createSession(encoderPath.toAbsolutePath().toString(), options);
                loadedBoundary = environment.createSession(boundaryPath.toAbsolutePath().toString(), options);
                if (classifierPath != null) {
                    loadedClassifier = environment.createSession(classifierPath.toAbsolutePath().toString(), options);
                }
            }

            this.tokenizer = loadedTokenizer;
            this.encoderSession = loadedEncoder;
            this.encoderInputNames = Set.copyOf(loadedEncoder.getInputNames());
            this.boundarySession = loadedBoundary;
            this.classifierSession = loadedClassifier;
            this.classifierInputName = loadedClassifier != null ? loadedClassifier.getInputNames().iterator().next()
                    : null;

            logger.debug("Initialized GLiNER 2.5 ONNX extractor (mode={}, variant={})", mode, variant);
        } catch (IOException | OrtException | RuntimeException e) {
            closeQuietly(loadedClassifier);
            closeQuietly(loadedBoundary);
            closeQuietly(loadedEncoder);
            closeQuietly(loadedTokenizer);
            throw e;
        } finally {
            Thread.currentThread().setContextClassLoader(previousTccl);
        }
    }

    @Override
    public ParsedUtterance parse(Locale locale, String text, float confidenceThreshold) {
        // Words without tokens (e.g. a stray zero-width character) have no position in the prompt, so they are dropped
        // to keep the word indices of the entity spans aligned with the prompt words
        List<WordSpan> words = splitWords(text).stream()
                .filter(word -> tokenizer.encode(word.lowerText(), false, false).getIds().length > 0).toList();
        // A single word cannot name both an action and its target; the exported boundary head also fails to broadcast
        // its span tensors for single-word input
        if (words.size() < MIN_WORDS) {
            return new ParsedUtterance(null, 0.0f, null, null, null, false);
        }

        // Both tasks share one encoder pass in GLiNER 2's multi-task format
        Schema entitySchema = new Schema("entities", specialTokens.entityLabel(),
                Stream.of(EntityType.values()).map(EntityType::label).toList());
        boolean classify = dualHeadMode && classifierSession != null;
        List<Schema> schemas = classify ? List.of(new Schema("intent", specialTokens.classificationLabel(),
                Stream.of(Intent.values()).map(Intent::label).toList()), entitySchema) : List.of(entitySchema);
        Map<EntityType, String> extractedSlots;
        ClassificationScore classified;
        try {
            EncodedPrompt prompt = buildPrompt(schemas, words);
            EncoderOutputs encoded = runEncoder(prompt);
            extractedSlots = extractEntities(text, words, prompt, encoded, schemas.size() - 1);
            classified = classify ? classifyIntent(encoded, 0) : null;
        } catch (OrtException e) {
            throw new IllegalStateException("GLiNER inference failed: " + e.getMessage(), e);
        }
        String device = extractedSlots.get(EntityType.DEVICE_OR_PROPERTY);
        String location = extractedSlots.get(EntityType.LOCATION);
        String value = extractedSlots.get(EntityType.COMMAND_VALUE);
        String quantifier = extractedSlots.get(EntityType.QUANTIFIER);
        String actionPhrase = extractedSlots.get(EntityType.ACTION_PHRASE);
        boolean valueIsAll = isAllQuantifier(locale, value);
        if (valueIsAll) {
            value = null;
        }
        boolean isAllScope = isAllQuantifier(locale, quantifier) || valueIsAll || containsAllQuantifier(locale, words);

        Intent intent = null;
        float intentScore = 0.0f;

        if (classified != null) {
            // The classifier labels most declarative statements (e.g. "it is too dark in the kitchen") as state
            // queries, so only trust that label for utterances phrased as a question
            if (classified.intent() != Intent.QUERY_STATE || LanguageRegistry.forLocale(locale).isQuestion(text)) {
                intent = classified.intent();
                intentScore = classified.score();
            }
        }

        if (value == null && LanguageRegistry.forLocale(locale).hasAbsoluteTargetPreposition(actionPhrase, text)) {
            value = extractNumericValueFallback(text);
            if (value == null && (intent == Intent.SET_VALUE || intent == Intent.INCREASE || intent == Intent.DECREASE
                    || resolveFallbackIntent(locale, actionPhrase, null, text) == Intent.SET_VALUE)) {
                value = LanguageRegistry.forLocale(locale).extractAbsoluteTargetValue(text);
                if (value != null && value.equalsIgnoreCase(device)) {
                    device = null;
                }
            }
            if (value == null) {
                // Recover a value the entity extractor missed: a color name, or a short option label after a set verb
                // ("set the input to TV"); longer tails are rather a location, as in German the preposition of a
                // target value also introduces locations
                String target = LanguageRegistry.forLocale(locale).extractAbsoluteTargetValue(text);
                if (target != null && (LanguageRegistry.forLocale(locale).parseColor(target) != null
                        || (isShortOptionValue(locale, target)
                                && resolveFallbackIntent(locale, actionPhrase, target, text) == Intent.SET_VALUE))) {
                    value = target;
                }
            }
        }

        if (!dualHeadMode || intent == null || intentScore < confidenceThreshold) {
            Intent fallbackIntent = resolveFallbackIntent(locale, actionPhrase, value, text);
            if (fallbackIntent != null) {
                intent = fallbackIntent;
                intentScore = Math.max(intentScore, Math.max(confidenceThreshold, FALLBACK_CONFIDENCE));
                logger.debug("Resolved intent '{}' via {} fallback (action='{}', value='{}')", fallbackIntent,
                        locale.getLanguage(), actionPhrase, value);
            }
        } else if ((intent == Intent.INCREASE || intent == Intent.DECREASE) && value != null && !value.isBlank()
                && LanguageRegistry.forLocale(locale).hasAbsoluteTargetPreposition(actionPhrase, text)) {
            intent = Intent.SET_VALUE;
        } else {
            Intent deterministic = resolveFallbackIntent(locale, actionPhrase, value, text);
            if (deterministic != null && contradictsKeyword(intent, deterministic)) {
                logger.debug("Overriding classified intent '{}' with keyword intent '{}'", intent, deterministic);
                intent = deterministic;
            }
        }

        // Conversely, questions such as "what is the electricity tariff" or "how loud is the speaker" are
        // sometimes labeled as commands or classified with low confidence, but asking for information is a state query
        if (LanguageRegistry.forLocale(locale).asksForState(text)) {
            intent = Intent.QUERY_STATE;
            intentScore = Math.max(intentScore, confidenceThreshold);
        }
        return new ParsedUtterance(intent, intentScore, device, location, value, isAllScope);
    }

    private Map<EntityType, String> extractEntities(String originalText, List<WordSpan> words, EncodedPrompt prompt,
            EncoderOutputs encoded, int schemaIndex) throws OrtException {
        EntityType[] entityTypes = EntityType.values();
        int nWords = prompt.wordPositions().length;
        int nLabels = prompt.markerPositions().get(schemaIndex).length;
        if (nWords < MIN_WORDS || nLabels == 0) {
            return Map.of();
        }
        boolean[][] textMask = new boolean[1][nWords];
        java.util.Arrays.fill(textMask[0], true);
        boolean[][] queryMask = new boolean[1][nLabels];
        java.util.Arrays.fill(queryMask[0], true);

        try (OnnxTensor tokenTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(encoded.tokenStates()),
                new long[] { 1, nWords, encoded.hiddenSize() });
                OnnxTensor textMaskTensor = OnnxTensor.createTensor(environment, textMask);
                OnnxTensor queryTensor = OnnxTensor.createTensor(environment,
                        FloatBuffer.wrap(encoded.markerStates().get(schemaIndex)),
                        new long[] { 1, nLabels, encoded.hiddenSize() });
                OnnxTensor queryMaskTensor = OnnxTensor.createTensor(environment, queryMask)) {
            Map<String, OnnxTensor> feeds = Map.of("token_states", tokenTensor, "text_mask", textMaskTensor,
                    "query_states", queryTensor, "query_mask", queryMaskTensor);

            try (OrtSession.Result result = boundarySession.run(feeds)) {
                OnnxTensor pairLogitsTensor = (OnnxTensor) result.get("pair_logits").orElseThrow();
                long[] logitsShape = pairLogitsTensor.getInfo().getShape();
                int nCandidates = (int) logitsShape[2];
                float[] pairLogits = new float[nLabels * nCandidates];
                pairLogitsTensor.getFloatBuffer().get(pairLogits);

                long[][][][] candidateIndices = (long[][][][]) result.get("candidate_indices").orElseThrow().getValue();
                boolean[][][] candidateValid = (boolean[][][]) result.get("candidate_valid").orElseThrow().getValue();

                Map<EntityType, String> extracted = new HashMap<>();
                for (int l = 0; l < nLabels; l++) {
                    List<CandidateSpan> kept = decodeBoundaryCandidates(pairLogits, l, nCandidates,
                            candidateIndices[0][l], candidateValid[0][l], nWords, NER_THRESHOLD);
                    if (!kept.isEmpty()) {
                        CandidateSpan best = kept.getFirst();
                        String spanText = TRAILING_PUNCTUATION
                                .matcher(originalText.substring(words.get(best.startWord()).startChar(),
                                        words.get(best.endWord() - 1).endChar()).trim())
                                .replaceAll("").trim();
                        if (!spanText.isEmpty()) {
                            extracted.put(entityTypes[l], spanText);
                        }
                    }
                }
                return extracted;
            }
        }
    }

    private record ClassificationScore(Intent intent, float score) {
    }

    private @Nullable ClassificationScore classifyIntent(EncoderOutputs encoded, int schemaIndex) throws OrtException {
        OrtSession localClassifier = this.classifierSession;
        String inputName = this.classifierInputName;
        float[] states = encoded.markerStates().get(schemaIndex);
        int nLabels = states.length / encoded.hiddenSize();
        if (localClassifier == null || inputName == null || nLabels == 0) {
            return null;
        }
        Intent[] intents = Intent.values();
        try (OnnxTensor hiddenTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(states),
                new long[] { nLabels, encoded.hiddenSize() });
                OrtSession.Result result = localClassifier.run(Map.of(inputName, hiddenTensor))) {
            OnnxValue output = result.get(0);
            if (!(output instanceof OnnxTensor logitTensor)) {
                return null;
            }
            FloatBuffer buf = logitTensor.getFloatBuffer();
            float[] logits = new float[buf.remaining()];
            buf.get(logits);

            int bestIdx = -1;
            float bestScore = Float.NEGATIVE_INFINITY;
            int limit = Math.min(intents.length, logits.length);
            for (int i = 0; i < limit; i++) {
                float score = sigmoid(logits[i]);
                if (score > bestScore) {
                    bestScore = score;
                    bestIdx = i;
                }
            }
            return bestIdx >= 0 ? new ClassificationScore(intents[bestIdx], bestScore) : null;
        }
    }

    /**
     * @param markerStates hidden states at the label markers, per schema
     * @param tokenStates hidden states at the first sub-token of each text word
     */
    private record EncoderOutputs(List<float[]> markerStates, float[] tokenStates, int hiddenSize) {
    }

    private EncoderOutputs runEncoder(EncodedPrompt prompt) throws OrtException {
        int seqLen = prompt.inputIds().length;
        long[] shape = new long[] { 1, seqLen };
        long[] mask = new long[seqLen];
        Arrays.fill(mask, 1L);

        Map<String, OnnxTensor> feeds = new HashMap<>();
        List<OnnxTensor> created = new ArrayList<>();
        try {
            OnnxTensor idsTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(prompt.inputIds()), shape);
            created.add(idsTensor);
            feeds.put(INPUT_IDS, idsTensor);

            if (encoderInputNames.contains(ATTENTION_MASK)) {
                OnnxTensor maskTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(mask), shape);
                created.add(maskTensor);
                feeds.put(ATTENTION_MASK, maskTensor);
            }
            if (encoderInputNames.contains(TOKEN_TYPE_IDS)) {
                OnnxTensor typeTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(new long[seqLen]), shape);
                created.add(typeTensor);
                feeds.put(TOKEN_TYPE_IDS, typeTensor);
            }

            try (OrtSession.Result result = encoderSession.run(feeds)) {
                OnnxValue outValue = result.get("last_hidden_state").orElse(result.get(0));
                if (!(outValue instanceof OnnxTensor hiddenTensor)) {
                    throw new OrtException("Expected OnnxTensor from GLiNER encoder");
                }
                long[] dims = hiddenTensor.getInfo().getShape();
                int hiddenSize = (int) dims[2];
                FloatBuffer buf = hiddenTensor.getFloatBuffer();
                float[] allHidden = new float[buf.remaining()];
                buf.get(allHidden);

                List<float[]> markerStates = new ArrayList<>();
                for (int[] positions : prompt.markerPositions()) {
                    markerStates.add(gather(allHidden, positions, hiddenSize));
                }
                return new EncoderOutputs(markerStates, gather(allHidden, prompt.wordPositions(), hiddenSize),
                        hiddenSize);
            }
        } finally {
            for (OnnxTensor tensor : created) {
                tensor.close();
            }
        }
    }

    private static float[] gather(float[] allHidden, int[] positions, int hiddenSize) {
        float[] states = new float[positions.length * hiddenSize];
        for (int i = 0; i < positions.length; i++) {
            System.arraycopy(allHidden, positions[i] * hiddenSize, states, i * hiddenSize, hiddenSize);
        }
        return states;
    }

    // TODO: Add missing Javadoc for schemas
    /**
     * Builds the GLiNER 2 input: the task schemas separated by {@code [SEP_STRUCT]}, then {@code [SEP_TEXT]} and the
     * lowercased text words.
     *
     * @param words the text words, each of which must encode to at least one token, as the word indices of the
     *            entity spans refer to this list
     */
    EncodedPrompt buildPrompt(List<Schema> schemas, List<WordSpan> words) {
        List<Long> ids = new ArrayList<>();
        ids.add(bosTokenId);
        List<int[]> markerPositions = new ArrayList<>(schemas.size());
        for (int s = 0; s < schemas.size(); s++) {
            if (s > 0) {
                ids.add(specialTokens.sepStruct());
            }
            markerPositions.add(appendSchema(ids, schemas.get(s)));
        }
        ids.add(specialTokens.sepText());

        List<Integer> wordPositions = new ArrayList<>(words.size());
        for (WordSpan word : words) {
            long[] wordIds = tokenizer.encode(word.lowerText(), false, false).getIds();
            if (ids.size() + wordIds.length + 1 > MAX_SEQUENCE_LENGTH) {
                break;
            }
            wordPositions.add(ids.size());
            for (long tokenId : wordIds) {
                ids.add(tokenId);
            }
        }
        ids.add(eosTokenId);

        long[] inputIds = ids.stream().mapToLong(Long::longValue).toArray();
        int[] wPos = wordPositions.stream().mapToInt(Integer::intValue).toArray();
        return new EncodedPrompt(inputIds, markerPositions, wPos);
    }

    /**
     * Appends {@code ( [P] task ( [marker] label ... ) )}.
     */
    private int[] appendSchema(List<Long> ids, Schema schema) {
        appendTokens(ids, "(");
        ids.add(specialTokens.promptStart());
        appendTokens(ids, schema.task());
        appendTokens(ids, "(");
        int[] positions = new int[schema.labels().size()];
        for (int i = 0; i < schema.labels().size(); i++) {
            positions[i] = ids.size();
            ids.add(schema.marker());
            appendTokens(ids, schema.labels().get(i));
        }
        appendTokens(ids, ")");
        appendTokens(ids, ")");
        return positions;
    }

    private void appendTokens(List<Long> target, String text) {
        long[] encoded = tokenizer.encode(text, false, false).getIds();
        for (long id : encoded) {
            target.add(id);
        }
    }

    static List<WordSpan> splitWords(String text) {
        List<WordSpan> words = new ArrayList<>();
        Matcher matcher = WORD_PATTERN.matcher(text);
        while (matcher.find()) {
            words.add(new WordSpan(matcher.start(), matcher.end(),
                    text.substring(matcher.start(), matcher.end()).toLowerCase(Locale.ROOT)));
        }
        return words;
    }

    static List<CandidateSpan> decodeBoundaryCandidates(float[] pairLogits, int labelIdx, int nCandidates,
            long[][] candidateIndices, boolean[] candidateValid, int nWords, float threshold) {
        List<CandidateSpan> candidates = new ArrayList<>();
        int offset = labelIdx * nCandidates;
        int limit = Math.min(nCandidates, Math.min(candidateIndices.length, candidateValid.length));
        for (int c = 0; c < limit; c++) {
            if (!candidateValid[c]) {
                continue;
            }
            int start = (int) candidateIndices[c][0];
            int end = (int) candidateIndices[c][1];
            if (start < 0 || end <= start || end > nWords) {
                continue;
            }
            float score = sigmoid(pairLogits[offset + c]);
            if (score >= threshold) {
                candidates.add(new CandidateSpan(start, end, score));
            }
        }

        candidates.sort(Comparator.comparingDouble(CandidateSpan::score).reversed());
        List<CandidateSpan> kept = new ArrayList<>();
        for (CandidateSpan candidate : candidates) {
            boolean overlaps = false;
            for (CandidateSpan existing : kept) {
                if (candidate.startWord() < existing.endWord() && existing.startWord() < candidate.endWord()) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    static float sigmoid(float logit) {
        return (float) (1.0 / (1.0 + Math.exp(-logit)));
    }

    static SpecialTokens parseSpecialTokens(Gliner2Config config) {
        return new SpecialTokens(config.specialToken("[SEP_STRUCT]", 250102L),
                config.specialToken("[SEP_TEXT]", 250103L), config.specialToken("[P]", 250104L),
                config.specialToken("[L]", 250108L), config.specialToken("[E]", 250106L));
    }

    private static Path resolveSafeModelPath(Path modelDir, @Nullable String relPath) throws IOException {
        String trimmed = relPath == null ? "" : relPath.trim().replace('\\', '/');
        if (trimmed.isEmpty() || trimmed.startsWith("/") || trimmed.contains("..")) {
            throw new IOException("Invalid GLiNER model path: " + relPath);
        }
        Path base = modelDir.toAbsolutePath().normalize();
        Path resolved = base.resolve(trimmed).normalize();
        if (!resolved.startsWith(base)) {
            throw new IOException("Resolved GLiNER model path escapes model directory: " + relPath);
        }
        return resolved;
    }

    private static OrtSession.SessionOptions createSessionOptions() throws OrtException {
        int cpus = Runtime.getRuntime().availableProcessors();
        int intraThreads = Math.clamp(cpus, 1, 4);
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        options.setIntraOpNumThreads(intraThreads);
        options.setInterOpNumThreads(1);
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        return options;
    }

    /**
     * Returns {@code true} if an explicit action keyword of the utterance contradicts the classified intent: the
     * classifier sometimes picks the opposite action (e.g. "on" for "switch the light off") or another action for an
     * explicit on/off request (e.g. "close" for "switch the lock on", "increase" for "switch all lights off").
     * The keyword resolver only yields on/off when no other action keyword is present; set value requests are exempt,
     * as the on keyword may also be a preposition there (e.g. "on" in English, "an" in German).
     */
    static boolean contradictsKeyword(Intent classified, Intent keyword) {
        boolean onOffKeyword = keyword == Intent.TURN_ON || keyword == Intent.TURN_OFF;
        return classified.opposite() == keyword || (onOffKeyword && classified != keyword
                && classified != Intent.SET_VALUE && classified != Intent.QUERY_STATE);
    }

    static @Nullable Intent resolveFallbackIntent(Locale locale, @Nullable String actionPhrase,
            @Nullable String commandValue, String utterance) {
        return LanguageRegistry.forLocale(locale).resolveFallbackIntent(actionPhrase, commandValue, utterance);
    }

    private static boolean isShortOptionValue(Locale locale, String value) {
        List<WordSpan> valueWords = splitWords(value);
        return valueWords.size() <= MAX_OPTION_VALUE_WORDS && valueWords.stream()
                .noneMatch(word -> LanguageRegistry.forLocale(locale).isActionWord(word.lowerText()));
    }

    static boolean isAllQuantifier(Locale locale, @Nullable String quantifier) {
        return LanguageRegistry.forLocale(locale).isAllQuantifier(quantifier);
    }

    private static boolean containsAllQuantifier(Locale locale, List<WordSpan> words) {
        for (WordSpan word : words) {
            String clean = TRAILING_PUNCTUATION.matcher(word.lowerText()).replaceAll("");
            if (LanguageRegistry.forLocale(locale).isAllQuantifier(clean)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable String extractNumericValueFallback(String text) {
        Matcher matcher = NUMERIC_VALUE_PATTERN.matcher(text);
        String lastMatch = null;
        while (matcher.find()) {
            lastMatch = matcher.group(1).trim();
        }
        return lastMatch;
    }

    private void closeQuietly(@Nullable AutoCloseable resource) {
        if (resource == null) {
            return;
        }
        try {
            resource.close();
        } catch (Exception e) {
            logger.debug("Error closing GLiNER resource: {}", e.getMessage());
        }
    }

    @Override
    public void close() {
        closeQuietly(classifierSession);
        closeQuietly(boundarySession);
        closeQuietly(encoderSession);
        closeQuietly(tokenizer);
    }
}
