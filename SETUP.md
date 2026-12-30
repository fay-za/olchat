# OLChat — Setup Guide

OLChat is a free Android app for chatting with AI characters. There are no subscriptions, message limits or
paywalls. Cloud providers (OpenAI, Anthropic, ElevenLabs) bill you directly for what you use; Ollama on your
own computer and Android's built-in text-to-speech are free.

This guide covers the full app: providers, chat, characters, themes, wallpapers, folder backup, scenarios,
text-to-speech, group chats, discovery, the optional self-hosted server (section 5) and voice calls (section 6).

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
| OpenAI-compatible TTS (speech) | key only if your endpoint requires one | Settings → Voice → OpenAI-compatible (optional) | Set the base URL (usually ending in `/v1`), model and default voice; requests go to `<base URL>/audio/speech` with `{model, input, voice, response_format:"mp3"}`. Works with servers such as Kokoro-FastAPI, openedai-speech, LocalAI or your own gateway. `https://` works anywhere; plain `http://` is only allowed for local/LAN hosts. Audio is cached on the device. |
| ElevenLabs cloned voice (speech) | ElevenLabs key with instant voice cloning enabled on your plan | Settings → Voice → ElevenLabs → Create a voice from a 15-second sample | Record a 15-second sample in the app or choose an audio file (up to 60 s, under 20 MB). The sample is sent to ElevenLabs (`POST /v1/voices/add`) with your key; the new voice id becomes your default ElevenLabs voice (override with "Use provider default" or per-character voices). Only clone your own voice or one you have permission to use. |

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

## 5. Server deployment (optional)

The server is optional: OLChat works fully offline without an account. With a server you get cloud sync
between your devices and the community directory (Discover, likes, comments, follows, publishing). It is a
Node.js + Fastify API in front of MySQL; it never talks to any AI provider and stores no API keys.

**Requirements on the server (Ubuntu/Debian):** Node.js 20+, MySQL 8 (or MariaDB 10.5+), Apache with
`proxy proxy_http headers ssl` enabled, and a domain with a TLS certificate (the app requires `https://` for
public servers).

1. **Copy the server folder** to the machine (for example `/opt/olchat/server`) and install dependencies:

   ```bash
   cd /opt/olchat/server
   npm ci --omit=dev
   ```

2. **Create the database and a dedicated user** (run as MySQL root; pick a real password):

   ```sql
   CREATE DATABASE olchat CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   CREATE USER 'olchat'@'localhost' IDENTIFIED BY 'change-me';
   GRANT ALL PRIVILEGES ON olchat.* TO 'olchat'@'localhost';
   FLUSH PRIVILEGES;
   ```

3. **Create the environment file** `/etc/olchat/olchat-api.env` (owned by the service user, mode 600) from
   `server/.env.example`. At minimum set `MYSQL_*`, both JWT secrets (`openssl rand -hex 48`),
   `OLCHAT_BASE_PATH=/olchat-api`, `REGISTRATION_ENABLED` / `REGISTRATION_INVITE_CODE` and
   `FIRST_USER_ADMIN` (default `false`). Keep `OLCHAT_HOST=127.0.0.1` so Node is reachable only through Apache.

4. **Run the migrations** (idempotent; records a checksum per file in `schema_migrations`):

   ```bash
   set -a; . /etc/olchat/olchat-api.env; set +a
   npm run migrate
   ```

   Re-run after every update; it applies only new files in `src/migrations/`.

