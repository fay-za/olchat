# OLChat server

Self-hosted REST API for the OLChat Android app and the OLChat web client: accounts, cloud sync of your own
chats/characters, public discovery/community endpoints (browse, like, comment, follow), friends, shared group chats,
and (for the web client) a stateless AI proxy plus static hosting of the web app. Node.js + Fastify + MySQL (mysql2) +
bcryptjs + JWT (`jsonwebtoken`). No external services are required. The Android app calls AI providers directly; the
web client's AI requests are forwarded by this server with the user's own key sent per request (never stored).

## Quick start (development, no database)

```bash
cd server
npm install
npm run dev          # REPO_MODE=mock, in-memory repository, listens on http://127.0.0.1:8787/olchat-api
npm test             # node:test API tests (in-memory repository)
```

OpenAPI documentation (Swagger UI) is served at `<basePath>/docs`, raw spec at `<basePath>/docs/json`.

## Production

```bash
npm ci --omit=dev
cp .env.example /etc/olchat/olchat-api.env   # chmod 600; fill in MYSQL_*, JWT secrets, registration controls
npm run migrate                              # applies src/migrations/*.sql once each, records checksums
# install deploy/olchat-api.service (systemd) and the deploy/apache-olchat-api.conf snippet, then:
systemctl enable --now olchat-api
```

- All configuration comes from environment variables (see `.env.example`); nothing is hardcoded and `.env` is
  gitignored.
- **Web client**: the built PWA is committed in `server/public/` and served by Fastify at `OLCHAT_WEB_BASE`
  (default `/olchat/`) and also at `<basePath>/web/` (e.g. `/olchat-api/web/`) so it works through the existing
  API proxy even before the Apache `/olchat` rule is added. Disable with `OLCHAT_WEB_ENABLED=false`. No build step
  is needed on the server (`web/` is only needed to rebuild it locally with `npm ci && npm run build`).
- The API binds to `127.0.0.1` by default and is published by Apache under `OLCHAT_BASE_PATH`
  (default `/olchat-api`) **without stripping the prefix**.
- MySQL access uses TLS (`MYSQL_REQUIRE_SSL=true`, optional `MYSQL_SSL_CA`).
- The first account becomes admin only when `FIRST_USER_ADMIN=true`; otherwise promote manually:
  `UPDATE users SET is_admin = 1 WHERE username = 'yourname';` (admin endpoints can disable users and remove
  public characters/comments). There is no admin web UI.
- Registration can be closed (`REGISTRATION_ENABLED=false`) or gated by a shared invite code
  (`REGISTRATION_INVITE_CODE`).
