# OLChat

OLChat is a free Android app for chatting with AI characters that have personalities. It is an original
Jetpack Compose app (no copied logos, icons, artwork or text) with no paywalls, subscriptions, message limits,
cooldowns or waiting rooms.

- Talk to characters with Ollama on your own computer, OpenAI, Anthropic (Claude) or any OpenAI-compatible endpoint.
- Character editor, Character Card V2 import/export (JSON + PNG), personas, pinned memories, rewinds, branches,
  alternate replies and multiple chats per character.
- Story scenarios: ordered story beats the character steers toward without ever spoiling them.
- Themes (built-in incl. + Material You + custom editor), four customizable text styles, wallpapers.
- Text-to-speech: Android built-in (free/offline), ElevenLabs or OpenAI TTS, with an on-device audio cache.
- Persistent folder backup through the Storage Access Framework that survives uninstalling the app.
- Optional free account on your own OLChat server (`server/`): cloud sync of your characters and chats between
  devices (newest edit wins), plus publishing characters to a public directory.
- Discovery: browse and search public characters (new, trending, featured, recommended, categories), like,
  comment, follow creators, and chat with any character as a private local copy. Your own published characters
  appear in Discover too; opening or chatting with them uses your local library copy instead of a duplicate import.
- Group chats: several characters in one conversation; they take turns or answer `@Name` mentions.
- Hands-free voice calls: replies are read aloud, the mic listens, and you can type instead at any time.
- Update notice: checks the latest GitHub release on start, shows a dismissible banner with a link to it, and offers a manual check under Settings → General → Updates.
- Friends (mutual, by username) and shared group chats: invite friends from a group chat; everyone sees the same
  characters, messages and AI replies while the chat is open on their device.
- Moderator account type (server + Android + web): moderators can remove public characters and comments from the
  server from Discover; administrators keep full control (including disabling accounts). Grant with one SQL update
  on the server (see SETUP.md).
- In-app updates (OTA) on Android: while your installed version is older than the latest GitHub release, OLChat
  prompts on launch ("Update available — download & install"), downloads the release APK, checks that it is OLChat
  signed by the same key and newer than the installed app, then opens Android's package installer (Settings →
  Updates has the same flow).
- Web version (installable PWA) served by your OLChat server at `https://YOUR-DOMAIN/olchat/`: sign in with the same
  account, chat with streaming replies, manage characters/personas/scenarios, Discover, friends and shared group chats.
  AI calls go through a small server-side proxy using your own provider key (kept only in the browser).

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

Status: milestones 1–11 plus the 0.12.x releases (friends, shared group chats, swipe animation, update notice, publish
recovery) are implemented on `main` (Android version 0.13.4; the web client and AI proxy shipped in 0.13.0, 0.13.1 relaxed the message format rule and improved chat auto-scroll, 0.13.2 showed your own published characters in Discover pointing to your local copy, 0.13.3 added the moderator account type and in-app OTA updates, 0.13.4 removes the Familiar and Cleaner built-in themes). The self-hosted server lives in
[server/](server/README.md) (Node.js + Fastify + MySQL) and now also serves the web client and its AI proxy. OLChat is
free: no paywalls, subscriptions, message limits, cooldowns or waiting rooms anywhere in the app, web client or server.