5. **Install the service and proxy**:

   ```bash
   cp deploy/olchat-api.service /etc/systemd/system/
   systemctl daemon-reload && systemctl enable --now olchat-api
   cp deploy/apache-olchat-api.conf /etc/apache2/conf-available/olchat-api.conf   # adjust if your paths differ
   a2enconf olchat-api && apache2ctl configtest && systemctl reload apache2
   ```

   The Apache snippet proxies `/olchat-api` to `http://127.0.0.1:8787/olchat-api` **without stripping the
   prefix** (the prefix is part of every API route) and `/olchat` to the same service for the web client. If your
   site uses rewrite rules, make sure they don't touch `/olchat-api` or `/olchat`.

   **Web client (PWA):** the built files ship in `server/public/` — nothing extra to install. After copying the
   `server/` folder and reloading Apache, open `https://YOUR-DOMAIN/olchat/` in a browser (or install it via the
   browser's “Install app” / “Add to Home screen” menu). If Apache still has the old snippet without the `/olchat`
   rule, use `https://YOUR-DOMAIN/olchat-api/web/` in the meantime. Sign in with the same account as the Android
   app; characters, chats, personas, scenarios, friends and shared groups sync through `/sync/push` and `/sync/pull`.
   Replies are generated through the server's AI proxy with the provider key you enter under **Settings → AI
   providers** in the web app; that key is stored only in the browser and sent with each request (never in the
   database, never synced to the phone). For Ollama, leave the base URL empty if Ollama runs on the server host, or
   enter a reachable `http://` LAN address. The web app is a small PWA: it opens offline (shell cached) and syncs
   when back online.

6. **Verify**:

   ```bash
   ss -tlnp | grep 8787                                          # Node listens on 127.0.0.1 only
   curl -s https://YOUR-DOMAIN/olchat-api/health                 # {"status":"ok",...}
   systemctl status olchat-api
   journalctl -u olchat-api -f                                   # logs
   ```

   Interactive API documentation is served at `https://YOUR-DOMAIN/olchat-api/docs`. The web client is at
   `https://YOUR-DOMAIN/olchat/` (fallback `https://YOUR-DOMAIN/olchat-api/web/`).

7. **First account and admin**: register in the app (Settings → Account → Create account). To make an account
   an administrator, run `UPDATE users SET is_admin = 1 WHERE username = 'yourname';` in MySQL — admins can
   disable users and remove public characters/comments through the admin API (there is no admin web UI).

8. **Updating** the server: replace the folder contents (keep `.env`; 0.13.0 also ships the web build in `server/public/` and the AI proxy in `server/src/ai.js`), run `npm ci --omit=dev`, `npm run migrate`,
   update the Apache conf if it changed (0.13.0 adds the `/olchat` proxy rule), then `systemctl restart olchat-api`. **Rollback**: deploy the previous folder version and restart; migrations
   are additive, so old data keeps working. **Backups**: `mysqldump --single-transaction olchat > olchat-$(date +%F).sql`
   on a schedule; no user files live on disk.

   **Automatic updates (optional, systemd):** install the bundled updater once to have the server check GitHub every
   5 minutes and update itself to the latest published release:

   ```bash
   cd /opt/olchat/server/deploy
   sudo ./install-olchat-updater.sh
   sudo systemctl start olchat-update-server          # run the first check now
   journalctl -u olchat-update-server -n 50 --no-pager
   ```

   It installs `/usr/local/sbin/olchat-update-server` plus `olchat-update-server.service` and
   `olchat-update-server.timer` (runs at `*:0/5`). Each run checks the latest GitHub release
   (`https://github.com/fay-za/olchat/releases/latest`), skips when the tag in
   `/var/lib/olchat-updater/deployed-tag` is already current (the first run deploys the latest release even if the
   version is untracked), otherwise it downloads that tag's archive and then:

   1. backs up the current `src/`, `public/`, `package.json`, `package-lock.json` and `deploy/` to
      `/opt/olchat/backups/<timestamp>-<oldtag>` (keeps the last 5);
   2. replaces those files with the release's `server/` files (the release's rebuilt web client is in `public/`);
   3. runs `npm ci --omit=dev` as the `olchat` service user, loads `/etc/olchat/olchat-api.env` and runs
      `npm run migrate` (so new SQL migrations such as `003_moderator.sql` are applied automatically);
   4. restarts `olchat-api`, waits up to 25 s for `GET <OLCHAT_BASE_PATH>/health`, and records the new tag. If any
      step fails it restores the backup, re-installs the old dependencies and restarts the previous version.

   The Apache configuration is not changed automatically, and the updater never touches `/etc/olchat/olchat-api.env`,
   MySQL data or Apache files. Logs go to `journalctl -u olchat-update-server`; check the schedule with
   `systemctl list-timers olchat-update-server.timer`. Pause updates with
   `systemctl disable --now olchat-update-server.timer` (or run the script manually any time). Paths, the service
   user, repo, backup count and related options can be overridden in `/etc/default/olchat-updater` using the
   variable names documented at the top of `deploy/olchat-update-server.sh` (for example
   `OLCHAT_APP_DIR=/srv/olchat/server`). Rollback caveat: SQL migrations already applied stay applied, so restoring
   an older code version after a failed migration expects the additive schema to remain compatible. The updater
   needs `curl`, `tar`, `flock`, `runuser`, `systemctl` and `npm`/`node` on the server.

