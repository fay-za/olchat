# OLChat developer notes

Read this first in every session. It records the exact commands, toolchain paths, environment
workarounds, dependency versions and design decisions for this repository.

## Project facts

- App: **OLChat** — free Android AI character-chat client (original design; no copied assets/text).
- Application ID / namespace: `com.olchat.app`
- minSdk 26 (Android 8.0), targetSdk 35, compileSdk 35, buildTools 35.0.0
- Single Gradle module `:app` (Kotlin, Jetpack Compose + Material 3, MVVM + StateFlow, Hilt, Room, DataStore,
  OkHttp, kotlinx.serialization, Coil, Navigation Compose).
- Repo: `/home/fayza/Documents/OLChat`, git branch `olchat-s` (branched from an initial empty commit on `main`).
- Backend stack (confirmed by user, built in milestone 8): Node.js + Fastify + mysql2 + bcryptjs + JWT, `node:test`.
- Default character server: `https://spacegd.online` (used from milestone 8).

## Toolchain on this machine (installed user-locally, no sudo)

| Tool | Path | Version |
|---|---|---|
| JDK | `~/.local/opt/jdk17` | Temurin 17.0.21.1 (Adoptium) |
| Gradle (wrapper bootstrapped from) | `~/.local/opt/gradle-8.11.1/bin/gradle` | 8.11.1 (wrapper committed) |
| Android SDK | `~/Android/Sdk` (`ANDROID_HOME`) | cmdline-tools 11076708, platform android-35, build-tools 35.0.0, platform-tools |
| Android Studio / emulator | not installed | — |

Environment for every build:

```bash
export JAVA_HOME="$HOME/.local/opt/jdk17"
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
cd /home/fayza/Documents/OLChat
```

Working commands:

```bash
./gradlew assembleDebug --console=plain      # debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest --console=plain  # JVM unit tests -> app/build/test-results/testDebugUnitTest/
./gradlew lintDebug --console=plain          # Android lint (warnings are not fatal)
```

Gradle flags/workarounds:
- `--offline` works once dependencies are cached in `~/.gradle` (do not run `clean`).
- `gradle.properties`: `org.gradle.jvmargs=-Xmx3g`, parallel + build cache on.
- `local.properties` is not needed because `ANDROID_HOME` is used (and it is gitignored).

### Environment quirks discovered (important)

1. **`dl.google.com` is unreachable from this network** (every URL returns HTTP 404, including the root).
   - `sdkmanager` cannot download packages, so `platforms/android-35`, `build-tools/35.0.0` and
     `platform-tools` were downloaded from the Tencent mirror `https://mirrors.cloud.tencent.com/AndroidSDK/`
     and unpacked manually into `~/Android/Sdk/...`.
   - `settings.gradle.kts` lists `google()` / `mavenCentral()` first and Aliyun Mirrors
     (`https://maven.aliyun.com/repository/google`, `/public`, `/gradle-plugin`) as fallbacks. Gradle falls
     through to the mirrors automatically when a repository 404s; on a normal network the primary repos are used.
2. `app/build.gradle.kts` pins `buildToolsVersion = "35.0.0"`; AGP 8.7.3 otherwise asks for 34.0.0 and tries
   to fetch SDK package manifests remotely.
3. No emulator or device is available here: UI is verified only by compilation, unit tests and lint.

## Dependencies (all versions pinned in `app/build.gradle.kts`)

- Android Gradle Plugin 8.7.3, Gradle 8.11.1, Kotlin 2.1.0, KSP 2.1.0-1.0.29, Hilt 2.53.1
- Compose BOM 2024.12.01 (ui, foundation via material3, material3, material-icons-extended, tooling)
- activity-compose 1.9.3, core-ktx 1.15.0, lifecycle 2.8.7, navigation-compose 2.8.5, hilt-navigation-compose 1.2.0
- Room 2.6.1 (runtime, ktx, compiler via KSP), DataStore Preferences 1.1.1, documentfile 1.0.1
- OkHttp 4.12.0, kotlinx-serialization-json 1.7.3, kotlinx-coroutines-android 1.9.0, Coil 2.7.0
- Tests: JUnit 4.13.2, kotlinx-coroutines-test 1.9.0, OkHttp MockWebServer 4.12.0
- androidTest: androidx.test.ext:junit 1.2.1, espresso 3.6.1, compose ui-test-junit4 / ui-test-manifest

## Project structure

