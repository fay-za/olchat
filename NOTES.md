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
- Backend (`/server`, milestone 8): Node.js + Fastify + mysql2 + bcryptjs + JWT (`jsonwebtoken`), `node:test`. Self-hosted REST API in front of MySQL (or an in-memory repo for dev/tests).
- Default character server: `https://spacegd.online/olchat-api` (configurable in Settings → Server and sync).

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
  NOTES.md, SETUP.md, README.md       docs (SETUP.md is the end-user guide)
  server/                             Node.js + Fastify API (src/, migrations/, test/, deploy/, README.md)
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
  server/                             Node.js + Fastify API + AI proxy (ai.js) + built web client (server/public)
  web/                                React 18 + Vite 6 PWA source (npm ci, npm test, npm run build → server/public)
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

## Web client (web/) and AI proxy

- **Stack**: React 18 + Vite 6, plain JS (no router/state library; tab state + DataStore subscription via
  `useSyncExternalStore`). Built files are committed in `server/public/` so a server deployment needs no Node build
  step (`cd web && npm ci && npm run build` only after changing the frontend; `npm run dev` proxies `/olchat-api` to
  `http://127.0.0.1:8787`).
- **Data**: `web/src/lib/store.js` (`DataStore`) stores the same rows as the Android Room/sync model
  (`characters`, `personas`, `scenarios`, `chats`, `messages`, `pinnedMemories`, `chatScenarioStates`) in
  IndexedDB (`idb.js`, localStorage fallback; keyed per account id), marks dirty rows, auto-syncs 1.2 s after local
  edits, every 20 s while visible and on `online`; `sync/push` then `sync/pull` using the pure LWW merge in
  `sync.js` (local-only fields preserved: chat `sharedGroupId`, message `senderName/synced/sharedSeq`, character
  `card.local` and `card.avatarData`). So web edits appear on the phone and vice versa.
- **Prompting** (`prompt.js`) mirrors Android's `PromptBuilder` section order/format rule/group notes and scenario
  director text; `buildChatHistory` prefixes group speakers and other shared-group senders. Missing features vs
  Android: no scenario auto-judge (manual “Mark beat done” updates `chatScenarioStates`), no summary auto-generation
  (edit `summaryText` manually), no rewinds/branches, no AI-assisted creation, no voice/TTS, no themes/wallpaper
  editor, no card import/export, no admin UI.
- **AI proxy** (`server/src/ai.js` + routes `POST /ai/chat`, `POST /ai/models` under the API prefix): auth required;
  the browser sends its own provider config + key per request (config lives in browser `localStorage`, never synced
  or stored server-side; keys are not echoed in upstream errors). `/ai/chat` forwards to OpenAI/Anthropic/Ollama/
  OpenAI-compatible, normalizes SSE/NDJSON to `{type:'delta',text}`, `{type:'done'}` or `{type:'error',kind,status,
  message}` events. `baseUrl` allows https anywhere, plain http only for loopback/private/LAN hosts (Ollama default
  `http://127.0.0.1:11434` is the server host). No TTS proxy (voice is out of scope for the web v1).
- **Static hosting** (`server/src/app.js` + `config.web`): `@fastify/static` serves `server/public` at `/olchat/` and
  at `<basePath>/web/` (zero-Apache-change fallback); unknown non-file paths under those prefixes fall back to
  `index.html` (SPA), `/olchat` and `<basePath>/web` redirect to trailing slash, API 404s stay JSON.
  `deploy/apache-olchat-api.conf` now proxies `/olchat` too and uses a 300 s timeout for `/olchat-api` streaming.
  Env: `OLCHAT_WEB_ENABLED` (default true), `OLCHAT_WEB_BASE` (`/olchat`), `OLCHAT_WEB_DIR` (`server/public`).
- **Logo/branding**: the web client uses the Android launcher icon — deep purple → near-black → teal gradient with
  the white elliptical ring mark (`web/public/icon.svg`, rasterized `icon-192.png`/`icon-512.png` with rsvg-convert)
  in the header, login card, favicon, manifest and loading splash. PWA: `manifest.webmanifest` + `sw.js` (shell and
  hashed assets cached; never intercepts `/olchat-api/` calls except `/web/assets/`; offline navigation falls back to
  the cached shell for `/olchat/`).
- **Shared group chats on web** (`shared.js`, `ChatScreen`, `FriendsScreen`, `ChatModals`): same protocol as
  Android — share group chat (`POST /groups` with chat id), invite mutual friends, accept/decline invitations and
  import roster characters by id + mirror chat id + messages, 4 s polling while the chat is open, outbox for
  unsent messages (`synced=false`) flushed on poll, owner leaving closes the group; server groups list with Open /
  Invite / Leave on Friends. Regenerated alternates in shared chats are local-only (server messages are immutable).
- **Published avatars on web**: pictures are compressed in the browser canvas (`image.js`) to ≤16 KB JPEG data URL
  stored in `card.local.avatarData` and sent as `avatarUrl` on publish; importing copies `card.avatarData` locally.
  Publishing uses `PUT /characters/:id` and falls back to `POST /characters` on 404, like Android 0.12.2.
- **Smoke-tested in headless Firefox** against a local mock-mode server with seeded data: login screen, chat list,
  chat screen (greeting/messages/alternates), chat settings modal, group-share → invite modal, Discover feed +
  character detail modal, Friends (incoming request), Characters, Settings, and a full streaming reply through the
  AI proxy to a local mock OpenAI-compatible upstream (message + reply then appeared in `/sync/pull`). Test scripts
  and screenshots were throwaway files in `/tmp/opencode`, not committed. Still not tested on a real phone browser
  or against real providers/MySQL.

## Tests (JVM unit tests — all passing: `./gradlew testDebugUnitTest`)

- `MessageParserTest` — every rule/example of section 6.3 (delimiters, outermost wins, bold, escapes, code spans,
  apostrophes, curly quotes, multiline, empty segments, `5 * 3`, hidden markers, unclosed delimiters while
  streaming and at the end) + `BoldText` splitting.
