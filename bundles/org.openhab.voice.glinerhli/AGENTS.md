# AGENTS.md - GLiNER HLI Voice Add-on

These instructions extend the repository-wide `AGENTS.md` for `org.openhab.voice.glinerhli` and its integration tests in `itests/org.openhab.voice.glinerhli.tests`.
Read `README.md` for the user-facing behavior and configuration.

## Purpose and Design Principle

The add-on provides an offline `HumanLanguageInterpreter` (`glinerhli`) for English and German, using GLiNER 2.5 and a text embedding model run with ONNX Runtime.
It is meant to be chained, e.g. `system,glinerhli,<llm>`: when it cannot interpret an utterance, the next interpreter takes over.

**A failed interpretation is always better than a wrong one.**
When an utterance is ambiguous, out of domain (general knowledge, people, buildings), or only names a location, throw an `InterpretationException` instead of guessing.
Do not tune heuristics to accept more utterances at the cost of wrong commands.

## Pipeline

1. **Stage 1, intent and slot extraction** (`extraction`): a single GLiNER 2 encoder pass with one combined prompt holds both tasks.
   The intent classification task uses the `Intent` labels and the entity task uses the `EntityType` labels, without label descriptions.
   Deterministic EN/DE keyword fallbacks (`LanguageSupport`) correct or replace low-confidence or contradicting classifications.
1. **Stage 2, item retrieval** (`retrieval`): `SemanticItemIndex` combines embedding similarity with lexical guards.
   - The utterance must name the device or property of the item; location words alone are not enough.
   - A named location must match.
   - A state query must be fully explained by the item.
   - Ambiguous candidates are rejected.
1. **Stage 3, command mapping** (`mapping`): `CommandMapper` turns the parsed utterance into a `Command`, or a state query into a localized response.
   The interpreter resolves all commands before posting any, so an "all" request is never half-executed.

## Package Structure

All code lives in `org.openhab.voice.glinerhli.internal`:

| Package      | Content                                                                                                                                                          |
| ------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| (root)       | `GlinerHumanLanguageInterpreter` (DS component, lifecycle, the three stages), `GlinerHliConfiguration`, `Intent`, `ParsedUtterance`, `I18nSupport`, constants   |
| `extraction` | `IntentExtractor` interface, `GlinerIntentExtractor` (ONNX GLiNER 2), `Gliner2Config` (DTO of `gliner2_config.json`), `EntityType`, `GlinerMode`                 |
| `language`   | `LanguageSupport` (lean interface), `AbstractPatternLanguageSupport` (shared implementation), `EnglishLanguageSupport`, `GermanLanguageSupport`, `LanguageRegistry` |
| `retrieval`  | `SemanticItemIndex` (live index over the item registry), `TextEmbedder` interface, `ConfigurableOnnxEmbedder`, `EmbeddingPooling`                                  |
| `mapping`    | `CommandMapper` (commands, confirmations, state responses)                                                                                                       |
| `model`      | `ModelManager` (Hugging Face downloads, model directory layout)                                                                                                  |

## Invariants and Pitfalls

### Models and Prompt

- Do not reorder the `Intent` constants: the order is the fallback priority and the order of the classifier labels and logits.
  The same applies to `EntityType`, whose order is the entity label order of the prompt.
- Keep the single combined prompt pass without label descriptions; separate passes and descriptions were evaluated and are slower or worse.
- The classifier labels most declarative statements as state queries, so `QUERY_STATE` from the classifier is only trusted for questions.
- Models are stored below `modelBasePath` in one folder per repository: `gliner/<owner>--<name>` and `embedding/<owner>--<name>` (see `ModelManager.resolveRepositoryDir`).
- The default GLiNER model is the int4 quantization `florian-h05/gliner2.5-multi-v1-onnx-int4`; the default embedding model is Granite (`CLS` pooling, 384 dimensions).
  EmbeddingGemma 2 uses `MEAN` pooling, its `sentence_embedding` output and prompt prefixes.

### ONNX Runtime

- `OrtSession.Result` owns its output values and closes them in `Result.close()`.
  Never close a value obtained from `result.get(...)`; a double close logs "Closing an already closed tensor."
- Close input tensors you create, preferably with try-with-resources.

### Semantic Index

- The embedded document text (`Location: ... | Equipment: ... | Point: ... | Type: ... | Semantic Tags: ... | Options: ...`) must stay stable: the embeddings and the tuned thresholds depend on it.
  Any change requires re-running the real-model E2E tests.
