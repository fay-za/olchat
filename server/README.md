# OLChat server

Self-hosted REST API for the OLChat Android app: accounts, cloud sync of your own chats/characters, and the
public discovery/community endpoints (browse, like, comment, follow). Node.js + Fastify + MySQL (mysql2) +
bcryptjs + JWT (`jsonwebtoken`). No external services are required; your server never talks to any AI provider
(the app calls providers directly with the user's own keys).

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
- The API binds to `127.0.0.1` by default and is published by Apache under `OLCHAT_BASE_PATH`
  (default `/olchat-api`) **without stripping the prefix**.
- MySQL access uses TLS (`MYSQL_REQUIRE_SSL=true`, optional `MYSQL_SSL_CA`).
- The first account becomes admin only when `FIRST_USER_ADMIN=true`; otherwise promote manually:
  `UPDATE users SET is_admin = 1 WHERE username = 'yourname';` (admin endpoints can disable users and remove
  public characters/comments). There is no admin web UI.
- Registration can be closed (`REGISTRATION_ENABLED=false`) or gated by a shared invite code
  (`REGISTRATION_INVITE_CODE`).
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
| Admin | `POST /admin/users/:id/disable`, `DELETE /admin/characters/:id`, `DELETE /admin/comments/:id` |

### Sync model

Every syncable row has an `id` (UUID string from the app; `chatSummaries` uses `chatId`), `createdAt`,
`updatedAt` (epoch ms) and `deleted` (tombstone flag). `POST /sync/push` accepts arrays keyed by
`characters`, `personas`, `scenarios`, `chats`, `messages`, `pinnedMemories`, `chatSummaries`,
`chatScenarioStates`, `likes`, `appearance`, `tombstones`. Last write wins by `updatedAt`; rows older than the
server copy are returned under `conflicts` with the server version so the client can re-merge, and invalid rows
(e.g. a message for an unknown chat) are listed under `rejected` without failing the whole push. Rows are
scoped to their owner; a public character owned by someone else is never overwritten through sync.

### Errors

`{ "error": { "code": "snake_case_code", "message": "human readable" } }` with standard HTTP status codes
(400 validation, 401 unauthenticated, 403 forbidden, 404 not found, 409 conflict, 413 too large, 429 rate limit).
Auth endpoints are rate limited separately (`AUTH_RATE_LIMIT_MAX` per minute per IP).

## Files

```
src/config.js        environment configuration
src/server.js        entry point
src/app.js           Fastify app: plugins, error handler, all routes
src/lib/util.js      hashing, JWT, validation helpers
src/db/index.js      repository factory (mysql | mock)
src/db/mysql.js      MySQL repository (parameterized SQL)
src/db/memory.js     in-memory repository (dev + tests)
src/migrations/      versioned SQL migrations
src/migrate.js       migration runner (npm run migrate)
test/api.test.js     API tests (node:test, in-memory)
test/integration.test.js  optional MySQL integration test (MYSQL_TEST_* env vars)
deploy/              systemd unit + Apache snippet
```