- `MessageFormatTests.kt` — `StyleCheckTest` (first-person actions, unquoted speech, placeholders, numbers ignored),
  `RevealTest` (word counting, 100 ms cadence with fake clock, skip, stop with partial text, prefix rendering,
  `RevealPolicy`: instant on/off, animations disabled, only newest live message).
- `GenerationPresetsTest` — preset values, reply length → max tokens, avoid-repetition mapping per provider,
  clamping (Anthropic 0–1), Custom label rules, creativity slider, reasoning-model capability hiding, override
  resolution order provider → character → chat, quick-sheet overrides.
- `ProviderProtocolTest` — OpenAI/Ollama/Anthropic request-body mapping, SSE accumulator, stream event parsing,
  model list parsing, error mapping & plain-language messages, cleartext policy, base-URL normalisation.
- `ProviderStreamingTest` (MockWebServer) — real OkHttp streaming paths for Ollama NDJSON, OpenAI SSE (+ Bearer
  header), OpenAI-compatible without a key, Anthropic SSE (`x-api-key`, `anthropic-version`, system extraction),
  401/429/404 mapping, timeout mapped once with **no automatic retry** of a chat request, model lists and
  `testConnection`, cleartext to public hosts blocked before any request.
- `PromptAndScenarioTest.kt` — `PromptBuilderTest` (section order, optional sections, format rule toggle matrix,
  pronouns/name fallback, group per-speaker rule, only-active-milestone leakage check, templates),
  `ContextBudgetTest` (70% trigger, 55% target, min recent keep, near-limit flag), `ScenarioStateMachineTest`
  (initial/advance/active-only, revert on delete/rewind, alternate swipe revert + re-complete, manual
  complete/skip/reset, edited scenarios).
- `CardAndThemeTest.kt` — built-in themes incl. Familiar (Character.AI-style light palette) and Cleaner (JanitorAI-style default); Character Card V2 decode (extensions + V1 compat), encode round trip, PNG tEXt `chara`
  embed/extract/replace with a real PNG, error handling; `ThemeCatalogTest` (built-ins readable, system theme,
  custom + dynamic palette, automatic text styles, contrast warnings, JSON round trip + legacy/bare imports).
- `TtsTest.kt` — `TtsCache` (keys, hits, LRU eviction, clear), `TtsChunker` (sentence + hard split),
  ElevenLabs/OpenAI TTS wire format & error mapping via MockWebServer.
- `MirrorAndEngineTest.kt` — `MirrorTest` (atomic temp-then-replace writes, manifest last, incremental writes,
  stale file removal, full scan round trip incl. card/entity fidelity, corrupt + newer-schema files skipped and
  reported, **API keys never in any saved file**, restore planning, last-write-wins merge with tombstones,
  delete only-chats / everything), `ChatEngineTest` (streamed deltas → Done, prompt section order reaching the
  provider, error → Failed/ProviderException, format rule disabled per character).

- `PromptAndScenarioTest.kt` also has `GroupDirectorTest` — round-robin group turn-taking, `@Name` mentions
  (case-insensitive, unknown mention ignored), history prefixes only in group chats, group prompt section.
- `SocialTest.kt` — `SocialMapperTest` (group character → private local copy with same id, chat uses group id as chat/sharedGroupId, message mapping for own/friend/character messages, shared-chat ordering by seq then outbox), `SocialApiTest` (MockWebServer routes/payloads for friends, search, group create/invite/accept/decline/cancel, message polling and posting).
- `UpdateCheckTest.kt` — version parsing/normalisation, strict newer-only comparison, release payload → notice (draft/pre-release/older ignored, non-https URL falls back to the release page, first bullet line only), GitHubRelease JSON decode.
- `SwipeGestureTest.kt` — slop, exit side (old bubble leaves toward the swipe side), swipe-left next/regenerate rules, generating guard, swipe-right previous only, drag fade floor, incoming slide-in side.
- `ServerSyncTest.kt` — `AvatarUploadTest` (avatar data URL round trip + validation, ~16 KB compression planner, RemoteCharacter card.avatarData decode), `ServerApiTest` (MockWebServer: register + invite code, error envelope mapping, 401 →
  refresh → retry with token rotation, failed refresh clears the session, sync push/pull round trip, logout,
  health/unreachable server, URL validation, discovery queries signed out/in, like/unlike/comment/follow/
  publish/unpublish requests, signed-out community actions rejected), `SyncMapperTest` (Room entity ↔ server row
  round trips incl. card._olchat local-only fields and `serverId`, last-write-wins decision table).
- Server: `server/test/api.test.js` (node:test + Fastify inject + in-memory repo: auth/refresh reuse detection,
  registration controls, characters, discovery/filters/feed, comments/likes/follows, admin, owned-data CRUD,
  sync push/pull LWW/conflicts/tombstones/ownership, migrations idempotency + checksum, error handling + rate
  limit) and `server/test/integration.test.js` (real MySQL, skipped unless `MYSQL_TEST_*` is set).

UI tests (Compose) live in `app/src/androidTest/java/com/olchat/app/UiTests.kt` (message bubble rendering,
long-press, reveal skip, generation panel presets/hidden controls). They compile
(`./gradlew compileDebugAndroidTestKotlin`) but were **not run** — no emulator/device here. Run with
`./gradlew connectedDebugAndroidTest`.

Lint: `./gradlew lintDebug` → 0 errors, 0 warnings ("No issues found").

## Milestone status (milestones 1–11 + 0.12.0 social update)

- [x] M1 setup & providers: Gradle project, NOTES/.gitignore, Hilt + Navigation skeleton, Keystore secret store,
  ChatProvider + Ollama/OpenAI/Anthropic/OpenAI-compatible (streaming, Stop, model lists, error mapping),
  guided Add/Edit-provider flow with Test connection, beginner generation settings (+Advanced), unit tests.
