# OLChat — Setup Guide

OLChat is a free Android app for chatting with AI characters. There are no subscriptions, message limits or
paywalls. Cloud providers (OpenAI, Anthropic, ElevenLabs) bill you directly for what you use; Ollama on your
own computer and Android's built-in text-to-speech are free.

This guide covers milestones 1–7 (local app, providers, chat, characters, themes, wallpapers, folder backup,
scenarios, text-to-speech). Server setup (section 5) and voice calls (section 6) arrive with later updates.

---

## 1. Prerequisites

You need:

| Tool | Version | Why |
|---|---|---|
| Android Studio | recent stable (2024.2 or newer) | builds the app; includes the Android SDK and a JDK |
| JDK 17 | 17.x | required by the Android Gradle Plugin |
| Git | any recent | to clone/update the project |

**Install Android Studio**

1. Download it from https://developer.android.com/studio and install it with the default options.
2. On first start, let the Setup Wizard download the Android SDK (Android 15 / API 35 platform, build-tools 35.0.0, platform-tools).

**JDK 17 and `JAVA_HOME`**

Android Studio bundles a JDK 17 (under its `jbr` folder), or you can install one:

- Windows: install Eclipse Temurin 17 from https://adoptium.net, then set `JAVA_HOME` to the install folder (e.g. `C:\Program Files\Eclipse Adoptium\jdk-17...`).
- macOS: `brew install --cask temurin@17`, then `export JAVA_HOME=$(/usr/libexec/java_home -v 17)`.
- Linux: install your distribution's OpenJDK 17 package (e.g. `sudo apt install openjdk-17-jdk`), or unpack Temurin 17 and `export JAVA_HOME=/path/to/jdk-17`.

To set it permanently: Windows → "Edit the system environment variables" → Environment Variables → New → `JAVA_HOME`; macOS/Linux → add the `export JAVA_HOME=...` line to `~/.zshrc` or `~/.bashrc`. Check with `java -version` (must say 17).

**Get the code**

```bash
git clone <your repository URL> OLChat
cd OLChat
```

**Command-line build environment**

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=$HOME/Android/Sdk        # macOS: ~/Library/Android/sdk
cd OLChat
./gradlew assembleDebug        # Windows: gradlew.bat assembleDebug
./gradlew testDebugUnitTest    # unit tests
./gradlew lintDebug            # Android lint
```

Open the `OLChat` folder in Android Studio to use the IDE instead (it reads the same Gradle files).

---

## 2. Building and installing a debug APK

**Option A — Android Studio (easiest):** open the project, connect your phone by USB, pick your device in the
toolbar and press **Run (▶)**. The APK is also at `app/build/outputs/apk/debug/app-debug.apk`.

**Option B — command line:**

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

(`adb` is in `$ANDROID_HOME/platform-tools`.)

**Enable Developer options and USB debugging on the phone**

1. Settings → About phone → tap **Build number** seven times.
2. Settings → System → Developer options → enable **USB debugging**.
3. Connect the phone, tap **Allow** on the "Allow USB debugging?" prompt (check "Always allow from this computer").

You can also copy the APK to the phone and open it (allow "Install unknown apps" for your file manager).

On first launch OLChat asks you to choose an **OLChat folder** (suggested: inside Documents). That folder is a
readable backup that survives uninstalling the app. You can tap "Skip for now" and set it up later in
**Settings → Data and storage**.

---

## 3. Ollama on your computer (free, local models)

Ollama runs AI models on your own computer. Your phone talks to it over your home network, so it must listen on
more than localhost.

**Install and pull a model**

1. Install Ollama from https://ollama.com/download for Windows, macOS or Linux.
2. Open a terminal and download a model, for example:
   ```bash
   ollama pull llama3.2        # small and fast; good for phones and laptops
   # or: ollama pull qwen2.5:7b   /   ollama pull mistral
   ```

**Expose Ollama on the network**

By default Ollama only accepts connections from the same computer. Make it listen on all interfaces:

- Windows: Settings → System → Environment Variables → add a user variable `OLLAMA_HOST` with value `0.0.0.0` → quit Ollama from the taskbar and start it again.
- macOS: `launchctl setenv OLLAMA_HOST "0.0.0.0"` then restart the Ollama app.
- Linux (systemd): `sudo systemctl edit ollama` and add
  ```ini
  [Service]
  Environment="OLLAMA_HOST=0.0.0.0"
  ```
  then `sudo systemctl daemon-reload && sudo systemctl restart ollama`.

**Firewall:** allow incoming TCP connections on port **11434** on your private/home network only
(Windows Defender Firewall → Allow an app → Ollama; `sudo ufw allow from 192.168.0.0/16 to any port 11434 proto tcp` on Linux). Never forward this port on your router to the internet.

**Address to enter in OLChat**

- **Real phone** (same Wi-Fi as the computer): the computer's LAN IP, e.g. `http://192.168.1.20:11434`. Find it with `ipconfig` (Windows), `ipconfig getifaddr en0` (macOS) or `hostname -I` (Linux).
- **Android emulator on the same computer**: `http://10.0.2.2:11434` (10.0.2.2 is how the emulator reaches your computer).

**In the app:** Settings → Providers → Add provider → **Ollama** → paste the address (e.g. `http://192.168.1.20:11434`) → **Test connection** → pick a model → Save.

Plain `http://` is allowed only for local/private network addresses, and the app shows a warning because that
traffic is unencrypted on your LAN. Public internet addresses must use `https://`.

---

## 4. Cloud providers (optional, paid by the provider)

Every key is stored only in this phone's Keystore-backed encrypted storage. Keys are never written to logs,
exports, backups, the folder mirror or future sync.

