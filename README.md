# OLChat

OLChat is a free Android app for chatting with AI characters that have personalities. It is an original
Jetpack Compose app (no copied logos, icons, artwork or text) with no paywalls, subscriptions, message limits,
cooldowns or waiting rooms.

- Talk to characters with Ollama on your own computer, OpenAI, Anthropic (Claude) or any OpenAI-compatible endpoint.
- Instant replies (typing indicator, then word-by-word reveal at 100 ms per word) or live streaming.
- Character editor, Character Card V2 import/export (JSON + PNG), personas, pinned memories, rewinds, branches,
  alternate replies and multiple chats per character.
- Story scenarios: ordered story beats the character steers toward without ever spoiling them.
- Themes (built-in + Material You + custom editor), four customizable text styles, wallpapers.
- Text-to-speech: Android built-in (free/offline), ElevenLabs or OpenAI TTS, with an on-device audio cache.
- Persistent folder backup through the Storage Access Framework that survives uninstalling the app.

See [SETUP.md](SETUP.md) for step-by-step build, Ollama, cloud provider and troubleshooting instructions.
Developer notes (commands, toolchain, architecture decisions, test inventory) are in [NOTES.md](NOTES.md).

Quick build (JDK 17 + Android SDK required):

```bash
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # JVM unit tests
./gradlew lintDebug
```

Status: milestones 1–7 of the plan are implemented on branch `olchat-s`. The self-hosted server, accounts &
sync (milestone 8), discovery, group chats and voice calls follow in later milestones.