```
OLChat/
  NOTES.md, SETUP.md, README?         docs (SETUP.md is the end-user guide)
  settings.gradle.kts, build.gradle.kts, gradle.properties, gradlew, gradle/wrapper/
  app/src/main/AndroidManifest.xml
  app/src/main/res/xml/               network_security_config.xml, backup_rules.xml, data_extraction_rules.xml, file_paths.xml
  app/src/main/java/com/olchat/app/
    OLChatApp.kt, MainActivity.kt
    di/                               Hilt modules (AppModule: OkHttp/Json/IO/Clock, DatabaseModule, SecurityModule)
    domain/                           pure, UI/Android-independent logic
      model/                          Generation.kt (settings, presets, resolver), Scenario.kt, Appearance.kt
      provider/                       ChatProvider.kt (interface, ChatRequest/ChatEvent/ProviderError)
      format/                         MessageParser.kt, StyleCheck.kt, Reveal.kt (Instant replies timing)
      prompt/                         PromptBuilder.kt (FormatRule, PromptTemplates), ContextBudget.kt
      scenario/                       ScenarioEngine.kt (state machine + director prompts)
      card/                           CharacterCardCodec.kt (Card V2 JSON + PNG tEXt "chara" chunk)
      theme/                          ThemeCatalog.kt (built-ins, derived styles, contrast checks, JSON codec)
      util/                           Clock.kt (injectable AppClock)
    data/
      db/                             Entities.kt, Db.kt (DAOs, converters, AppDatabase)
      providers/                      Protocols.kt (pure wire mapping + SSE + errors + cleartext policy), HttpProvider.kt, Providers.kt (Ollama/OpenAI/Anthropic/OpenAI-compatible + factory)
      security/                       SecretStore.kt (KeystoreSecretStore: AES-GCM via AndroidKeyStore)
      settings/                       SettingsRepository.kt (DataStore, all settings + defaults)
      storage/                        FileStore.kt (avatars, wallpapers, exports, TTS cache dirs)
      repository/                     CharacterRepository (+PersonaRepository), ChatRepository, ScenarioRepository, ProviderConfigRepository, ThemeRepository
    ui/                               (screens, components, theme, navigation) — see below
  app/src/test/java/com/olchat/app/   JVM unit tests
  app/src/androidTest/java/...        Compose UI tests (not runnable here, flagged)
  server/                             backend (milestone 8, not started)
```

## Data / architecture decisions

- **Working model = Room entities.** Entities in `data/db/Entities.kt` are used directly by repositories and
  ViewModels to keep the code compact; all non-trivial logic (parser, prompt builder, presets/clamping, scenario
  state machine, summarization trigger, reveal timing, card codec, theme derivation, provider protocols, TTS
  cache, folder codec) is pure Kotlin in `domain/` with no Android dependencies and is unit-tested on the JVM.
  The repository interfaces keep Room swappable later (needed for the in-memory/mirror tests).
- **Room**: version 1, `exportSchema = false`. Every syncable entity has `id` (UUID string), `createdAt`,
  `updatedAt`, `deleted` (soft-delete tombstone). Messages keep `alternates: List<String>` (raw text),
  `selectedAlternateIndex`, and parallel `alternateMeta` (`completedMilestoneIds`, `partial`).
  Chats + messages + pinned memories + scenario state cascade on hard delete (soft delete is used in the app).
- **Secrets**: API keys live only in `KeystoreSecretStore` (AES-256-GCM key in AndroidKeyStore, ciphertext in
  private prefs `olchat_secrets.xml`). Keys: `provider_key_<configId>`, `tts_elevenlabs_key`, `tts_openai_key`.
  Never in Room, DataStore, exports, folder mirror, backup rules (`olchat_secrets.xml` excluded).
- **Cleartext policy**: `res/xml/network_security_config.xml` forbids cleartext for `spacegd.online` (+subdomains)
  and base-config allows it only because Android cannot express "private IP ranges" in XML; the code enforces it
  twice: `CleartextPolicy.isAllowed(url)` before every request and an OkHttp interceptor
  (`CleartextNotAllowedException`). Only loopback, 10/8, 172.16/12, 192.168/16, 169.254/16, 100.64/10, IPv6
  fc00::/7 & fe80::/10 and `.local/.lan/.home/.internal/.home.arpa` hosts may use http://.
  UI shows a visible warning for http:// addresses.
- **Providers**: `ChatProvider` interface; `OllamaProvider`, `OpenAiProvider` (+ `OpenAiCompatibleProvider`
  subclass), `AnthropicProvider`; pure protocol objects (`OllamaProtocol`, `OpenAiProtocol`, `AnthropicProtocol`)
  + `SseAccumulator`. Streaming via `callbackFlow` on OkHttp's callback thread; cancelling the collector cancels
  the call. Retries (`retrySafe`, 3 attempts, 300ms×3 backoff) are used only for idempotent metadata calls
  (model lists, connection tests) — never for chat, never after partial output. Error mapping in `ProviderErrors`.
  Base URLs: Ollama `http://localhost:11434` fallback (UI guides LAN address), OpenAI `https://api.openai.com/v1`,
  Anthropic `https://api.anthropic.com` (headers `x-api-key`, `anthropic-version: 2023-06-01`), compatible =
  user URL (usually ends with `/v1`). Reasoning models (`o1*`, `o3*`, `o4*`, `gpt-5*`) hide sampling controls and
  use `max_completion_tokens`.