- [x] M2 local chat: Room model, characters + editor, Card V2 import/export (UI: import screen, export from
  profile menu), personas, prompt builder, chat screen with streaming, alternate arrows + swipe/regenerate,
  edit, delete, rewind + Undo, branch, multiple chats per character, pinned memories, tests.
- [x] M3 message format: format rule in prompts, parser + tests, one-bubble styled rendering with four text
  styles (in theme editor), show asterisks/quotes/new-line settings, "+" menu insert pair buttons, copy
  message / copy dialogue only, Instant replies with reveal timing + tests, typing indicator, TalkBack
  complete-message description, system animation-scale check.
- [x] M4 layout & customization: bottom navigation (Home, Create, Chats, Settings) and all screens of 11.1,
  built-in themes (light/dark/AMOLED + ocean/forest/sunset/lavender + follow system + Material You), custom
  theme editor with live preview, contrast warnings, appearance settings, wallpapers (global + per character +
  per chat), full settings structure. Server & Account sections are intentionally absent until M8 (no dead UI).
- [x] M5 persistent storage: SAF folder mirror (`FolderFs`/`SafFolderFs`, atomic per-file writes, manifest,
  debounced auto-save), restore flow (launch offer when DB empty; merge/replace when both have data), Auto
  Backup rules (excluding `olchat_secrets.xml`), Data and storage screen (folder, size, change, backup now,
  restore, auto-save, delete with typed DELETE + only-chats/everything), tests.
- [x] M6 scenarios: data model, editor (add/edit/reorder/delete beats, pacing hints, linked character, order
  mode, Try it), director prompt (active milestone only), completion marker strip + metadata, revert logic,
  optional judge call, progress sheet with spoiler-safe default + reveal toggle, optional top-bar indicator,
  manual complete/skip/reset, attach/detach/switch, tests.
- [x] M7 text-to-speech: `RemoteTtsProvider` + ElevenLabs + OpenAI TTS + Android built-in engine, voice per
  character with preview, audio cache with size limit + clear, chunked synthesis/playback, auto-speak when the
  reveal starts, dialogue-only by default with "Also read actions", audio-focus pause/resume/stop, tests.
- [x] M8 backend/accounts/sync: `server/` (Fastify + MySQL/memory repos, migrations, rotating refresh tokens
  hashed server-side, characters/discovery/community/owned-data/sync/admin routes, OpenAPI docs, systemd +
  Apache deploy files, node:test suite). App: `ServerApi` (tokens only in `KeystoreSecretStore`, 401 → refresh →
  retry serialised to protect single-use refresh tokens), `SyncMapper` + `SyncRepository` (push rows changed
  since last sync, pull since last sync, Room-side LWW merge by `updatedAt`, tombstones propagate), Settings →
  Account (sign in / create account / invite code / sync now / email / change password / delete account / sign
  out) and Settings → Server and sync (server URL, test connection, auto-sync toggle, last sync). Auto-sync on
  app start (StartupViewModel) and after replies (ChatViewModel), never for API keys/themes/settings.
- [x] M9 group chats + voice calls: Create → Group chat selects 2+ characters (+ optional title/persona); the
  speaker is chosen by `@Name` mention or round-robin (`GroupDirector`), empty Send lets the last speaker
  continue, group history sent as `Name: message` with a GROUP CHAT prompt block, per-speaker typing bubble.
  Voice calls: phone icon in the chat top bar opens a full-screen call overlay (RECORD_AUDIO requested only in
  the call): newest character message is read aloud over TTS (voice per character, Instant replies bypassed),
  `SpeechRecognizer` listens for one utterance, sends it, speaks the reply, repeats; mic mute/unmute and a
  typed fallback are always available. Rolling summaries + context meter were already in place.
- [x] M10 discovery/community: Discover screen (search, sort New/Trending/Featured/For you, category chips,
  paging) reachable from Home; public character page (full text, like, comments add/delete, follow creator,
  creator profile + their characters, "Chat with" imports a private local copy linked by `serverId` and opens a
  chat, "Add to library" only imports); publish/unpublish/update-public-copy from the local character profile
  when signed in. Room v2 migration adds `characters.serverId`.