9. **Moderator accounts**: to give someone moderator rights (they can remove public characters and comments from
   the server, from Discover in the Android app and on the web; they cannot disable users), run on the server after
   applying migrations (`003_moderator.sql` adds the column):

   ```bash
   set -a; . /etc/olchat/olchat-api.env; set +a
   mysql -h "$MYSQL_HOST" -u "$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE" \
     -e "UPDATE users SET is_moderator = 1 WHERE username = 'THEIR_USERNAME';"
   mysql -h "$MYSQL_HOST" -u "$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE" \
     -e "SELECT username, is_admin, is_moderator FROM users WHERE username = 'THEIR_USERNAME';"
   ```

   Revoke with `SET is_moderator = 0`. No service restart is needed; the role is read from the database on every
   request (the web client refreshes it on reload, the Android app when Account or a character page opens). An
   administrator (`is_admin = 1`) can do everything a moderator can plus disable accounts.

10. **Point the app at it**: Settings → Server and sync → Server address
   `https://YOUR-DOMAIN/olchat-api` → Save → Test connection → Account → sign in. The default server is
   `https://spacegd.online/olchat-api`.

**What syncs:** characters, personas, scenarios, chats, messages, pinned memories and scenario progress, for
your own account only (last write wins by edit time; deletions propagate). **Never uploaded:** provider API
keys, TTS keys, server tokens (Keystore only), themes, app settings and your folder-backup path.

---

## 6. Voice calls and speech-to-text

Chats have a phone button in the top bar that starts a hands-free **voice call**: the newest character message
is read aloud with the configured TTS voice (per-character voices apply), then the phone listens for one
sentence, sends it as your message, speaks the reply, and listens again. Mic mute/unmute and a "Type instead"
field are always available.

- The app requests the `RECORD_AUDIO` permission only when you start a call (and asks again if you tap the mic
  while it is off). It uses Android's own speech recognition service (`SpeechRecognizer`), which on many
  phones is provided by Google and may need a network connection; if no recognizer is available or you are
  offline, the call screen switches to typing while still reading replies aloud.
- Text-to-speech still needs a working engine: set one up in Settings → Voice. With "Android built-in" no
  extra permission is needed; ElevenLabs/OpenAI TTS use your own key.
- Audio is handled by the system: music/podcasts pause while the character speaks and the mic takes over.
- No call audio is recorded or stored; only the recognized text becomes a normal chat message.

---

## 7. Friends and shared group chats

Friendships are **mutual**: you send a request by username, the other person accepts, and only then are you friends.

1. Both people need an account on the same server (Settings → Account). Server owners upgrading from 0.11.x must
   redeploy the `server/` code, run `npm run migrate` (applies `002_social.sql`) and restart `olchat-api`.
2. Settings → **Friends**: search a username (2+ characters) → **Add friend**. Incoming requests show **Accept /
   Decline**; sent requests can be cancelled; friends can be removed. A request sent to someone who already asked you
   becomes a friendship immediately.
3. Open a group chat (two or more characters, created from Create → Group chat) → menu (⋮) → **Invite friends to
   this group** → tap **Invite** next to mutual friends. The first invite turns the chat into a shared group (same id,
   characters uploaded as a roster); only mutual friends can be invited.
4. The invited friend gets it under Settings → **Friends → Group chat invitations** → **Accept & join**. Their app
   imports the group's characters (private local copies with the same ids) and the chat history, then opens the chat.