- **Generation settings**: `GenerationSettings` (full) + `GenerationOverrides` (nullable, for character and chat
  overrides). Resolution: Balanced defaults → provider config → character → chat, then clamped to
  `ProviderCapabilities` (from provider + model). If clamping/override moves temperature/top-p/max-tokens away from
  the preset, the label becomes "Custom". Capabilities: Ollama (temp 0–2, topP 0–1, topK 1–100, repeat_penalty
  0.5–2, maxTokens 1–32768, seed, ctx 8192); OpenAI (temp 0–2, topP, frequency/presence −2..2, maxTokens 1–16384,
  seed, ctx 128k; reasoning variant hides sampling, ctx 200k); Anthropic (temp 0–1, topP, topK 1–500, no repetition
  mechanism, maxTokens 1–64000, no seed, ctx 200k); OpenAI-compatible = OpenAI standard without reasoning special
  cases. Avoid repetition maps: Ollama repeat_penalty (1.1/1.2/1.35), OpenAI frequency/presence (0.3/0.2, 0.6/0.4,
  1.0/0.7), hidden where `repetition == NONE`.
- **Message parser** (`domain/format/MessageParser.kt`): single streaming-capable parser; outermost delimiter wins;
  `**bold**` literal markers (rendered bold by `BoldText.split`); `\` escapes; code spans/fences literal; unclosed
  action/quote runs to end; hidden marker `[[milestone_done]]` stripped before parsing.
- **Reveal timing**: `RevealTiming.MS_PER_WORD = 100`; word k appears at start + (k−1)×100 ms; N-word message
  completes at (N−1)×100 ms. `RevealTiming.visibleText(raw, k)` returns the prefix cut right after the k-th visible
  word, which is rendered with the same streaming parser (styled spans stay intact, no flicker).
- **Prompts** (`PromptBuilder`): system sections in order = character definition → persona → pinned memories →
  rolling summary → format rule (if enabled: character toggle ?: global default) → hidden scenario instruction.
  Format rule text is fixed (third-person actions in *asterisks*, first-person dialogue in "quotes", present tense,
  full example with the character's name/pronouns; pronouns "none"/blank → always use name). Group chats pass
  `otherParticipants` and get a group note.
- **Context management**: `TokenEstimator` = (chars+3)/4. `ContextBudget.plan`: threshold 70% of limit, target 55%,
  `MIN_RECENT_KEEP = 4` newest messages always kept, warning at 85%. Summaries use the same provider with
  `PromptTemplates.summarize`. Context limit per provider config is user-editable (`ProviderConfigEntity.contextLength`).
- **Scenarios**: `ScenarioStateMachine` (pure) handles marker completion (active only), rewind/delete revert
  (earliest affected milestone → ACTIVE, later completed/active → PENDING), alternate switch revert / re-complete,
  manual complete/skip/reset, milestone deletion normalization. `ChatRepository.storeReply()` strips the marker,
  stores it in `AlternateMeta.completedMilestoneIds`, reconciles state. Director prompt includes ONLY the active
  milestone; the optional "one-line hint about the next" is intentionally omitted so future beats can never leak.
  Flexible vs strict order currently only differs in that manual completion/skip may target any milestone; the
  active beat is always the first unfinished one.
- **Character Card V2**: standard fields at `data.*`; OLChat extras under `data.extensions.olchat`
  (`tagline`, `pronouns`, `category`, `language`, `voice_id`, `tts_provider`, `format_rule_enabled`). PNG export
  embeds base64 JSON in a `tEXt` chunk keyword `chara` right after IHDR; import reads `tEXt` (and uncompressed
  `iTXt`). V1 flat cards are accepted. Style check hints are shown on import (never edits/regenerates).
- **Themes**: built-ins light/dark/amoled/ocean/forest/sunset/lavender + `system` pseudo-id; custom themes in Room
  (`themes`). `TextStyleSpec.color == null` = automatic (character styles follow `textPrimary`, user styles follow
  contrast color of `userBubble`). Appearance settings (themeId, dynamicColor, corner radius, bubble opacity,
  font size, message spacing, show avatars) live in DataStore. Contrast warnings use WCAG ratio < 3.0 (advisory).
  Dynamic color (Material You, API 31+) injects `DynamicPalette` derived from the system scheme.

## Milestone status

- [x] M1 core code: providers, presets, secrets, settings — UI flows pending (this commit: core + tests)
- [x] M2..M7 pure logic/tests partly in place (parser, prompt builder, scenario engine, card codec, theme catalog)
- [ ] UI for M1–M7 (in progress)