- [x] 0.12.0 social update (post-milestone feature release):
  - **Friends (mutual)**: server `friend_requests` + `friendships` (migration `002_social.sql`); endpoints
    `GET /friends`, `GET /users/search?q=`, `POST /friends/requests` (by username; sending to someone who already
    asked you auto-accepts), `POST /friends/requests/:id/accept|decline` (sender cancels with decline),
    `DELETE /friends/:userId`; creator profiles now include `isFriend`. App: Settings → Friends screen (search &
    add, incoming/outgoing requests, friends list with remove, group invitations) + Settings root "Friends" card.
  - **Shared group chats**: server tables `group_chats`, `group_chat_members`, `group_chat_characters`,
    `group_chat_invites`, `group_chat_messages` (auto-increment `seq` for polling). Endpoints under `/groups`
    (create idempotent with the chat's UUID, list, get, rename, leave, messages `?since=<seq>` + idempotent POST
    with client UUID, invites list/create/accept/decline/cancel); invites are allowed only between mutual friends.
    App: group chat menu → "Invite friends to this group" creates the shared group (same id as the local chat,
    character roster uploaded with the same character ids) and lists mutual friends to invite. Invited friends
    accept in Settings → Friends → Group chat invitations: the group's characters are imported as private local
    copies with the same ids, the chat is created with `sharedGroupId = group id`, and history is imported.
    While a shared chat is open, the app polls every 4 s: it pushes local messages not yet on the server (`synced=false`
    outbox, including AI replies generated on this device) and pulls newer messages by `seq`; ordering is by `seq`
    with pending outbox messages at the end. Other members' text messages are stored with `senderName` and shown as
    incoming bubbles under their username. Room v3 migration adds `chats.sharedGroupId`, `messages.senderName`,
    `messages.synced`, `messages.sharedSeq` (local-only fields preserved across personal sync).
  - **Published characters hidden from their author (reverted in 0.13.2)**: 0.12.0 filtered the viewer's own public
    characters out of `/characters`, `/feed`, `/characters/:id/similar` and `/users/:id/characters`, and the Discover
    client dropped `creatorId == me`. 0.13.2 removes those filters again: authors see their published characters in
    Discover, and "Chat"/"Add to library" reuse the author's local character (linked by `serverId`) instead of
    importing a duplicate (Android `PublishingRepository.importToLibrary` and web `localForRemote` match `serverId`
    on any source type, preferring the LOCAL copy).
  - **Chat opens the latest chat**: the Chat button on a character profile (and Discover's "Chat with …") opens the
    most recent one-on-one chat with that character; a new chat is created only when none exists (the explicit
    "Start a chat with a scenario…" action still creates a new chat).
  - **Swipe animation**: dragging the newest character bubble moves it with the finger and fades it; past the
    threshold the old answer slides off left while fading out, then the next alternate or a regenerated reply fades
    and slides in from the right (right swipe to the previous alternate mirrors it). If generation ends with no new
    text, the old bubble returns. Pure rules in `domain/chat/SwipeGesture.kt` (tested), animation state in
    `ui/screens/chat/SwipeBubbleState.kt`.
  - **Server redeploy needed for 0.12.0**: copy the updated `server/` code, run `npm run migrate` (applies
    `002_social.sql`), restart `olchat-api`.
- [x] 0.12.1: swipe exit direction fix (the old bubble now leaves to the side the user swiped: `SwipeGesture.exitOffset`
  = direction * width * 1.15, incoming from the opposite side) and in-app update notice: `domain/update/UpdateChecker.kt`
  (pure version parsing/comparison: "v0.12.1" > "0.12.0", missing parts = 0, drafts/pre-releases ignored, first
  non-heading note line) + `data/update/UpdateRepository.kt` (GET `https://api.github.com/repos/fay-za/olchat/releases/latest`
  with OkHttp on IO; any failure = no notice). `StartupViewModel` checks on start and shows `UpdateBanner` on Home
  (View release → release page, Not now → dismissed tag stored in `AppSettings.updateNoticeDismissedVersion`, a newer
  release shows again); Settings → General → Updates has `UpdateCheckRow` (manual check, "You're on the latest version"
  or link button).
- [x] M11 polish/final docs: README, SETUP (server deployment, speech-to-text/voice calls, troubleshooting),
  NOTES, version `0.13.1` (versionCode 19), lint clean, 152 JVM unit tests; server 20 pass + 1 optional MySQL
  integration test skipped; web 10 node:test tests; headless-Firefox smoke screenshots of the web UI.

## Known limitations / not verified here

- **No device/emulator**: no UI flow was executed. Compilation, unit tests, androidTest compilation and lint
  are green. Manual testing on a real device is required (especially: SAF folder picker flows, Photo Picker,
  speech engines, audio focus, streaming reveal behaviour, Material You dynamic colour).
- **Android built-in TTS** (`TtsManager.playAndroid`) and **audio focus** could not be exercised on a JVM.
- **FolderFs (SAF)**: DocumentFile has no atomic replace; writes use temp file → delete old → rename (documented
  in `SafFolderFs.write`). Rename across the same parent directory is atomic on normal Android storage.
- **Blur** on wallpaper images uses `Modifier.blur`, which is a no-op below Android 12 (noted in the UI).
- **Cleartext**: base-config allows cleartext in XML (Android cannot restrict to private IPs there) but
  `spacegd.online` (+subdomains) is explicitly HTTPS-only in the config, and `CleartextPolicy` + the OkHttp
  interceptor reject `http://` to anything that is not loopback/private/LAN. Unit-tested.
- **Flexible scenario order**: manual complete/skip may target any beat in both modes; the character always
  works on the first unfinished beat, and a single `[[milestone_done]]` marker completes the active beat.
- **Transcript/settings JSON import**: transcripts can be shared as text/JSON and everything (incl. settings,
  chats, characters, themes) is exported/imported through the folder mirror. A separate "import transcript"
  UI is not implemented.
- Chat export/share never includes hidden scenario instructions or API keys (system prompt is not exported).
- **Publish recovery (0.12.2)**: if the published copy vanished on the server (404 — e.g. an earlier half-finished
  unpublish), "Update public copy" transparently creates a fresh public copy via POST and stores the new server id
  (`ServerApi.publishCharacterRecovering`); "Unpublish" treats an already-gone copy (404) as removed and clears the
  local `serverId` (`deleteRemoteCharacterIfExists`). Other errors still surface normally.
- **Published characters and their author**: discovery hides a character from its owner (server filters own rows from
  `/characters`, `/feed` and `/similar` for a signed-in viewer; the client also drops `creatorId == me`), and
  `/users/:id/characters` returns nothing to the author themself, so the public copy never shows on the author's
  client — they keep using the local character. Other users see the public copy as usual.
- **Chat button on a character profile / Discover**: opens the latest existing one-on-one chat with that character;
  only creates a new chat when none exists (or when "Start a chat with a scenario…" is tapped).
- **Secret storage (SecretStore.kt)**: values are AES-256-GCM encrypted with a non-exportable Android Keystore key;
  writes use `commit()` (not `apply()`) so saving a key survives an immediate force-stop/swipe-away, all Keystore
  access is serialised so concurrent first saves cannot create two master keys, and reads never generate a key
  (a decrypt failure is logged under tag `SecretStore` and returns null instead of silently minting a new key).
- **Image picker (FileStore.importImageFromUri)**: bounds decoding uses `inJustDecodeBounds=true`, which returns a null
  Bitmap by design; the old code null-checked that return value and silently rejected every picked image. Fixed in
  0.11.2 (avatar, persona avatar, wallpapers, chat wallpaper). Not re-verified on a device here.
- **MySQL fixes (post-0.12.0)**: removing any row through the REST API (unpublish/delete character, persona, scenario, chat,
  message, pinned memory) failed on MySQL because `sync_tombstones.id` is CHAR(36) while `addTombstone` wrote a longer
  composite key — it now writes a UUID. Updating a character (`PUT /characters/:id` and sync-push updates) bound 19
  parameters to an 18-placeholder UPDATE — `updateCharacter` now slices off `createdAt`. `server/test/mysql-params.test.js`
  runs every `MySqlRepository` method against a fake pool that asserts placeholder/parameter counts match.
- **New in M8–M10 and NOT exercised on a device/emulator here**: Account & Server settings, sign-in/register
  against a real server, sync between two devices, Room migration v1→v2 (only compile/unit tested), Discover
  flows, publishing, group chat creation/turn-taking UI, voice call overlay (SpeechRecognizer + TTS loop,
  runtime RECORD_AUDIO prompt, audio focus with speech recognition). The server API itself is covered by
  `server/test/api.test.js` against the in-memory repo; MySQL was not available here, so `mysql.js` and the
  migrations were only reviewed, not executed (run `npm run test:integration` with `MYSQL_TEST_*` + verify
  `npm run migrate` on a staging database before relying on it).
- Server sync rows: `chatSummaries`/`appearance`/`likes` are supported by the server, but the Android client
  keeps rolling summaries on `ChatEntity` (synced as part of the chat row), doesn't sync appearance settings
  or likes (local favorites travel in `card._olchat`). Public character avatars ARE uploaded since 0.11.3:
  `FileStore.compressAvatarForUpload` re-encodes the avatar as a JPEG of at most ~16 KB (stepping dimension/quality
  via `AvatarCompressor`), sent as `avatarUrl = data:image/jpeg;base64,...` on publish; the server stores it in
  `card.avatarData`, keeps it across edits and sync pushes, and the app decodes it for Discover/creator avatars and
  saves it as a local avatar file on import/sync pull. Not exercised on a device here.
- Voice calls: uses Android's default `SpeechRecognizer` (on many devices this is a Google/network service; if
  unavailable or offline the call overlay falls back to typing). TTS still uses the app's configured voice
  provider; call mode waits for playback to finish (up to 5 minutes) before listening again.