- Documents and lexical tokens are derived from one structured `ItemDocument`; do not parse the serialized text.
- `activate()` registers the registry and item access listeners and builds the index; `deactivate()` unregisters them and waits for embeddings in progress (`embedderLock`) before the embedder may be closed.
- The item registry empties a removed or updated `GroupItem` before notifying listeners, so `getAllMembers()` is empty there.
  Find the affected items by their group names (`reindexItemsBelow`).
- `ItemPermissionResolver` notifies access changes on every item registry change.
  Never rebuild the index from that listener; reconcile only the changed accessibility and coalesce bursts.
- `search` re-checks access, as permissions may change before the index is updated.

### Interpreter Lifecycle

- The `generation` counter invalidates initialization work that is already running (downloads, session creation, indexing) when the configuration changes or the service is deactivated.
  Every asynchronous step must check its captured generation before publishing engines, failing, or rescheduling.
- `GlinerHliConfiguration.requiresModelReload` decides between reloading the models and applying threshold changes in place; extend it when adding parameters that affect models or indexing.
- Keep the field order of `GlinerHliConfiguration` in sync with the parameter groups in `OH-INF/config/config.xml` and the configuration table in `README.md`.

### Language Support and i18n

- Language-specific words and patterns belong to the `language` package only.
  Use English examples in comments and Javadoc elsewhere.
- Keep `LanguageSupport` a lean interface; put shared logic into `AbstractPatternLanguageSupport`.
- `I18nSupport` delegates to openHAB's `TranslationProvider` without a fallback of its own; mock `I18nSupport` or the provider in unit tests.
- Only edit `OH-INF/i18n/glinerhli.properties`; never add or edit the locale-specific `glinerhli_xx.properties` files.

## Testing Strategy

### Unit Tests (`src/test`)

- Test pure logic: language support, fallback intents, command mapping and formatting, compatibility rules, configuration, model management and the DTO.
- Do not mock OSGi registries (item registry, semantic tags, permissions); such behavior belongs into the integration tests.
  Mocking `I18nSupport`, `TranslationProvider` and `UnitProvider` is fine.
- `ConfigurableOnnxEmbedderModelTest` runs tiny ONNX models from `src/test/resources/embedder`, generated by `generate.py` there.
  Regenerate them with the script instead of editing the binaries.
- Keep one intent per test method; opposite pairs (on/off, open/close, increase/decrease, play/pause, next/previous) may share a test.
  Put state queries into their own tests.

### Integration Tests (`itests/org.openhab.voice.glinerhli.tests`)

- The bnd-based tests run in a real OSGi runtime with openHAB's item registry, semantic tags, description services and permission resolver.
  Provide items through `TestItemProvider` (supports removal with registry notification) and register them with `registerItems`.
- Create interpreters with injected engines through `createInterpreter`, and use stub extractors and embedders for deterministic tests.
- Drive item permissions through `voiceSystem` metadata (`ManagedMetadataProvider`) instead of implementing `ItemPermissionResolver`: its abstract methods differ between core versions.
- Prefer `SemanticItemIndex` with a `null` executor for synchronous listener handling; otherwise synchronize on observable state with `waitForAssert`.
- Item names include their room (e.g. `SII_LivingRoom_...`), and the location check accepts the item's own name, so use locations the names do not contain when testing location matching.
- The `userdata/gliner-hli` file blocks the default model directory, so the automatically activated component never downloads models.

### Real-Model E2E Tests

- `EnglishE2EModelOSGiTest` and `GermanE2EModelOSGiTest` (base `AbstractE2EModelOSGiTest`) evaluate command, query and reject cases against the `demo-items.json` snapshot.
- They read local models from `~/.cache/openhab-voice-glinerhli-test-models` (override with `GLINERHLI_TEST_MODELS`; select other models with `GLINERHLI_TEST_REPO` and `GLINERHLI_TEST_VARIANT`).
- **They are skipped, not failed, when the models are absent.**
  Check the skipped count in `target/test-reports/itest/*.xml` before claiming that they passed.
- Keep models outside `target/`: `mvn clean` deletes them.
- Reject cases are expected outcomes; never turn a reject case into a command case by loosening the guards.

## Validation

```bash
# Unit tests and formatting
(cd bundles/org.openhab.voice.glinerhli && mvn spotless:apply && mvn install)

# Integration tests, including the real-model E2E tests when the models are present
(cd itests/org.openhab.voice.glinerhli.tests && mvn spotless:apply && mvn install)
```

- The integration tests resolve openHAB core bundles through `bom/openhab-core-index/target/index.xml`.
  When the local core snapshots change, rebuild it with `mvn install -pl bom/openhab-core-index`, otherwise bnd fails with "Invalid content checksum".
