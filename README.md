# OLChat

OLChat is a free Android app for chatting with AI characters that have personalities. It is an original
Jetpack Compose app (no copied logos, icons, artwork or text) with no paywalls, subscriptions, message limits,
cooldowns or waiting rooms.

- Talk to characters with Ollama on your own computer, OpenAI, Anthropic (Claude) or any OpenAI-compatible endpoint.
- Character editor, Character Card V2 import/export (JSON + PNG), personas, pinned memories, rewinds, branches,
  alternate replies and multiple chats per character.
- Story scenarios: ordered story beats the character steers toward without ever spoiling them.
- Themes (built-in presets, Material You and a custom editor), four customizable text styles, wallpapers.
- Text-to-speech: Android built-in (free/offline), ElevenLabs, OpenAI TTS or any OpenAI-compatible `/audio/speech`
  endpoint (custom base URL, model, voice and optional API key), with an on-device audio cache. ElevenLabs can
  create a custom voice from a recorded or chosen ~15-second sample and use it as the default voice.
- Localization: interface in English, Russian, Ukrainian, Spanish and French on Android (Appearance → Language) and
  the web client (Settings → Preferences → Language), following the device language by default. When the app
  language is not English, copying a public character into your library (Chat or Add to library in Discover / Chat or
  Save to library on the web) offers **Translate character when copying to my device**, which translates its text
  fields with your AI provider before saving the local copy.
- Persistent folder backup through the Storage Access Framework that survives uninstalling the app.
- Optional free account on your own OLChat server (`server/`): cloud sync of your characters and chats between
  devices (newest edit wins), plus publishing characters to a public directory. The server ships with an optional
  systemd auto-updater timer that checks GitHub every 5 minutes, installs new server releases and rolls back on failure.
- Discovery: browse and search public characters (new, trending, featured, recommended, categories), like,
  comment, follow creators, and chat with any character as a private local copy. Your own published characters
  appear in Discover too; opening or chatting with them uses your local library copy instead of a duplicate import.
- Group chats: several characters in one conversation; they take turns or answer `@Name` mentions.
- Hands-free voice calls: replies are read aloud, the mic listens, and you can type instead at any time.
- Friends (mutual, by username) and shared group chats: invite friends from a group chat; everyone sees the same
  characters, messages and AI replies while the chat is open on their device.
- Moderator account type (server + Android + web): moderators can remove public characters and comments from the
  server from Discover; administrators keep full control (including disabling accounts). Grant with one SQL update
  on the server (see SETUP.md).
- In-app updates (OTA) on Android: while your installed version is older than the latest GitHub release, OLChat
  prompts on launch ("Update available — download & install"), downloads the release APK, checks that it is OLChat
  signed by the same key and newer than the installed app, then opens Android's package installer (Settings →
  Updates has the same flow).
- Web version (installable PWA built with Material Web components) served by your OLChat server at
  `https://YOUR-DOMAIN/olchat/`: same bottom navigation as the app (Home with Characters/Favorites/Discover tabs,
  Create, Chats, Settings), Material 3 dialogs/fields/switches/chips/tabs, character editor with Character Card V2
  JSON/PNG import and JSON/PNG card export, app theme presets and bubble/text appearance controls, browser
  read-aloud (auto-speak, voice, rate, pitch) and chat message edit/rewind/branch/regenerate/read-aloud actions,
  plus personas, scenarios, pinned memories, friends, shared group chats and AI providers. AI calls go through the
  server-side proxy using your own provider key (kept only in the browser).

See [SETUP.md](SETUP.md) for step-by-step build, Ollama, cloud provider and troubleshooting instructions.
Developer notes (commands, toolchain, architecture decisions, test inventory) are in [NOTES.md](NOTES.md).

Quick build (JDK 17 + Android SDK required):

```bash
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # JVM unit tests
./gradlew lintDebug
```

Web client (React + Vite PWA in [web/](web), already built into `server/public`):

```bash
cd web
npm ci
npm test          # node:test unit tests (prompt builder, sync merge, shared chats, ...)
npm run build     # rebuilds server/public (served at /olchat/ and /olchat-api/web/)
npm run dev       # Vite dev server; proxies /olchat-api to http://127.0.0.1:8787
```

Status: everything described above is implemented on `main` (Android version 0.13.4). The app includes character
editing and Character Card V2 import/export, personas, pinned memories, rewinds, branches, alternate replies and
multiple chats; localization in English, Russian, Ukrainian, Spanish and French plus AI translation of characters when
copying them to your device; story scenarios; themes, text styles and wallpapers; text-to-speech and hands-free voice calls;
folder backup; optional accounts with cloud sync and publishing; Discover with likes, comments and follows; friends
and shared group chats; moderator tools; in-app OTA updates; and the installable web client with its server-side AI
proxy. The self-hosted server lives in [server/](server/README.md) (Node.js + Fastify + MySQL) and serves the web
client at `/olchat/` and its AI proxy. OLChat is free: no paywalls, subscriptions, message limits, cooldowns or
waiting rooms anywhere in the app, web client or server.