- Group chats: speaker choice is deterministic (mention or rotation) — no AI "director" call. Regenerating or
  continuing keeps the same speaker; rewinds/branches work as in one-on-one chats.
- **Shared group chats (0.12.0, unverified on a device)**: sync happens only while the chat is open (4 s polling, no
  push notifications/background sync). Each member's app uploads the selected text of its own messages; edits,
  deletes, rewinds, regenerated alternates and pinned memories are NOT propagated to other members, and only the
  newest selected alternate travels. The character roster is a snapshot from when the group was shared; later
  character edits, new characters or removed characters are not synced. Accepting an invite imports the roster as
  private local copies (by id) and the chat id equals the group id. The group owner leaving closes the group for
  everyone; there is no UI to leave a shared group yet (API only). A friend who accepts on a second device re-imports
  the same group/characters by id. The server `002_social.sql` migration and new routes are covered by the in-memory
  server tests, not executed against MySQL here.
- Error banner on the character profile is reused for publish notices (shown in error colour).
- **Web client limitations**: browser-local AI configs/keys are not synced between browsers; the server sees each
  AI key transiently while proxying that request; Ollama reachable by the server host (or a LAN URL); shared-group
  limitations mirror Android (open-chat polling only, immutable server messages, snapshot roster, owner leaving
  closes the group); PWA offline shell works only from the canonical `/olchat/` path (the `/olchat-api/web/` fallback
  is network-only); no admin UI. Server AI proxy/static tests are in `server/test/ai.test.js`; web pure-logic tests
  (prompt, sync merge, scenario state, API client refresh/SSE, DataStore sync, shared groups) are in
  `web/test/pure.test.mjs` (10 tests, `cd web && npm test`). Server `npm test`: 20 pass, 1 optional MySQL test
  skipped. Android tests (148 JVM tests at 0.13.0).
- **0.13.1 fixes** (same session as the web release):
  - **Relaxed message format rule** (`FormatRule` in `PromptBuilder.kt`, mirrored in `web/src/lib/prompt.js`): prefers the short/first name (`FormatRule.shortName`: "Mira Nightshade" -> "Mira", "Dr. Mira Vane" -> "Mira", "Professor Wren" -> "Wren") and says the full name need not be repeated; with pronouns set the examples use them ("*Mira picks up her pen...*", "*She steps closer.*"); with pronouns unset it no longer forces name-only narration (uses "a pen" in the example and allows pronouns that fit the description, kept consistent). `characterSection` pronoun note softened the same way. Tests updated in `PromptAndScenarioTest` + `web/test/pure.test.mjs`.
  - **Always-follow chat auto-scroll** (Android `ChatScreen` + new `domain/chat/ChatAutoScroll.kt` + `ui/screens/chat/ChatAutoScroll.kt`): removed the `atBottom` gating and the instant `scrollToItem` reveal follower; a `snapshotFlow` `ChatScrollSignal` (item count, last bubble size, viewport end, newest text length, reveal message id + reveal word count) is collected with `collectLatest` + 50 ms coalescing, then `animateToBottomSmooth()` brings the newest item into view and eases the remaining overflow with a 260 ms `FastOutSlowInEasing` tween via `ChatAutoScroll.bottomOverflowPx` (so long replies taller than the screen reach their real bottom, not just their top edge). New messages, streaming tokens/lines and instant reveal all scroll down smoothly even if the user had scrolled up. Web `ChatScreen` uses `scrollIntoView({behavior:'smooth'})`. `AutoScrollTest` added (3 tests). Not exercised on a device.
  - **Session lifetime**: server defaults raised from 15 min / 30 days to 7 days (`ACCESS_TOKEN_TTL_SECONDS` default `604800`) and 90 days (`REFRESH_TOKEN_TTL_SECONDS` default `7776000`) in `server/src/config.js` + `.env.example`; existing `.env` files that still set `900` / `2592000` must update or remove those lines, then `systemctl restart olchat-api`. Keep JWT secrets stable. Tokens already issued keep their old expiry until the next refresh/sign-in. Documented in SETUP troubleshooting.