5. While a shared chat is open, the app checks the server every few seconds: messages you send and AI replies
   generated on your device are uploaded; friends' messages and their characters' replies appear automatically. Other
   members' text lines show under their username on the left.

Limitations: sync only runs while the chat screen is open on at least one member's device (no notifications); edits,
deletes, rewinds and swipe-regenerated alternates stay local to the device that made them; the character roster is
not updated after sharing; leaving a shared group is API-only for now (the owner leaving closes it for everyone).

---

## 8. Troubleshooting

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
| OpenAI-compatible TTS fails | Enter the base URL that precedes `/audio/speech` (usually ending in `/v1`, e.g. `http://192.168.1.20:8880/v1`), the model and voice names your server expects, and a key only if it requires a Bearer token. Plain `http://` only works on local/LAN addresses; use `https://` for public servers. "Load voices" in the character voice editor tries `<base>/audio/voices` and `<base>/voices` and falls back to standard names. |
| ElevenLabs voice cloning fails | The saved key must belong to a plan with instant voice cloning enabled. Use a clear 10–20 second sample of one speaker (up to 60 s, under 20 MB), record or choose it in Settings → Voice → ElevenLabs, give the voice a name and tap Create voice from sample. |
| Folder access was lost / "Choose folder again" | Happens after reinstalling or moving the folder. In Settings → Data and storage tap **Choose folder** and pick the same folder; the app offers to restore your data. |
| Restore says some files were skipped | Those files were corrupt or written by a newer OLChat version. Nothing else was affected; the report lists each file. |
| Built app fails with `dl.google.com` / repository errors | Check your internet connection or proxy; Gradle needs to download dependencies the first time. The project lists Google Maven, Maven Central and Aliyun mirrors in `settings.gradle.kts`. |
| `Failed to find Build Tools revision 34.0.0` | Make sure you build from this project's own Gradle files (`buildToolsVersion = "35.0.0"` is pinned) and that build-tools 35.0.0 is installed in the SDK Manager. |
| App works but chats did not survive uninstalling | That is Android's default. Choose a persistent folder in Settings → Data and storage **before** uninstalling, then use **Restore from folder** (or accept the offer on first launch) after reinstalling. |
| "No AI provider is set up yet" | Add one in Settings → Providers. Chats and characters work offline; only generating a reply needs a provider. |
| Sync says "Sign in first" or "Your session expired" | Sign in again under Settings → Account. Passwords must be at least 8 characters with a letter and a number. Sessions expiring too quickly are a server setting — see the next row. |
| Sessions sign out too quickly | 0.13.1 defaults are now 7 days (`ACCESS_TOKEN_TTL_SECONDS=604800`) and 90 days (`REFRESH_TOKEN_TTL_SECONDS=7776000`). If your `/etc/olchat/olchat-api.env` still has the old `900` / `2592000`, edit both values (or remove the lines to use the new defaults) and `systemctl restart olchat-api`. Keep `JWT_ACCESS_SECRET` / `JWT_REFRESH_SECRET` unchanged (changing them invalidates issued access tokens). Existing tokens keep their old expiry until the next refresh/sign-in. |
| "Can't reach the server" in Account / Server settings | Check the address in Settings → Server and sync: it must include the `/olchat-api` prefix and use `https://` for public servers (plain `http://` is only accepted on your local network). Tap **Test connection**. |
| Sync reports conflicts or refused items | Both sides changed the same item; the newest edit wins and the other version is re-synced. Items "refused" usually belong to another account or a deleted chat — nothing is lost locally. |
| Registration says an invite code is required | That server has `REGISTRATION_INVITE_CODE` set; ask the server owner for the code, or leave it empty if you run the server. |
| Can't like/comment/follow/publish | Those need an account: Settings → Account → sign in. Browsing Discover works without an account. |
| App or web UI is in the wrong language | Android: Settings → Appearance → Language. Web: Settings → Preferences → Language. "Follow system" picks Russian, Ukrainian, Spanish or French from the device/browser language and falls back to English for other languages. |
| "Translate character when copying to my device" fails | That option uses your default AI provider (Settings → Providers). Add/select one first. It appears only when the app language is not English and translates the character card text with the model before saving the local copy; the public copy on the server is never changed. |
| A moderator doesn't see the "Remove from server" button | Update the server (migration `003_moderator.sql`, `npm run migrate`, restart), set `is_moderator = 1` for that account (see step 9), then reload the web page or reopen the character in the Android app (Account settings shows a "Moderator" badge when the role is active). |
| Automatic server updates not running | `systemctl status olchat-update-server.timer`, `systemctl list-timers olchat-update-server.timer`, and `journalctl -u olchat-update-server -n 100 --no-pager` show the last check. Run a check immediately with `systemctl start olchat-update-server` and read the log. Override `OLCHAT_APP_DIR`/`OLCHAT_SERVICE_USER`/`OLCHAT_ENV_FILE` in `/etc/default/olchat-updater` if your install paths or service user differ from the defaults (`/opt/olchat/server`, `olchat`, `/etc/olchat/olchat-api.env`). |
| In-app update can't open the installer | On first use Android asks you to allow "Install unknown apps" for OLChat: tap the prompt, enable the switch on the settings screen that opens, go back and tap "Install update" again. Updates are only offered when the installed version is older than the latest GitHub release and the APK is signed with the same release key. |
| Group chat answers from the wrong character | Write `@Name` (the character's name) in your message to pick who answers next; otherwise the characters take turns in order. |
| Voice call does not hear me | Check that microphone permission is allowed (tap the mic button to be asked again), that no other app is using the mic, and that an Android speech-recognition service is enabled under Settings → System → Languages & input → On-device/voice input. You can always type in the call screen. |
| Friend invite says "You can only invite your friends" | Friendships must be mutual first: Settings → Friends → add each other, then invite again from the group chat menu. |
| A shared group chat doesn't update on my friend's phone | Both apps must be signed in to the same server, and the chat has to be open (it syncs every few seconds while visible). Check the invite was accepted and the server was updated to the 0.12.0 release (`npm run migrate`). |
| My own published character is missing from Discover | Since 0.13.2 your own published characters are shown to you too (server + app update needed), and opening/chatting with one uses your local copy. If it still doesn't appear, check that the server has the public copy (`/characters?mine=1` with your token shows `visibility`) and that you're signed in as the same account. |
| Web client looks like an older version after a server update | The PWA service worker caches the shell. Reload the page once (or close/reopen the installed app) after the server restarts; if needed clear site data for `/olchat/`. The bottom navigation has Home, Create, Chats and Settings. |
| Web read-aloud (Voice) does nothing | Browser speech synthesis needs a voice installed in the browser/OS (Settings → Voice (read aloud) shows the available voices). Chrome/Edge/Firefox/Safari all support it; some Linux builds ship without voices. Cloud TTS providers (ElevenLabs/OpenAI-compatible) and voice cloning are Android-only. |
| Web app returns 404 at `/olchat/` | Apache isn't proxying `/olchat` yet: update `/etc/apache2/conf-available/olchat-api.conf` from `deploy/apache-olchat-api.conf`, run `apache2ctl configtest && systemctl reload apache2`. Or open `https://YOUR-DOMAIN/olchat-api/web/` right away. |
| Web client says it can't reach the server / 502 on AI chat | Check the server was updated and restarted (`/olchat-api/health`), the server address in Settings → Server & sync includes `/olchat-api`, and `journalctl -u olchat-api -n 50` for proxy errors. |
| Web AI reply says the key was rejected or no models are listed | Open Settings → AI providers in the web app, re-enter the provider key, and use “Fetch models” to pick a valid model. Keys are per-browser (not copied from the phone); Ollama runs on the server host unless you give a reachable address. |
| Web app still looks like an old version after updating the server | Reload once; if the service worker cached the shell, clear site data for the domain or open in a private window. |
| Web shared group chat doesn't update | The chat must be open in both clients (it polls every few seconds), both accounts must be on the same server, and the invite must be accepted under Friends → Group chat invitations. |