- Account roles (`users.is_admin`, `users.is_moderator` added by migration `003_moderator.sql`): administrators can
  disable accounts and delete any character/comment; moderators can delete public characters and any comment
  (`DELETE /admin/characters/:id` only for `visibility = 'public'`, `DELETE /admin/comments/:id`, and staff may delete
  other users' comments through `DELETE /comments/:id`). Public user objects expose `isAdmin`, `isModerator` and
  `role` (`admin` | `moderator` | `user`). Grant on the server:
  `UPDATE users SET is_moderator = 1 WHERE username = 'name';` (no restart needed).
- **Auto-updates**: `deploy/install-olchat-updater.sh` installs `olchat-update-server.service` +
  `olchat-update-server.timer` (runs every 5 minutes). The script checks the latest GitHub release, downloads that
  tag's archive, backs up the current `src/`/`public/`/package files to `/opt/olchat/backups/`, installs the new
  server files, runs `npm ci --omit=dev` and `npm run migrate`, restarts `olchat-api`, verifies `/health`, and
  records the deployed tag in `/var/lib/olchat-updater/deployed-tag`; on any failure it restores the backup and
  restarts the old version. It runs as root, runs npm as the `olchat` service user, never edits the env file or
  Apache config, and keeps the last 5 backups. Logs: `journalctl -u olchat-update-server`. See SETUP.md step 8 for
  installation and `/etc/default/olchat-updater` overrides.
- Refresh tokens are random opaque strings stored only as SHA-256 hashes; they rotate on every refresh and
  reuse revokes the whole token family. Use `openssl rand -hex 48` for both JWT secrets.

## API overview (all under the base path, JSON, `Authorization: Bearer <accessToken>`)

| Area | Endpoints |
|---|---|
| Health | `GET /health` |
| Auth | `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout` |
| Account | `GET/PATCH/DELETE /me`, `POST /me/password`, `GET /me/export` |
| Characters | `GET /characters` (`?mine=1`, `?q=`, `?category=`, `?tag=`, `?sort=new|trending|featured|recommended`, `?page=`, `?pageSize=`), `POST /characters`, `GET/PUT/DELETE /characters/:id`, `POST/DELETE /characters/:id/like`, `GET/POST /characters/:id/comments`, `DELETE /comments/:id`, `GET /characters/:id/similar` |
| Discovery | `GET /feed`, `GET /tags`, `GET /categories` |
| Creators | `GET /users/:id`, `POST/DELETE /users/:id/follow`, `GET /users/:id/characters` |
| Owned data | `/personas`, `/scenarios` (with milestones), `/chats`, `/chats/:id/messages`, `/messages/:id`, `/chats/:id/pinned`, `/pinned/:id`, `/chats/:id/summary`, `/chats/:id/scenario-state` |
| Sync | `GET /sync/pull?since=<epochMs>`, `POST /sync/push` |
| Friends | `GET /friends`, `GET /users/search?q=`, `POST /friends/requests` (`{username}`; auto-accepts if they already asked you), `POST /friends/requests/:id/accept`, `POST /friends/requests/:id/decline` (recipient declines, sender cancels), `DELETE /friends/:userId` |
| Shared groups | `POST /groups` (`{id?, name, characters:[{id?, name, description, personality, pronouns, greeting}]}`; idempotent for members), `GET /groups`, `GET/PATCH /groups/:id`, `DELETE /groups/:id/members/me`, `GET/POST /groups/:id/messages` (`?since=<seq>` polling; message ids are client UUIDs and idempotent), `GET /groups/invites`, `POST /groups/:id/invites` (`{userId}`, mutual friends only), `POST /groups/invites/:id/accept`, `POST /groups/invites/:id/decline`, `DELETE /groups/invites/:id` |
| AI proxy (web) | `POST /ai/chat` (SSE stream from the user's provider), `POST /ai/models` (`{provider, apiKey?, baseUrl?}` → `{items:[id...]}`); auth required; the key is forwarded for that one request and never stored or logged |
| Admin | `POST /admin/users/:id/disable` (admin only), `DELETE /admin/characters/:id` (admin: any; moderator: public only), `DELETE /admin/comments/:id` (admin or moderator) |

### Sync model

Every syncable row has an `id` (UUID string from the app; `chatSummaries` uses `chatId`), `createdAt`,
`updatedAt` (epoch ms) and `deleted` (tombstone flag). `POST /sync/push` accepts arrays keyed by
`characters`, `personas`, `scenarios`, `chats`, `messages`, `pinnedMemories`, `chatSummaries`,
`chatScenarioStates`, `likes`, `appearance`, `tombstones`. Last write wins by `updatedAt`; rows older than the
server copy are returned under `conflicts` with the server version so the client can re-merge, and invalid rows
(e.g. a message for an unknown chat) are listed under `rejected` without failing the whole push. Rows are
scoped to their owner; a public character owned by someone else is never overwritten through sync.

### AI proxy (used by the web client)

`POST /ai/chat` accepts `{provider, model, apiKey?, baseUrl?, messages:[{role, content}], maxTokens?, temperature?, topP?}`
with `provider` one of `openai`, `anthropic`, `ollama`, `openai_compatible`. It replies with
`Content-Type: text/event-stream` and one JSON object per `data:` line: `{type:"delta", text}`, then `{type:"done"}`,
or `{type:"error", kind, status, message}` (upstream auth/rate-limit/network errors become error events; validation
errors before the stream starts are normal JSON 4xx). Provider keys are used transiently for that request only —
never stored, logged, or included in error messages (upstream errors are redacted). `baseUrl` may be any `https://`
URL; plain `http://` is only allowed for loopback/private/LAN addresses (e.g. Ollama on `127.0.0.1:11434`, which is
resolved on the server host). Requests are subject to the normal login and rate limit (`RATE_LIMIT_MAX`).

### Web static hosting

`GET /olchat/` (and `/olchat-api/web/`) serves `server/public/` (`index.html`, hashed assets, `manifest.webmanifest`,
`icon.svg`, PNG icons, `sw.js`). Unknown non-file paths under those prefixes fall back to `index.html`; unknown API
paths stay JSON 404. `/olchat` and `/olchat-api/web` redirect to their trailing-slash form.

### Errors

`{ "error": { "code": "snake_case_code", "message": "human readable" } }` with standard HTTP status codes
(400 validation, 401 unauthenticated, 403 forbidden, 404 not found, 409 conflict, 413 too large, 429 rate limit).
Auth endpoints are rate limited separately (`AUTH_RATE_LIMIT_MAX` per minute per IP).

## Files

```
src/config.js        environment configuration
src/server.js        entry point
src/app.js           Fastify app: plugins, error handler, all routes, static web hosting
src/ai.js            AI proxy: provider request builders, SSE/NDJSON normalization, model listing
public/              built web client (PWA) served at /olchat/
src/lib/util.js      hashing, JWT, validation helpers
src/db/index.js      repository factory (mysql | mock)
src/db/mysql.js      MySQL repository (parameterized SQL)
src/db/memory.js     in-memory repository (dev + tests)
src/migrations/      versioned SQL migrations
src/migrate.js       migration runner (npm run migrate)
test/api.test.js     API tests (node:test, in-memory)
test/ai.test.js      AI proxy + web static serving tests (node:test, mock upstream)
test/mysql-params.test.js  placeholder/parameter audit for every MySqlRepository query (fake pool)
test/integration.test.js  optional MySQL integration test (MYSQL_TEST_* env vars)
deploy/              systemd units (API + 5-minute auto-updater timer), updater/installer scripts, Apache snippet
```

The web client source lives in `../web/` (React + Vite). `server/public/` is its production build and is tracked so
deploying the server folder is enough; Apache must also proxy `/olchat` (see `deploy/apache-olchat-api.conf`) — without
that rule the app still loads at `https://YOUR-DOMAIN/olchat-api/web/`.