- **0.13.2**: own published characters are shown again in Discover / feed / similar / creator pages (server filters removed in `memory.js`, `mysql.js`, `app.js`; Android `DiscoverViewModel` filter removed; web `DiscoverScreen.localForRemote` matches own `card.local.serverId` copies). Opening/chatting with your own published character uses your local library copy instead of creating a duplicate import (`PublishingRepository.importToLibrary` prefers the non-SERVER local copy with that `serverId`; web `importRemoteCharacter` already reuses a matching `serverId`). Detail screens show a "your published character / uses your local copy" hint. Server test renamed/updated (`published characters are visible to everyone, including their author`); web test added for own-copy reuse. Server redeploy needed (server/src only; no migration); Android + web rebuild shipped in 0.13.2.
- **0.13.3 moderator account type**: `users.is_moderator` (migration `003_moderator.sql`); public users expose `isAdmin`, `isModerator`, `role` (`admin`/`moderator`/`user`). Server `staffOnly` guards `/admin/characters/:id` (moderators may delete only `visibility='public'` characters; admins any) and `/admin/comments/:id`; `DELETE /comments/:id` also allows staff; `/admin/users/:id/disable` stays admin-only. Memory + MySQL repos map/update `isModerator`. Grant via SQL `UPDATE users SET is_moderator = 1 WHERE username = '...'` (no restart). Android: `ServerUser.isModerator/role`, `ServerApi.adminDeleteCharacter`, Discover character page shows "Remove from server (moderator)" with a confirm dialog for staff, comment delete icons for staff, Account shows Moderator/Administrator badge; `DiscoverCharacterViewModel.deleteFromServer`. Web: `OLChatClient.refreshMe()` on app load, `adminDeleteCharacter`, staff delete button + hint in the character detail modal, removes the card from Discover/feed after deletion, clears local `serverId` if it was your own published copy, comment delete for staff, Settings shows role badge. Server tests: 21 pass + 1 MySQL integration skipped (new moderator role/delete/no-disable test + mysql-params updateUser with isModerator); Android 152 tests (ServerSyncTest checks adminDeleteCharacter path + ServerUser role decode); web 10 tests. No Android/web UI interaction test for the moderator buttons here (headless smoke not rerun). Also in 0.13.3: Home's top area (status-bar strip, banners and the Characters/Favorites/Discover tab selector) now uses one `surface` colour so the top bar matches the page select box; the page content below stays on `background`.
- **0.13.3 OTA updates (Android)**: `ReleaseAsset` + `UpdateInfo.apkUrl`/`apkSizeBytes`; `UpdateChecker.pickApkAsset` prefers `OLChat-*.apk` https assets from the GitHub release JSON; `UpdateRepository` now downloads the APK to `cache/updates/olchat-<version>.apk` with progress (`UpdateDownloadState` Idle/Downloading/Ready/Failed), verifies package name, newer versionCode and same signing certificate before finishing, and opens the system package installer through FileProvider (`res/xml/file_paths.xml` adds `updates`). Manifest adds `REQUEST_INSTALL_PACKAGES`; missing "install unknown apps" permission opens the system settings screen and shows a hint. `StartupViewModel` replaces the old dismissible home banner with a startup `UpdateDialog` shown on every launch while outdated (Later hides only for that session; Settings → Updates has Download & install / Install update / Retry). `MainActivity` home banner now only shows the folder reminder. `UpdateCheckTest` covers APK asset selection + updated release JSON decoding. Android tests: 153 pass, lint clean. Actual package-installer flow needs a device with an older installed build + a newer GitHub release to verify end-to-end (not run here).
- **0.13.4 remove Familiar and Cleaner themes (small OTA test release)**: dropped the `familiar` (Character.AI-style) and `cleaner` (JanitorAI-style) theme definitions and entries from `ThemeCatalog.builtIns`, so Appearance offers Light, Dark, AMOLED black, Ocean, Forest, Sunset and Lavender. An existing saved selection of a removed id resolves through the normal unknown-theme fallback to dark rather than crashing. `CardAndThemeTest` updated (built-in id list + removedThemes test). No server or web-client feature changes; web version bumped to 0.13.4 only. Published `OLChat-0.13.4.apk` (versionCode 22) so 0.13.3 installs can exercise the OTA prompt/download/package-installer flow.
- **0.13.5 localization + translate characters on copy**: Android supports English, Russian, Ukrainian, Spanish and French via `AppearanceSettings.language` ("system" or code, default "system"), `ui/i18n/I18n.kt` (`resolveLanguage`, asset loader, `LocalStrings`, a Material3 `Text` wrapper imported instead of material3.Text in all UI files that translates exact English keys at render time) and generated dictionaries `app/src/main/assets/i18n/{ru,uk,es,fr}.json` (1049 keys; unknown/dynamic strings fall back to English). Appearance has a Language pill row (`LANGUAGE_OPTIONS`). Web: `web/src/lib/i18n.js` loads `web/src/i18n/{ru,uk,es,fr}.json` (247 keys) via dynamic import, translates DOM text nodes + placeholder/title/aria-label/alt with a MutationObserver re-applying after React renders, and stores `olchat_web_lang`; Settings → Preferences has a Language select. Translations were machine-generated in batches (Google translate endpoint, build-time only, cached in /tmp) with manual overrides for key terms (Follow system, Character(s), translate-on-copy label); dynamic template strings containing inserted values remain English in this first pass.
  Character translation on copy: `domain/character/CharacterTranslation.kt` builds a strict-JSON prompt for all card text fields + tags and parses the reply with per-field fallback to the original and rejection of non-JSON answers; `DiscoverCharacterViewModel` (injects `ReplyGenerator`, `SettingsRepository`) offers `translateTarget` when the resolved app language is not English (hidden for own published characters), `setTranslateOnCopy`, and `translateRemote` using the default AI provider (no provider -> error, maxTokens min(2400, max(600, settings.maxTokens))) before `PublishingRepository.importToLibrary`; UI switch + progress labels on the Discover character page. Web mirror `web/src/lib/characterTranslate.js` + Discover detail checkbox/`translatedDetail()` calling `client.chatStream(aiPayload(defaultCfg, prompt))` before `store.importRemoteCharacter`. Tests: `CharacterTranslationTest` (3 tests) and `web/test/translation.test.mjs` (3 tests). Android 156 tests pass, lint clean; web 13 tests pass + rebuilt `server/public`; server 21 pass + 1 MySQL skipped.