| Provider | Where to create a key | Where to paste it | Cost note |
|---|---|---|---|
| OpenAI | https://platform.openai.com → API keys → Create new secret key | Settings → Providers → Add provider → **OpenAI** | Pay-as-you-go per token. Set a spending limit in the OpenAI dashboard. |
| Anthropic (Claude) | https://console.anthropic.com → API keys | Add provider → **Anthropic (Claude)** | Pay-as-you-go per token. |
| OpenRouter / Groq / Together / LM Studio / llama.cpp | The service's own dashboard (LM Studio/llama.cpp need no key) | Add provider → **OpenAI-compatible endpoint**, base URL like `https://openrouter.ai/api/v1` or `http://192.168.1.20:1234/v1` | Depends on the service; local ones are free. |
| ElevenLabs (speech) | https://elevenlabs.io → Developers → API keys | Settings → Voice → ElevenLabs | Billed per character of synthesized speech; generated audio is cached so replays are free. |
| OpenAI TTS (speech) | same OpenAI key | Settings → Voice → OpenAI TTS | Billed per character; audio is cached. |

After saving a provider, open it again to adjust **generation settings**: Response style (Balanced is the
recommended default), Reply length, Creativity, Avoid repeating itself, and an Advanced section with raw
parameters. The app hides parameters a provider/model doesn't support and clamps values to valid ranges.

The meaning of the error messages you may see while testing a connection:

- "This key doesn't look valid" — 401/403 from the provider.
- "You've hit this provider's rate limit, try again in a moment" — 429.
- "Couldn't reach the server, check the address and your connection" — network/DNS/TLS failure.
- "That model doesn't exist on this provider" — 404.
- "The server took too long to answer" — timeout.

Tap **Details** on an error to see the raw provider message.

---

## 5. Server deployment

The self-hosted character server (`/server`, Node.js + Fastify + MySQL) is built in the **accounts & sync
update**. Nothing on your Ubuntu server needs to change for milestones 1–7: the app is fully local and never
contacts `spacegd.online` yet. When the server is delivered, this section will contain the copy/pull,
`.env`, migration, systemd, Apache proxy (`a2enconf`), verification (`ss -tlnp`), update, log, rollback and
backup/restore commands.

---

## 6. Speech-to-text service (voice calls)

Voice calls with speech-to-text arrive in the **memory & group features update** (milestone 9). Until then the
app only needs the normal microphone-free permissions: `INTERNET` only. Text-to-speech needs no extra
permission. When voice calls arrive, `RECORD_AUDIO` will be requested only while a call is active.

---

## 7. Troubleshooting

| Symptom | Likely cause and fix |
|---|---|
| "Couldn't reach the server, check the address and your connection" with Ollama | Ollama is still listening on `127.0.0.1` only, the two devices are on different networks, or the firewall blocks port 11434. Set `OLLAMA_HOST=0.0.0.0`, restart Ollama, allow the port on the private network, and on a real phone use the computer's LAN IP (not `localhost`). |
| Emulator can't reach Ollama, phone can | The emulator's "computer" is `10.0.2.2`, not `127.0.0.1`. On a real phone `10.0.2.2` means nothing — use the LAN IP. |
| "Plain http:// is only allowed for local network addresses" | You entered a public host with `http://`. Use `https://` for internet servers. `http://` works only for 10.x, 172.16–31.x, 192.168.x, 127.x, 169.254.x, `*.local` and similar. |
| Ollama works over `http://192.168.x.x` but the provider shows no models | Tap **Test connection** first; if the model list fails, tap "Type a model name manually" and enter the exact name from `ollama list` (e.g. `llama3.2`). |
| "This key doesn't look valid" (401/403) | Re-copy the key from the provider's console (no extra spaces), or the key was revoked / lacks access to that endpoint. |
| Connection test fails with an SSL error | Use `https://` exactly as documented, check the phone's date/time, and avoid captive-portal Wi-Fi. For self-signed local servers, prefer `http://` on a private address (LAN only). |
| A reply stops early or is empty | The provider returned an error (tap Details on the red banner) or the model hit its token limit. Try Reply length → Medium/Long, or check Settings → Providers → your provider. |
| Streaming replies stop after a few seconds | Some networks/VPNs cut long-lived responses. Check with another network. The app never silently resends a reply that has already started; tap regenerate. |
| Chat says the reply is "Stopped early · partial reply" | You (or Back) stopped generation. The text received so far was kept; tap ↻ to generate another reply version. |
| Text-to-speech is silent with "Android built-in" | Install/enable a TTS engine in Android Settings → Accessibility → Text-to-speech output, and raise media volume. |
| ElevenLabs/OpenAI voice fails | Check the key in Settings → Voice, and that you picked a voice id (Character editor → Load voices). |
| Folder access was lost / "Choose folder again" | Happens after reinstalling or moving the folder. In Settings → Data and storage tap **Choose folder** and pick the same folder; the app offers to restore your data. |
| Restore says some files were skipped | Those files were corrupt or written by a newer OLChat version. Nothing else was affected; the report lists each file. |
| Built app fails with `dl.google.com` / repository errors | Check your internet connection or proxy; Gradle needs to download dependencies the first time. The project lists Google Maven, Maven Central and Aliyun mirrors in `settings.gradle.kts`. |
| `Failed to find Build Tools revision 34.0.0` | Make sure you build from this project's own Gradle files (`buildToolsVersion = "35.0.0"` is pinned) and that build-tools 35.0.0 is installed in the SDK Manager. |
| App works but chats did not survive uninstalling | That is Android's default. Choose a persistent folder in Settings → Data and storage **before** uninstalling, then use **Restore from folder** (or accept the offer on first launch) after reinstalling. |
| "No AI provider is set up yet" | Add one in Settings → Providers. Chats and characters work offline; only generating a reply needs a provider. |