- **0.13.6 server auto-updater service**: `server/deploy/olchat-update-server.sh` checks `https://github.com/fay-za/olchat/releases/latest` via redirect (no API quota), validates semver tag, compares with `/var/lib/olchat-updater/deployed-tag` using `sort -V`, downloads the tag tarball, validates required `server/` files, backs up current `src/public/package*.json/deploy` (keeps 5), swaps staged files, runs `npm ci --omit=dev` as the service user, runs `npm run migrate` as root with `/etc/olchat/olchat-api.env` sourced, restarts `olchat-api`, polls health at `OLCHAT_HOST/OLCHAT_PORT/OLCHAT_BASE_PATH/health` for 25 s, records tag, and on any failure restores the backup + reinstalls dependencies + restarts old service. Self-updates `/usr/local/sbin/olchat-update-server` and the systemd units from release `deploy/` best-effort. `olchat-update-server.timer` runs every 5 minutes (`OnCalendar=*:0/5`, `OnBootSec=1min`, `Persistent=true`); service is oneshot root with optional `/etc/default/olchat-updater`; `install-olchat-updater.sh` installs units/script and enables timer. Lock with flock; logs to journald. Tested locally with fake `npm`/`systemctl` + dummy health server: happy path (untracked -> v0.13.5, state written, migration files incl 003 installed, second run says up to date) and failure path (migration failure -> backup restored incl old marker, old service restarted, exit 1, no state written). Docs in SETUP step 8 + troubleshooting, server/README, README.
- **0.13.7 OpenAI-compatible TTS + ElevenLabs voice cloning**: `RemoteTtsProvider` methods take an optional `baseUrl`; new `OpenAiCompatibleTtsProvider` (`id = openai_compatible`, `POST {base}/audio/speech` with `{model,input,voice,response_format:"mp3"}`, optional Bearer key, voice discovery via `/audio/voices` then `/voices` with fallback to standard OpenAI names). New settings `openAiCompatTtsBaseUrl` / `openAiCompatTtsModel` / `openAiCompatTtsVoice` (DataStore keys, restoreSettings), optional `OPENAI_COMPAT_TTS_KEY` secret; Voice settings has an OpenAI-compatible provider pill and fields + KeyBox; Character editor provider pill + hint; TtsManager routes and includes baseUrl/voice in cache key. ElevenLabs `cloneVoice` posts multipart to `/v1/voices/add` (name, files, remove_background_noise) and parses `voice_id`; settings add `elevenLabsVoiceId` (default voice, empty = provider default) with `setElevenLabsVoice`; TtsManager prefers character/chat voice then default `elevenLabsVoiceId`. Voice settings has a clone section (`ElevenLabsVoiceCloneSection`): name field, 15-second in-app recording via `VoiceSampleRecorder` (MediaRecorder AAC m4a, RECORD_AUDIO permission, auto-stop at 15 s, DisposableEffect cleanup), audio file picker (<=20 MB, <=60 s via MediaMetadataRetriever), upload via `SettingsViewModel.cloneElevenLabsVoice` which sets the new voice as default; message/error UI and consent/plan hint. Tests: TtsProviderWireTest adds OpenAI-compatible (path/body/no-auth/auth/voice discovery/missing base URL) and ElevenLabs cloneVoice multipart tests; 158 Android JVM tests pass. i18n dictionaries regenerated (1083 keys). Web/server unchanged except version/public build.
- **0.13.8 chat input fix**: extracted `ChatInputBar` in `ChatScreen.kt` so the composer owns its `TextFieldValue` locally (typing no longer recomposes the whole chat screen and there is no `LaunchedEffect(draftText)` / dual-state draft sync racing with the IME). `ChatViewModel.send(text: String = draft.value)` now takes the live field text from the composer; previously `send()` read the separately synced SavedStateHandle draft, so a lag/empty draft could turn a typed message into `continueConversation()` (the character sending another message instead). The field clears immediately on send when non-blank; insert-formatting callbacks still update the saved draft. Also `VoiceCallOverlay` now requests microphone permission only when a call is actually active (`LaunchedEffect(call.active)`), not every time a chat screen opens. Tests: existing 158 JVM tests pass. Needs real-device keyboard check.
- **0.13.9 Voice settings typing fix**: the OpenAI-compatible TTS Base URL / Model / Default voice fields were bound directly to DataStore-backed settings and launched a settings write on every keystroke; each write caused a settings-flow emission that could overwrite the controlled text field with an older value (dropped or re-inserted letters). They now keep local `remember` state while typing and persist with a Save voice settings button (single `SettingsViewModel.saveOpenAiCompatTts` call, dirty/saved indicator); the API key field stays local/KeyBox. Voice/chat input changes from 0.13.8 remain. No server/web logic changes (version/public rebuild only). i18n dictionary regenerated (1085 keys). Tests: 158 JVM tests pass.
- **0.14.0 web client overhaul with Material Web**: added `@material/web@2.5.0` (buttons, icon buttons, outlined text fields, switch, filter chips, tabs/primary tabs, dialog, labs navigation bar/tab, linear progress, divider; imported in `main.jsx`). New `components/mw.jsx` React wrappers sync custom-element properties/events via refs (`MwButton`, `MwIconButton`, `MwTextField`, `MwSwitch`, `MwChip`, `MwTabs`, `MwNavigationBar`, `MwProgress`, `MwDialog`). `ui.jsx` Modal now uses `md-dialog`, Toggle uses `md-switch`; CSS appends M3 token mappings (`--md-sys-color-*`) + fixed bottom nav, create grid, dialog sizing, sliders, bubble appearance vars. App shell matches Android: bottom Material navigation Home/Create/Chats/Settings (old top tabs removed; Friends moved into Settings; Home has Material primary tabs Characters/Favorites/Discover). New `HomeScreen.jsx`, `CreateScreen.jsx` (new character, import Character Card JSON/PNG, new persona/scenario/group chat). `CharactersScreen` favoritesOnly prop + star toggle; `CharacterEditor` rewritten with MwTextField/MwButton/MwSwitch, card import (JSON/PNG, PNG also sets avatar), export JSON and PNG (canvas avatar + tEXt `chara`), favorite switch. New `lib/cardCodec.js` (Character Card V2 JSON encode/decode, V1 fallback, PNG tEXt/iTXt chara extract, tEXt embed with CRC32, base64 helpers) + `test/cardCodec.test.mjs`. `lib/config.js` THEMES presets (Follow system, Light, Dark, AMOLED black, Ocean, Forest, Sunset, Lavender) + prefs bubbleRadius/opacity/fontSize/messageSpacing/showAvatars/autoSpeak/speechReadActions/speechVoice/speechRate/speechPitch; `App.jsx` applies theme vars + appearance CSS vars. New `lib/speech.js` browser speechSynthesis helper (dialogue-only vs readActions, voice/rate/pitch, stop) + `test/features.test.mjs`; Settings adds Appearance card (theme chips, sliders, avatar switch), Voice (read aloud) card with test/stop, Characters card (persona/scenario modals), Friends card (FriendsScreen in md-dialog); Preferences language/format rule. ChatScreen adds read-aloud buttons, auto-speak new replies, edit dialog, rewind, branch, Material send/stop buttons; ChatSettings etc inherit md-dialog/md-switch. Web i18n dictionaries regenerated for new strings. Android only version bump; 158 JVM tests, web tests (cardCodec + features + existing) pass. Needs browser visual/device verification (Firefox headless smoke confirmed login + Home with Material Web nav/tabs/buttons/field renders).
- **0.14.1 web font icons**: added `@fontsource/material-symbols-outlined@6.0.0` (imported in `web/src/main.jsx`; bundled woff2, no external CDN), new `MdIcon` component in `ui.jsx` rendering Material Symbols ligature glyphs with fill/weight/optical-size variation settings, and `.material-symbols-outlined`/`.md-icon` CSS. Replaced emoji and Unicode symbol icons across the web UI: bottom navigation (Home/Create/Chats/Settings), Create cards (character/import/persona/scenario/group) and chevrons, character favourite star and search, Discover like heart, chat back/menu/read-aloud/regenerate/send/stop/alternate chevrons, chat status badges, persona default marker and story-beat milestone marks, modal close button. Build output and `server/public` rebuilt.
- Version: `versionCode 29`, `versionName "0.14.1"` — web font icons (Material Symbols replace emoji/symbol glyphs); includes 0.14.0 web Material Web overhaul, 0.13.9 Voice typing fix, 0.13.8 chat input fix, 0.13.7 OpenAI-compatible TTS + ElevenLabs voice cloning, 0.13.6 server auto-updater, 0.13.5 localization + translate character on copy, 0.13.4 removed Familiar/Cleaner themes, 0.13.3 moderator account type + OTA updates + Home top bar colour, 0.13.2 own published characters local copy, 0.13.1 format relaxation/smooth auto-scroll/session TTL, 0.13.0 web client + AI proxy
- Version: `versionCode 28`, `versionName "0.14.0"` — web client rebuilt with Material Web and closer to app parity (Home/Create/Chats/Settings bottom nav, favourites, appearance themes/bubbles, browser read-aloud, card JSON/PNG import/export, message edit/rewind/branch/read-aloud, material dialogs/fields/switches/chips/tabs); includes 0.13.9 Voice typing fix, 0.13.8 chat input fix, 0.13.7 OpenAI-compatible TTS + ElevenLabs voice cloning, 0.13.6 server auto-updater, 0.13.5 localization + translate character on copy, 0.13.4 removed Familiar/Cleaner themes, 0.13.3 moderator account type + OTA updates + Home top bar colour, 0.13.2 own published characters local copy, 0.13.1 format relaxation/smooth auto-scroll/session TTL, 0.13.0 web client + AI proxy (web client/PWA at `/olchat/`, same-account sync, streaming chat, library, Discover, friends, shared groups + stateless AI proxy + static hosting), 0.12.2 publish recovery after a vanished public copy, 0.12.1 swipe exit direction fix + in-app update notice, 0.12.0 friends (mutual), shared group chats with friend invitations, animated swipe-to-next-answer, hidden own published copies in Discover, Chat opening the latest chat, and the 0.11.x fixes.
- **Server redeploy needed for 0.13.0/0.13.1**: copy `server/` (includes `public/` web build + `ai.js` + updated `app.js`/`config.js`), `npm ci --omit=dev`, update Apache conf (now proxies `/olchat`, 300 s API timeout), `npm run migrate` (no new migration; idempotent), `systemctl restart olchat-api`; verify `/olchat/` and `/olchat-api/health`. Fallback web URL without the Apache change: `/olchat-api/web/`.

## Notes for the next session

- `RestoreOffer.MERGE_OR_REPLACE` is offered from Settings → Data and storage and when choosing a folder that
  already has data (a launch auto-prompt only fires when the DB is empty, to avoid nagging every start).
- `ServerPrefs` (DataStore-backed in `AppModule`) is the only non-secret server setting `ServerApi` reads;
  unit tests inject a fake.
- `SyncPushRequest` rows must be pushed in server `TYPE_ORDER` (chars/personas/scenarios/chats before
  messages/pinned/states); `SyncRepository` builds them from Room lists filtered by `updatedAt > lastSyncAt`.
- `ProviderConfigRepository.resolveFor` is the single place implementing chat > character > global priority.
- `ChatRepository.storeReply` is the single place that turns raw model output into stored messages and
  reconciles scenario state; reuse it for group chats / voice calls (voice calls ignore Instant replies).

