import Fastify from 'fastify';
import rateLimit from '@fastify/rate-limit';
import swagger from '@fastify/swagger';
import swaggerUi from '@fastify/swagger-ui';
import fastifyStatic from '@fastify/static';
import fs from 'node:fs';
import path from 'node:path';
import { parseChatRequest, streamChatEvents, fetchModels } from './ai.js';
import {
  HttpError, badRequest, unauthorized, forbidden, notFound, newId, nowMs, hashPassword, verifyPassword,
  signAccessToken, verifyAccessToken, newRefreshToken, refreshTokenHash, validateUsername, validatePassword, validateEmail,
  requireString, optString, requireObject, clampPaging, parseSince, isUuid, cleanCommentBody,
} from './lib/util.js';

export async function buildApp({ config, repository, logger = false }) {
  const app = Fastify({ logger, bodyLimit: config.bodyLimit, trustProxy: false });
  const prefix = config.basePath;

  await app.register(swagger, {
    openapi: {
      info: { title: 'OLChat API', description: 'Self-hosted character server for the OLChat Android app. Mounted under a configurable path prefix (default /olchat-api); the prefix is part of every route.', version: '1.0.0' },
      servers: [{ url: config.publicUrl }],
      components: { securitySchemes: { bearerAuth: { type: 'http', scheme: 'bearer', bearerFormat: 'JWT' } } },
      security: [{ bearerAuth: [] }],
    },
  });
  await app.register(rateLimit, { global: true, max: config.rateLimit.globalMax, timeWindow: '1 minute' });
  await app.register(swaggerUi, { routePrefix: `${prefix}/docs`, staticCSP: true });

  // ---------- web client (PWA built into server/public) ----------
  const webBase = config.web?.basePath ?? '/olchat';
  const webDir = config.web?.dir;
  const serveWeb = !!(config.web?.enabled !== false && webDir && fs.existsSync(path.join(webDir, 'index.html')));
  if (serveWeb) {
    // Canonical URL /olchat/ plus a zero-Apache-change fallback under the API prefix (/olchat-api/web/).
    await app.register(fastifyStatic, { root: webDir, prefix: `${webBase || ''}/` });
    await app.register(fastifyStatic, { root: webDir, prefix: `${prefix}/web/`, decorateReply: false });
  }

  app.setErrorHandler((err, req, reply) => {
    if (err instanceof HttpError) return reply.code(err.status).send({ error: { code: err.code, message: err.message } });
    if (err.statusCode === 413 || err.code === 'FST_ERR_CTP_BODY_TOO_LARGE') return reply.code(413).send({ error: { code: 'payload_too_large', message: 'Request body is too large.' } });
    if (err.code === 'FST_ERR_CTP_INVALID_JSON_BODY' || err instanceof SyntaxError) return reply.code(400).send({ error: { code: 'invalid_json', message: 'Request body is not valid JSON.' } });
    if (err.validation) return reply.code(400).send({ error: { code: 'bad_request', message: err.message } });
    if (err.statusCode && err.statusCode >= 400 && err.statusCode < 500) return reply.code(err.statusCode).send({ error: { code: err.code ?? 'bad_request', message: err.message } });
    if (logger) req.log.error(err);
    return reply.code(500).send({ error: { code: 'internal', message: 'Something went wrong on the server.' } });
  });
  app.setNotFoundHandler((req, reply) => {
    if (serveWeb && req.method === 'GET') {
      const pathname = req.url.split('?')[0];
      const webPaths = [`${webBase}/`, `${prefix}/web/`];
      if (webPaths.some((p) => pathname.startsWith(p)) && !path.extname(pathname)) return reply.sendFile('index.html');
    }
    return reply.code(404).send({ error: { code: 'not_found', message: 'No such endpoint.' } });
  });

  // ---------- helpers ----------
  const userRole = (u) => (u.isAdmin ? 'admin' : (u.isModerator ? 'moderator' : 'user'));
  const publicUser = (u) => ({
    id: u.id, username: u.username, email: u.email ?? null, isAdmin: !!u.isAdmin, isModerator: !!u.isModerator,
    role: userRole(u), createdAt: u.createdAt,
  });

  function bearer(req) {
    const h = req.headers.authorization || '';
    return h.startsWith('Bearer ') ? h.slice(7).trim() : null;
  }
  async function loadUser(req) {
    const token = bearer(req);
    const payload = token ? verifyAccessToken(token, config) : null;
    if (!payload) return null;
    const user = await repository.getUserById(payload.sub);
    return user && !user.disabled ? user : null;
  }
  const auth = async (req) => {
    const token = bearer(req);
    const payload = token ? verifyAccessToken(token, config) : null;
    if (!payload) throw unauthorized('Sign in first.');
    const user = await repository.getUserById(payload.sub);
    if (!user) throw unauthorized('Your session is no longer valid. Sign in again.');
    if (user.disabled) throw forbidden('This account has been disabled.', 'account_disabled');
    req.user = user;
  };
  const adminOnly = async (req) => {
    await auth(req);
    if (!req.user.isAdmin) throw forbidden('Administrator access is required.');
  };
  const staffOnly = async (req) => {
    await auth(req);
    if (!req.user.isAdmin && !req.user.isModerator) throw forbidden('Moderator or administrator access is required.');
  };
  const authLimit = { config: { rateLimit: { max: config.rateLimit.authMax, timeWindow: '1 minute' } } };

  async function issueTokens(user) {
    const now = nowMs();
    const refreshToken = newRefreshToken();
    await repository.saveRefreshToken({ id: newId(), userId: user.id, tokenHash: refreshTokenHash(refreshToken), expiresAt: now + config.jwt.refreshTtlSec * 1000, createdAt: now });
    return { accessToken: signAccessToken(user, config), refreshToken, expiresIn: config.jwt.accessTtlSec };
  }

  const api = async (instance) => {
    // Route helper: accepts (url, handler) or (url, handler, opts) or (url, opts, handler), so option objects can trail.
    const wrap = (method) => (url, a, b) => (typeof a === 'function' ? instance[method](prefix + url, b ?? {}, a) : instance[method](prefix + url, a, b));
    const rGet = wrap('get'); const rPost = wrap('post'); const rPut = wrap('put'); const rPatch = wrap('patch'); const rDelete = wrap('delete');
    rGet('/health', async () => ({ status: 'ok', service: 'olchat-api', mode: config.mode, time: nowMs() }));

    // ================= AUTH =================
    rPost('/auth/register', authLimit, async (req, reply) => {
      if (!config.registration.enabled) throw forbidden('Registration is closed on this server.', 'registration_disabled');
      const body = requireObject(req.body);
      if (config.registration.inviteCode && body.inviteCode !== config.registration.inviteCode) throw forbidden('An invite code is required to register on this server.', 'invite_code_required');
      const username = validateUsername(body.username);
      const password = validatePassword(body.password);
      const email = validateEmail(body.email);
      if (await repository.getUserByUsername(username)) throw new HttpError(409, 'username_taken', 'That username is already taken.');
      if (email && (await repository.getUserByEmail(email))) throw new HttpError(409, 'email_taken', 'That email is already registered.');
      const now = nowMs();
      const isAdmin = config.registration.firstUserAdmin && (await repository.countUsers()) === 0;
      const user = await repository.createUser({ id: newId(), username, email, passwordHash: await hashPassword(password, config.bcryptRounds), isAdmin, createdAt: now, updatedAt: now });
      const tokens = await issueTokens(user);
      return reply.code(201).send({ user: publicUser(user), ...tokens });
    });

    rPost('/auth/login', authLimit, async (req) => {
      const body = requireObject(req.body);
      const username = typeof body.username === 'string' ? body.username.trim() : '';
      const password = typeof body.password === 'string' ? body.password : '';
      if (!username || !password) throw badRequest('Enter your username and password.', 'missing_credentials');
      const user = await repository.getUserByUsername(username);
      const ok = user ? await verifyPassword(password, user.passwordHash) : false;
      if (!user || !ok) throw unauthorized('Incorrect username or password.', 'invalid_credentials');
      if (user.disabled) throw forbidden('This account has been disabled.', 'account_disabled');
      const tokens = await issueTokens(user);
      return { user: publicUser(user), ...tokens };
    });

    rPost('/auth/refresh', authLimit, async (req) => {
      const body = requireObject(req.body);
      const token = requireString(body.refreshToken, 'refreshToken', { max: 500 });
      const row = await repository.getRefreshTokenByHash(refreshTokenHash(token));
      const now = nowMs();
      if (!row) throw unauthorized('Session expired. Sign in again.', 'invalid_refresh_token');
      if (row.revoked) {
        if (row.replacedBy) await repository.revokeAllRefreshTokens(row.userId, now); // token reuse: revoke the whole family
        throw unauthorized('Session expired. Sign in again.', 'invalid_refresh_token');
      }
      if (row.expiresAt <= now) throw unauthorized('Session expired. Sign in again.', 'invalid_refresh_token');
      const user = await repository.getUserById(row.userId);
      if (!user || user.disabled) throw forbidden('This account is disabled or was deleted.', 'account_disabled');
      const next = await issueTokens(user);
      await repository.revokeRefreshToken(row.id, next.refreshToken, now);
      return { user: publicUser(user), ...next };
    });

    rPost('/auth/logout', async (req, reply) => {
      const body = req.body && typeof req.body === 'object' ? req.body : {};
      if (typeof body.refreshToken === 'string' && body.refreshToken) {
        const row = await repository.getRefreshTokenByHash(refreshTokenHash(body.refreshToken));
        if (row) await repository.revokeRefreshToken(row.id, null, nowMs());
      }
      return reply.code(204).send();
    });

    // ================= ME =================
    rGet('/me', { preHandler: auth }, async (req) => publicUser(req.user));
    rPatch('/me', { preHandler: auth }, async (req) => {
      const body = requireObject(req.body);
      const patch = { updatedAt: nowMs() };
      if ('email' in body) {
        const email = validateEmail(body.email);
        if (email) { const other = await repository.getUserByEmail(email); if (other && other.id !== req.user.id) throw new HttpError(409, 'email_taken', 'That email is already registered.'); }
        patch.email = email;
      }
      if (body.newPassword !== undefined) {
        validatePassword(body.newPassword);
        if (!(await verifyPassword(String(body.currentPassword ?? ''), req.user.passwordHash))) throw forbidden('Your current password is not correct.', 'wrong_password');
        patch.passwordHash = await hashPassword(body.newPassword, config.bcryptRounds);
      }
      const updated = await repository.updateUser(req.user.id, patch);
      if (patch.passwordHash) await repository.revokeAllRefreshTokens(req.user.id, nowMs());
      return publicUser(updated);
    });
    rPost('/me/password', { preHandler: auth }, async (req, reply) => {
      const body = requireObject(req.body);
      if (!(await verifyPassword(String(body.currentPassword ?? ''), req.user.passwordHash))) throw forbidden('Your current password is not correct.', 'wrong_password');
      const next = validatePassword(body.newPassword);
      await repository.updateUser(req.user.id, { passwordHash: await hashPassword(next, config.bcryptRounds), updatedAt: nowMs() });
      await repository.revokeAllRefreshTokens(req.user.id, nowMs());
      return reply.code(204).send();
    });
    rDelete('/me', { preHandler: auth }, async (req, reply) => {
      const body = requireObject(req.body ?? {});
      if (!(await verifyPassword(String(body.password ?? ''), req.user.passwordHash))) throw forbidden('Your password is not correct.', 'wrong_password');
      await repository.deleteUser(req.user.id);
      return reply.code(204).send();
    });
    rGet('/me/export', { preHandler: auth }, async (req) => {
      const uid = req.user.id;
      return {
        exportedAt: nowMs(), format: 'olchat-account-export', version: 1, user: publicUser(req.user),
        characters: await repository.listOwnerCharacters(uid, { includeDeleted: false }),
        personas: await repository.listPersonas(uid), scenarios: await repository.listScenarios(uid),
        chats: await repository.listChats(uid), messages: await repository.listMessages(uid), pinnedMemories: await repository.listPinned(uid),
        chatSummaries: await repository.listSummaries(uid), chatScenarioStates: await repository.listScenarioStates(uid),
        likes: (await repository.listLikesByUser(uid, 0)).filter((l) => !l.deleted).map((l) => l.characterId),
        following: await repository.listFollowingIds(uid), appearance: (await repository.getAppearance(uid))?.appearance ?? null,
      };
    });

    // ================= CHARACTERS =================
    const canView = (c, viewer) => {
      if (!c) return false;
      const owner = viewer && viewer.id === c.ownerId;
      if (c.deleted) return !!(viewer && viewer.isAdmin);
      if (owner || (viewer && viewer.isAdmin)) return true;
      return c.visibility === 'public' || c.visibility === 'unlisted';
    };
    const charView = async (row, viewer) => ({ ...row, liked: viewer ? await repository.isLiked(viewer.id, row.id) : false });

    function characterRowFromBody(body, user, existing, now) {
      const b = requireObject(body);
      const name = requireString(b.name, 'name', { max: 120, min: 1 }).trim();
      const tagsIn = Array.isArray(b.tags) ? b.tags : Array.isArray(b.card?.tags) ? b.card.tags : [];
      const tags = [...new Set(tagsIn.map((t) => String(t).trim().toLowerCase().slice(0, 60)).filter(Boolean))].slice(0, 20);
      const card = b.card && typeof b.card === 'object' && !Array.isArray(b.card) ? { ...b.card } : {};
      card.tags = tags;
      const newAvatar = typeof b.avatarUrl === 'string' && b.avatarUrl.length > 0 && b.avatarUrl.length <= 1500000 && /^data:image\/(png|jpeg|jpg|webp);base64,/i.test(b.avatarUrl);
      if (newAvatar) card.avatarData = b.avatarUrl;
      else if (existing?.card?.avatarData) card.avatarData = existing.card.avatarData; // edits without a new picture keep the published avatar
      return {
        id: existing?.id ?? newId(), ownerId: existing?.ownerId ?? user.id, name,
        tagline: optString(b.tagline, 'tagline', { max: 200 }).trim(), description: optString(b.description, 'description', { max: 30000 }),
        personality: optString(b.personality, 'personality', { max: 30000 }), scenarioText: optString(b.scenarioText, 'scenarioText', { max: 30000 }),
        greeting: optString(b.greeting, 'greeting', { max: 30000 }), exampleDialogue: optString(b.exampleDialogue, 'exampleDialogue', { max: 30000 }),
        avatarUrl: typeof b.avatarUrl === 'string' && b.avatarUrl.length <= 600 ? b.avatarUrl : null,
        pronouns: ['she/her', 'he/him', 'they/them', 'none'].includes(b.pronouns) ? b.pronouns : 'none',
        category: optString(b.category, 'category', { max: 60 }).trim(), language: optString(b.language, 'language', { max: 16 }).trim() || 'en',
        visibility: ['private', 'unlisted', 'public'].includes(b.visibility) ? b.visibility : 'private',
        tags, card, remixOfId: isUuid(b.remixOfId) ? b.remixOfId : null, creatorId: user.id, creatorName: existing?.creatorName || user.username,
        createdAt: existing?.createdAt ?? now, updatedAt: now, deleted: false,
      };
    }

    rGet('/characters', async (req) => {
      const q = req.query ?? {};
      const { page, pageSize, offset } = clampPaging(q);
      const viewer = await loadUser(req);
      if (q.mine === '1' || q.mine === 'true') {
        if (!viewer) throw unauthorized('Sign in first.');
        let rows = await repository.listOwnerCharacters(viewer.id, { includeDeleted: false });
        const needle = String(q.q ?? '').trim().toLowerCase();
        if (needle) rows = rows.filter((c) => [c.name, c.tagline, c.description, c.tags.join(' ')].some((f) => String(f ?? '').toLowerCase().includes(needle)));
        const items = rows.slice(offset, offset + pageSize);
        return { items, page, pageSize, total: rows.length, hasMore: offset + pageSize < rows.length };
      }
      const sort = ['new', 'trending', 'featured', 'recommended'].includes(q.sort) ? q.sort : 'new';
      const { items, total } = await repository.searchPublicCharacters({ q: String(q.q ?? '').slice(0, 200), category: String(q.category ?? '').slice(0, 60), tag: String(q.tag ?? '').slice(0, 60), sort, limit: pageSize, offset, viewerId: viewer?.id ?? null });
      return { items: await Promise.all(items.map((c) => charView(c, viewer))), page, pageSize, total, hasMore: offset + items.length < total };
    }, { schema: { tags: ['discovery'], summary: 'Search public characters (FULLTEXT + filters + paging) or list your own with ?mine=1' } });

    rPost('/characters', { preHandler: auth }, async (req, reply) => {
      const now = nowMs();
      const row = characterRowFromBody(req.body, req.user, null, now);
      const created = await repository.createCharacter(row);
      return reply.code(201).send(await charView(created, req.user));
    }, { schema: { tags: ['characters'], summary: 'Create a character' } });

    rGet('/characters/:id', async (req) => {
      if (!isUuid(req.params.id)) throw notFound('Character not found.');
      const viewer = await loadUser(req);
      const row = await repository.getCharacter(req.params.id);
      if (!canView(row, viewer)) throw notFound('Character not found.');
      return charView(row, viewer);
    }, { schema: { tags: ['characters'], summary: 'Get one character' } });

    rPut('/characters/:id', { preHandler: auth }, async (req) => {
      if (!isUuid(req.params.id)) throw notFound('Character not found.');
      const existing = await repository.getCharacter(req.params.id);
      if (!existing || existing.deleted) throw notFound('Character not found.');
      if (existing.ownerId !== req.user.id && !req.user.isAdmin) throw forbidden('Only the owner can edit this character.');
      const row = characterRowFromBody(req.body, existing.ownerId === req.user.id ? req.user : { ...req.user, id: existing.ownerId, username: existing.creatorName || req.user.username }, existing, nowMs());
      const updated = await repository.updateCharacter(existing.id, row);
      return charView(updated, req.user);
    }, { schema: { tags: ['characters'], summary: 'Update a character you own' } });

    rDelete('/characters/:id', { preHandler: auth }, async (req, reply) => {
      if (!isUuid(req.params.id)) throw notFound('Character not found.');
      const existing = await repository.getCharacter(req.params.id);
      if (!existing || existing.deleted) throw notFound('Character not found.');
      if (existing.ownerId !== req.user.id && !req.user.isAdmin) throw forbidden('Only the owner can delete this character.');
      const now = nowMs();
      await repository.softDeleteCharacter(existing.id, now);
      await repository.addTombstone(existing.ownerId ?? req.user.id, 'characters', existing.id, now);
      return reply.code(204).send();
    }, { schema: { tags: ['characters'], summary: 'Delete a character you own' } });

    rPost('/characters/:id/like', { preHandler: auth }, async (req) => {
      const c = await repository.getCharacter(req.params.id);
      if (!c || c.deleted || c.visibility !== 'public') throw notFound('Character not found.');
      const likesCount = await repository.likeCharacter(req.user.id, c.id, nowMs());
      return { liked: true, likesCount };
    }, { schema: { tags: ['community'], summary: 'Like / favorite a character' } });
    rDelete('/characters/:id/like', { preHandler: auth }, async (req) => {
      const c = await repository.getCharacter(req.params.id);
      if (!c) throw notFound('Character not found.');
      const likesCount = await repository.unlikeCharacter(req.user.id, c.id, nowMs());
      return { liked: false, likesCount };
    }, { schema: { tags: ['community'], summary: 'Remove your like' } });

    rGet('/characters/:id/comments', async (req) => {
      const c = await repository.getCharacter(req.params.id);
      const viewer = await loadUser(req);
      if (!canView(c, viewer) || c.visibility === 'private') throw notFound('Character not found.');
      const { page, pageSize, offset } = clampPaging(req.query ?? {});
      const { items, total } = await repository.listComments(c.id, pageSize, offset);
      return { items, total, page, pageSize, hasMore: offset + items.length < total };
    }, { schema: { tags: ['community'], summary: 'List comments on a character' } });

    rPost('/characters/:id/comments', { preHandler: auth }, async (req, reply) => {
      const c = await repository.getCharacter(req.params.id);
      if (!c || c.deleted || c.visibility !== 'public') throw notFound('Character not found.');
      const body = requireObject(req.body);
      const now = nowMs();
      const saved = await repository.addComment({ id: newId(), characterId: c.id, userId: req.user.id, body: cleanCommentBody(body.body), createdAt: now, updatedAt: now });
      return reply.code(201).send({ ...saved, username: req.user.username });
    }, { schema: { tags: ['community'], summary: 'Post a comment' } });

    rDelete('/comments/:id', { preHandler: auth }, async (req, reply) => {
      const c = await repository.getComment(req.params.id);
      if (!c || c.deleted) throw notFound('Comment not found.');
      if (c.userId !== req.user.id && !req.user.isAdmin && !req.user.isModerator) throw forbidden('You can only delete your own comments.');
      await repository.softDeleteComment(c.id, nowMs());
      return reply.code(204).send();
    });

    rGet('/characters/:id/similar', async (req) => {
      if (!isUuid(req.params.id)) throw notFound('Character not found.');
      const viewer = await loadUser(req);
      return repository.similarCharacters(req.params.id, 10, viewer?.id ?? null);
    }, { schema: { tags: ['discovery'], summary: 'Similar public characters' } });

    rGet('/tags', async (req) => ({ items: await repository.listTags(Math.min(Number(req.query?.limit) || 50, 100)) }));
    rGet('/categories', async (req) => ({ items: await repository.listCategories(Math.min(Number(req.query?.limit) || 50, 100)) }));

    // ================= FEED =================
    rGet('/feed', async (req) => {
      const viewer = await loadUser(req);
      const limit = Math.min(Math.max(Number(req.query?.limit) || 10, 1), 30);
      const get = async (sort, vid) => (await repository.searchPublicCharacters({ sort, limit, offset: 0, viewerId: vid })).items;
      return {
        featured: await Promise.all((await get('featured', viewer?.id ?? null)).map((c) => charView(c, viewer))),
        trending: await Promise.all((await get('trending', viewer?.id ?? null)).map((c) => charView(c, viewer))),
        new: await Promise.all((await get('new', viewer?.id ?? null)).map((c) => charView(c, viewer))),
        recommended: await Promise.all((await get('recommended', viewer?.id ?? null)).map((c) => charView(c, viewer))),
      };
    }, { schema: { tags: ['discovery'], summary: 'Home feed: featured, trending, new, recommended' } });

    // ================= USERS / FOLLOW =================
    rGet('/users/:id', async (req) => {
      if (!isUuid(req.params.id)) throw notFound('User not found.');
      const u = await repository.getUserById(req.params.id);
      if (!u) throw notFound('User not found.');
      const viewer = await loadUser(req);
      return {
        id: u.id, username: u.username, createdAt: u.createdAt, publicCharacters: await repository.countPublicCharactersByOwner(u.id),
        followers: await repository.followerCount(u.id), following: await repository.followingCount(u.id),
        isFollowing: viewer ? await repository.isFollowing(viewer.id, u.id) : false, isMe: viewer?.id === u.id,
        isFriend: viewer ? await repository.areFriends(viewer.id, u.id) : false,
      };
    }, { schema: { tags: ['community'], summary: 'Creator profile' } });

    rPost('/users/:id/follow', { preHandler: auth }, async (req) => {
      if (!isUuid(req.params.id)) throw notFound('User not found.');
      if (req.params.id === req.user.id) throw badRequest('You cannot follow yourself.');
      const target = await repository.getUserById(req.params.id);
      if (!target) throw notFound('User not found.');
      await repository.follow(req.user.id, target.id, nowMs());
      return { following: true, followers: await repository.followerCount(target.id) };
    }, { schema: { tags: ['community'], summary: 'Follow a creator' } });
    rDelete('/users/:id/follow', { preHandler: auth }, async (req) => {
      if (!isUuid(req.params.id)) throw notFound('User not found.');
      await repository.unfollow(req.user.id, req.params.id, nowMs());
      return { following: false, followers: await repository.followerCount(req.params.id) };
    }, { schema: { tags: ['community'], summary: 'Unfollow a creator' } });

    rGet('/users/:id/characters', async (req) => {
      if (!isUuid(req.params.id)) throw notFound('User not found.');
      const { page, pageSize, offset } = clampPaging(req.query ?? {});
      const viewer = await loadUser(req);
      const rows = (await repository.listOwnerCharacters(req.params.id)).filter((c) => c.visibility === 'public' && !c.deleted).sort((a, b) => b.createdAt - a.createdAt);
      const items = rows.slice(offset, offset + pageSize);
      return { items: await Promise.all(items.map((c) => charView(c, viewer))), total: rows.length, page, pageSize, hasMore: offset + items.length < rows.length };
    }, { schema: { tags: ['community'], summary: 'Public characters by a creator' } });


    // ================= FRIENDS (mutual) =================
    const friendRequestView = (r, incoming) => (incoming
      ? { id: r.id, fromUserId: r.fromUserId, fromUsername: r.fromUsername, toUserId: r.toUserId, toUsername: r.toUsername, createdAt: r.createdAt }
      : { id: r.id, fromUserId: r.fromUserId, fromUsername: r.fromUsername, toUserId: r.toUserId, toUsername: r.toUsername, createdAt: r.createdAt });

    rGet('/friends', { preHandler: auth }, async (req) => {
      const [friends, requests] = await Promise.all([repository.listFriends(req.user.id), repository.listFriendRequests(req.user.id)]);
      return { friends, incoming: requests.incoming, outgoing: requests.outgoing };
    }, { schema: { tags: ['friends'], summary: 'Mutual friends, incoming and outgoing friend requests' } });

    rGet('/users/search', { preHandler: auth }, async (req) => {
      const q = String(req.query?.q ?? '').trim();
      if (q.length < 2) return { items: [] };
      const [rows, requests] = await Promise.all([repository.searchUsers(req.user.id, q, 20), repository.listFriendRequests(req.user.id)]);
      const items = [];
      for (const u of rows) {
        items.push({
          id: u.id, username: u.username,
          isFriend: await repository.areFriends(req.user.id, u.id),
          hasIncomingRequest: requests.incoming.some((r) => r.fromUserId === u.id),
          hasOutgoingRequest: requests.outgoing.some((r) => r.toUserId === u.id),
        });
      }
      return { items };
    }, { schema: { tags: ['friends'], summary: 'Find people by username (min 2 characters)' } });

    rPost('/friends/requests', { preHandler: auth }, async (req, reply) => {
      const body = requireObject(req.body);
      const username = requireString(body.username, 'username', { max: 32, min: 1 }).trim();
      if (username.toLowerCase() === req.user.username.toLowerCase()) throw badRequest('You cannot add yourself.', 'self_request');
      const target = await repository.getUserByUsername(username);
      if (!target || target.deleted || target.disabled) throw notFound('No account with that username on this server.');
      if (await repository.areFriends(req.user.id, target.id)) throw new HttpError(409, 'already_friends', 'You are already friends.');
      const now = nowMs();
      const existing = await repository.getFriendRequestBetween(req.user.id, target.id);
      if (existing && existing.status === 'PENDING') {
        if (existing.fromUserId === target.id) {
          // They had already asked us: this request accepts theirs.
          await repository.updateFriendRequest(existing.id, { status: 'ACCEPTED', updatedAt: now });
          await repository.createFriendship(req.user.id, target.id, now);
          return reply.code(200).send({ status: 'accepted', friend: { id: target.id, username: target.username, since: now }, request: null });
        }
        return reply.code(200).send({ status: 'pending', friend: null, request: { id: existing.id, fromUserId: req.user.id, fromUsername: req.user.username, toUserId: target.id, toUsername: target.username, createdAt: existing.createdAt } });
      }
      const saved = existing
        ? await repository.updateFriendRequest(existing.id, { fromUserId: req.user.id, toUserId: target.id, status: 'PENDING', updatedAt: now })
        : await repository.createFriendRequest({ id: newId(), fromUserId: req.user.id, toUserId: target.id, status: 'PENDING', createdAt: now, updatedAt: now });
      return reply.code(201).send({ status: 'pending', friend: null, request: { id: saved.id, fromUserId: req.user.id, fromUsername: req.user.username, toUserId: target.id, toUsername: target.username, createdAt: saved.createdAt } });
    }, { schema: { tags: ['friends'], summary: 'Send a friend request by username (auto-accepts if they already asked you)' } });

    rPost('/friends/requests/:id/accept', { preHandler: auth }, async (req) => {
      const r = await repository.getFriendRequest(req.params.id);
      if (!r || r.status !== 'PENDING' || r.toUserId !== req.user.id) throw notFound('Friend request not found.');
      const now = nowMs();
      await repository.updateFriendRequest(r.id, { status: 'ACCEPTED', updatedAt: now });
      await repository.createFriendship(r.fromUserId, r.toUserId, now);
      const other = await repository.getUserById(r.fromUserId);
      return { status: 'accepted', friend: { id: other.id, username: other.username, since: now }, request: null };
    }, { schema: { tags: ['friends'], summary: 'Accept an incoming friend request (becomes a mutual friendship)' } });

    rPost('/friends/requests/:id/decline', { preHandler: auth }, async (req) => {
      const r = await repository.getFriendRequest(req.params.id);
      if (!r || r.status !== 'PENDING' || (r.toUserId !== req.user.id && r.fromUserId !== req.user.id)) throw notFound('Friend request not found.');
      if (r.fromUserId === req.user.id) { await repository.deleteFriendRequest(r.id); return { status: 'cancelled' }; } // sender cancels
      await repository.updateFriendRequest(r.id, { status: 'DECLINED', updatedAt: nowMs() });
      return { status: 'declined' };
    }, { schema: { tags: ['friends'], summary: 'Decline an incoming request (or cancel your own outgoing one)' } });

    rDelete('/friends/:userId', { preHandler: auth }, async (req, reply) => {
      if (!isUuid(req.params.userId)) throw notFound('User not found.');
      await repository.deleteFriendship(req.user.id, req.params.userId);
      return reply.code(204).send();
    }, { schema: { tags: ['friends'], summary: 'Remove a friend (unfriend both ways)' } });

    // ================= SHARED GROUP CHATS =================
    const withGroupMessages = async (group) => ({ ...group, messages: await repository.listGroupMessages(group.id, 0, 500) });
    const inviteView = (i, group, inviterName, toUserId) => ({
      id: i.id, groupId: i.groupId, groupName: group.name, inviterName, toUserId, createdAt: i.createdAt,
      memberCount: group.members.length, characterNames: group.characters.map((c) => c.name),
    });
    const loadGroup = async (id, userId, code = 'group_not_found') => {
      const group = await repository.getGroup(id);
      if (!group || !(await repository.isGroupMember(id, userId))) throw new HttpError(404, code, 'Group not found.');
      return group;
    };

    rPost('/groups', { preHandler: auth }, async (req, reply) => {
      const body = requireObject(req.body);
      const charsIn = Array.isArray(body.characters) ? body.characters.slice(0, 12) : [];
      if (charsIn.length === 0) throw badRequest('A group needs at least one character.', 'invalid_characters');
      if (body.id !== undefined && body.id !== null && !isUuid(body.id)) throw badRequest('Group id must be a UUID.', 'invalid_id');
      const id = isUuid(body.id) ? body.id : newId();
      const existing = await repository.getGroup(id);
      if (existing) {
        if (!(await repository.isGroupMember(id, req.user.id))) throw forbidden('That group belongs to someone else.', 'group_taken');
        return withGroupMessages(existing); // idempotent: the chat was already shared from this or another device
      }
      const now = nowMs();
      const characters = [];
      for (const c of charsIn) {
        if (!c || typeof c !== 'object' || Array.isArray(c)) throw badRequest('Each character must be an object.', 'invalid_characters');
        characters.push({
          id: isUuid(c.id) ? c.id : newId(), name: requireString(c.name ?? 'Character', 'character.name', { max: 120, min: 1 }).trim(),
          description: optString(c.description, 'character.description', { max: 8000 }), personality: optString(c.personality, 'character.personality', { max: 8000 }),
          pronouns: ['she/her', 'he/him', 'they/them', 'none'].includes(c.pronouns) ? c.pronouns : 'none', greeting: optString(c.greeting, 'character.greeting', { max: 8000 }),
        });
      }
      const name = optString(body.name, 'name', { max: 200 }).trim() || characters.map((c) => c.name).join(' & ');
      const group = await repository.createGroup({ id, name, ownerId: req.user.id, characters, now });
      return reply.code(201).send(await withGroupMessages(group));
    }, { schema: { tags: ['groups'], summary: 'Share a group chat (idempotent when the chat id already exists for you)' } });

    rGet('/groups', { preHandler: auth }, async (req) => ({ items: (await repository.listUserGroups(req.user.id)).map((g) => ({ ...g, messages: [] })) }),
      { schema: { tags: ['groups'], summary: 'Shared group chats you are a member of' } });

    rGet('/groups/invites', { preHandler: auth }, async (req) => ({ items: await repository.listIncomingGroupInvites(req.user.id) }),
      { schema: { tags: ['groups'], summary: 'Pending invitations to friends\' group chats' } });

    rPost('/groups/invites/:id/accept', { preHandler: auth }, async (req) => {
      const inv = await repository.getGroupInvite(req.params.id);
      if (!inv || inv.status !== 'PENDING' || inv.inviteeId !== req.user.id) throw notFound('Invitation not found.');
      const group = await repository.getGroup(inv.groupId);
      if (!group) throw notFound('This group no longer exists.');
      const now = nowMs();
      await repository.addGroupMember(inv.groupId, req.user.id, now);
      await repository.updateGroupInvite(inv.id, { status: 'ACCEPTED', updatedAt: now });
      return withGroupMessages(await repository.getGroup(inv.groupId));
    }, { schema: { tags: ['groups'], summary: 'Accept a group invitation; returns the group with members, characters and messages' } });

    rPost('/groups/invites/:id/decline', { preHandler: auth }, async (req) => {
      const inv = await repository.getGroupInvite(req.params.id);
      if (!inv || inv.status !== 'PENDING' || inv.inviteeId !== req.user.id) throw notFound('Invitation not found.');
      await repository.updateGroupInvite(inv.id, { status: 'DECLINED', updatedAt: nowMs() });
      return { status: 'declined' };
    }, { schema: { tags: ['groups'], summary: 'Decline a group invitation' } });

    rDelete('/groups/invites/:id', { preHandler: auth }, async (req, reply) => {
      const inv = await repository.getGroupInvite(req.params.id);
      if (!inv || (inv.inviterId !== req.user.id && inv.inviteeId !== req.user.id)) throw notFound('Invitation not found.');
      await repository.deleteGroupInvite(inv.id);
      return reply.code(204).send();
    }, { schema: { tags: ['groups'], summary: 'Cancel an invitation you sent' } });

    rGet('/groups/:id', { preHandler: auth }, async (req) => {
      if (!isUuid(req.params.id)) throw notFound('Group not found.');
      return withGroupMessages(await loadGroup(req.params.id, req.user.id));
    }, { schema: { tags: ['groups'], summary: 'One shared group with members, characters and messages' } });

    rPatch('/groups/:id', { preHandler: auth }, async (req) => {
      if (!isUuid(req.params.id)) throw notFound('Group not found.');
      const group = await loadGroup(req.params.id, req.user.id);
      if (group.ownerId !== req.user.id) throw forbidden('Only the group owner can rename it.');
      const body = requireObject(req.body);
      const name = requireString(body.name ?? '', 'name', { max: 200, min: 1 }).trim();
      await repository.renameGroup(group.id, name, nowMs());
      return withGroupMessages(await repository.getGroup(group.id));
    }, { schema: { tags: ['groups'], summary: 'Rename a shared group (owner only)' } });

    rPost('/groups/:id/invites', { preHandler: auth }, async (req, reply) => {
      if (!isUuid(req.params.id)) throw notFound('Group not found.');
      const group = await loadGroup(req.params.id, req.user.id);
      const body = requireObject(req.body);
      if (!isUuid(body.userId)) throw badRequest('userId must be a UUID.', 'invalid_user');
      if (!(await repository.areFriends(req.user.id, body.userId))) throw forbidden('You can only invite your friends.', 'not_friends');
      if (await repository.isGroupMember(group.id, body.userId)) throw new HttpError(409, 'already_member', 'They are already in this group.');
      const now = nowMs();
      const existing = await repository.getGroupInviteBetween(group.id, body.userId);
      if (existing && existing.status === 'PENDING') return reply.code(200).send(inviteView(existing, group, req.user.username, body.userId));
      const saved = existing
        ? await repository.updateGroupInvite(existing.id, { inviterId: req.user.id, status: 'PENDING', createdAt: now, updatedAt: now })
        : await repository.createGroupInvite({ id: newId(), groupId: group.id, inviterId: req.user.id, inviteeId: body.userId, status: 'PENDING', createdAt: now, updatedAt: now });
      return reply.code(201).send(inviteView(saved, group, req.user.username, body.userId));
    }, { schema: { tags: ['groups'], summary: 'Invite a mutual friend to a shared group' } });

    rDelete('/groups/:id/members/me', { preHandler: auth }, async (req, reply) => {
      if (!isUuid(req.params.id)) throw notFound('Group not found.');
      const group = await repository.getGroupRow(req.params.id);
      if (!group || !(await repository.isGroupMember(req.params.id, req.user.id))) throw notFound('Group not found.');
      const now = nowMs();
      if (group.ownerId === req.user.id) await repository.deleteGroup(req.params.id, now); // owner leaving closes the group
      else await repository.removeGroupMember(req.params.id, req.user.id, now);
      return reply.code(204).send();
    }, { schema: { tags: ['groups'], summary: 'Leave a shared group (the owner closing it removes it for everyone)' } });

    rGet('/groups/:id/messages', { preHandler: auth }, async (req) => {
      if (!isUuid(req.params.id)) throw notFound('Group not found.');
      await loadGroup(req.params.id, req.user.id);
      const since = parseSince(req.query?.since);
      return { items: await repository.listGroupMessages(req.params.id, since, 500) };
    }, { schema: { tags: ['groups'], summary: 'Messages after sequence number `since` (poll with the last seen seq)' } });

    rPost('/groups/:id/messages', { preHandler: auth }, async (req, reply) => {
      if (!isUuid(req.params.id)) throw notFound('Group not found.');
      const group = await loadGroup(req.params.id, req.user.id);
      const body = requireObject(req.body);
      const messageId = isUuid(body.id) ? body.id : newId();
      const prior = await repository.getGroupMessage(messageId);
      if (prior) { // idempotent retry of the same client-generated message id
        if (prior.groupId !== group.id) throw new HttpError(409, 'id_conflict', 'That message id belongs to another group.');
        return prior;
      }
      const role = body.role === 'CHARACTER' ? 'CHARACTER' : 'USER';
      const text = requireString(body.text, 'text', { max: 10000, min: 1 });
      let character = null;
      if (role === 'CHARACTER') {
        character = group.characters.find((c) => c.id === body.characterId);
        if (!character) throw badRequest('Unknown character for this group.', 'invalid_character');
      }
      const saved = await repository.addGroupMessage({
        id: messageId, groupId: group.id, senderId: req.user.id, senderName: role === 'CHARACTER' ? character.name : req.user.username,
        role, characterId: character?.id ?? null, text, createdAt: nowMs(),
      });
      return reply.code(201).send(saved);
    }, { schema: { tags: ['groups'], summary: 'Post a message (member text or an AI character reply) to a shared group' } });

    // ================= PERSONAS =================
    const personaFromBody = (b, existing, now) => {
      const body = requireObject(b);
      return {
        id: existing?.id ?? newId(), name: requireString(body.name ?? 'Persona', 'name', { max: 80 }).trim() || 'Persona', description: optString(body.description, 'description', { max: 5000 }),
        avatarUrl: body.avatarUrl && typeof body.avatarUrl === 'string' && body.avatarUrl.length <= 1500000 ? body.avatarUrl : null,
        isDefault: !!body.isDefault, deleted: !!body.deleted, createdAt: existing?.createdAt ?? now, updatedAt: Number(body.updatedAt) || now,
      };
    };
    rGet('/personas', { preHandler: auth }, async (req) => ({ items: await repository.listPersonas(req.user.id) }));
    rGet('/personas/:id', { preHandler: auth }, async (req) => { const p = await repository.getPersona(req.params.id, req.user.id); if (!p || p.deleted) throw notFound('Persona not found.'); return p; });
    rPost('/personas', { preHandler: auth }, async (req, reply) => { const p = await repository.upsertPersona(req.user.id, personaFromBody(req.body, null, nowMs())); return reply.code(201).send(p); });
    rPut('/personas/:id', { preHandler: auth }, async (req) => { const existing = await repository.getPersona(req.params.id, req.user.id); if (!existing || existing.deleted) throw notFound('Persona not found.'); return repository.upsertPersona(req.user.id, personaFromBody(req.body, existing, nowMs())); });
    rDelete('/personas/:id', { preHandler: auth }, async (req, reply) => { const now = nowMs(); await repository.softDeletePersona(req.params.id, req.user.id, now); await repository.addTombstone(req.user.id, 'personas', req.params.id, now); return reply.code(204).send(); });

    // ================= SCENARIOS =================
    const scenarioFromBody = (b, existing, now, userId) => {
      const body = requireObject(b);
      const existingMs = new Map((existing?.milestones ?? []).map((m) => [m.id, m]));
      const milestones = (Array.isArray(body.milestones) ? body.milestones : []).slice(0, 200).map((m) => {
        const id = isUuid(m?.id) ? m.id : newId(); const prev = existingMs.get(id);
        return { id, title: optString(m?.title, 'milestone.title', { max: 200 }), whatMustHappen: optString(m?.whatMustHappen, 'milestone.whatMustHappen', { max: 3000 }), notes: optString(m?.notes, 'milestone.notes', { max: 3000 }), pacingMinMessages: Number.isFinite(Number(m?.pacingMinMessages)) ? Number(m.pacingMinMessages) : null, pacingMaxMessages: Number.isFinite(Number(m?.pacingMaxMessages)) ? Number(m.pacingMaxMessages) : null, createdAt: prev?.createdAt ?? now, updatedAt: now };
      });
      return { id: existing?.id ?? newId(), title: requireString(body.title ?? 'Scenario', 'title', { max: 160 }).trim() || 'Scenario', description: optString(body.description, 'description', { max: 5000 }), characterId: isUuid(body.characterId) ? body.characterId : null, orderMode: body.orderMode === 'FLEXIBLE' ? 'FLEXIBLE' : 'STRICT', milestones, deleted: !!body.deleted, createdAt: existing?.createdAt ?? now, updatedAt: Number(body.updatedAt) || now, ownerId: userId };
    };
    rGet('/scenarios', { preHandler: auth }, async (req) => ({ items: await repository.listScenarios(req.user.id) }));
    rGet('/scenarios/:id', { preHandler: auth }, async (req) => { const s = await repository.getScenario(req.params.id, req.user.id); if (!s || s.deleted) throw notFound('Scenario not found.'); return s; });
    rPost('/scenarios', { preHandler: auth }, async (req, reply) => { const s = await repository.upsertScenario(req.user.id, scenarioFromBody(req.body, null, nowMs(), req.user.id)); return reply.code(201).send(s); });
    rPut('/scenarios/:id', { preHandler: auth }, async (req) => { const existing = await repository.getScenario(req.params.id, req.user.id); if (!existing || existing.deleted) throw notFound('Scenario not found.'); return repository.upsertScenario(req.user.id, scenarioFromBody(req.body, existing, nowMs(), req.user.id)); });
    rDelete('/scenarios/:id', { preHandler: auth }, async (req, reply) => { const now = nowMs(); await repository.softDeleteScenario(req.params.id, req.user.id, now); await repository.addTombstone(req.user.id, 'scenarios', req.params.id, now); return reply.code(204).send(); });

    // ================= CHATS =================
    const chatFromBody = (b, existing, now) => {
      const body = requireObject(b);
      return {
        id: existing?.id ?? newId(), title: optString(body.title, 'title', { max: 200 }), characterIds: (Array.isArray(body.characterIds) ? body.characterIds : []).filter(isUuid).slice(0, 20),
        personaId: isUuid(body.personaId) ? body.personaId : null, scenarioId: isUuid(body.scenarioId) ? body.scenarioId : null, providerConfigId: isUuid(body.providerConfigId) ? body.providerConfigId : null,
        model: body.model ? requireString(body.model, 'model', { max: 160 }) : null, generationOverrides: body.generationOverrides ?? null, wallpaperOverride: body.wallpaperOverride ?? null,
        summaryText: optString(body.summaryText, 'summaryText', { max: 50000 }), summarizedUpToMessageId: isUuid(body.summarizedUpToMessageId) ? body.summarizedUpToMessageId : null,
        deleted: !!body.deleted, createdAt: existing?.createdAt ?? now, updatedAt: Number(body.updatedAt) || now,
      };
    };
    const ownedChat = async (req) => { const c = await repository.getChat(req.params.chatId ?? req.params.id, req.user.id); if (!c || c.deleted) throw notFound('Chat not found.'); return c; };
    rGet('/chats', { preHandler: auth }, async (req) => ({ items: await repository.listChats(req.user.id) }));
    rGet('/chats/:id', { preHandler: auth }, async (req) => ownedChat(req));
    rPost('/chats', { preHandler: auth }, async (req, reply) => { const c = await repository.upsertChat(req.user.id, chatFromBody(req.body, null, nowMs())); return reply.code(201).send(c); });
    rPut('/chats/:id', { preHandler: auth }, async (req) => { const existing = await ownedChat(req); return repository.upsertChat(req.user.id, chatFromBody(req.body, existing, nowMs())); });
    rDelete('/chats/:id', { preHandler: auth }, async (req, reply) => { await ownedChat(req); const now = nowMs(); await repository.softDeleteChat(req.params.id, req.user.id, now); await repository.addTombstone(req.user.id, 'chats', req.params.id, now); return reply.code(204).send(); });
    rGet('/chats/:chatId/messages', { preHandler: auth }, async (req) => { const c = await ownedChat(req); return { items: await repository.listMessages(req.user.id, c.id) }; });

    // ================= MESSAGES =================
    const messageFromBody = (b, existing, now, chatId) => {
      const body = requireObject(b);
      const alternates = Array.isArray(body.alternates) ? body.alternates.map((a) => String(a).slice(0, 200000)).slice(0, 50) : [];
      const selected = Math.min(Math.max(Number(body.selectedAlternateIndex) || 0, 0), Math.max(alternates.length - 1, 0));
      return {
        id: existing?.id ?? newId(), chatId: chatId ?? existing?.chatId, role: ['USER', 'CHARACTER', 'SYSTEM_NOTE'].includes(body.role) ? body.role : 'USER',
        characterId: isUuid(body.characterId) ? body.characterId : null, sortIndex: Number.isFinite(Number(body.sortIndex)) ? Number(body.sortIndex) : 0,
        alternates: alternates.length ? alternates : [''], selectedAlternateIndex: selected, alternateMeta: Array.isArray(body.alternateMeta) ? body.alternateMeta.slice(0, 50) : [],
        deleted: !!body.deleted, createdAt: existing?.createdAt ?? now, updatedAt: Number(body.updatedAt) || now,
      };
    };
    rPost('/chats/:chatId/messages', { preHandler: auth }, async (req, reply) => { const c = await ownedChat(req); const m = await repository.upsertMessage(req.user.id, messageFromBody(req.body, null, nowMs(), c.id)); return reply.code(201).send(m); });
    rGet('/messages/:id', { preHandler: auth }, async (req) => { const m = await repository.getMessage(req.params.id, req.user.id); if (!m || m.deleted) throw notFound('Message not found.'); return m; });
    rPut('/messages/:id', { preHandler: auth }, async (req) => { const existing = await repository.getMessage(req.params.id, req.user.id); if (!existing || existing.deleted) throw notFound('Message not found.'); return repository.upsertMessage(req.user.id, messageFromBody(req.body, existing, nowMs(), existing.chatId)); });
    rDelete('/messages/:id', { preHandler: auth }, async (req, reply) => { const m = await repository.getMessage(req.params.id, req.user.id); if (!m) throw notFound('Message not found.'); const now = nowMs(); await repository.softDeleteMessage(m.id, req.user.id, now); await repository.addTombstone(req.user.id, 'messages', m.id, now); return reply.code(204).send(); });

    // ================= PINNED MEMORIES =================
    const pinnedFromBody = (b, existing, now, chatId) => {
      const body = requireObject(b);
      return { id: existing?.id ?? newId(), chatId: chatId ?? existing?.chatId, text: requireString(body.text ?? '', 'text', { max: 2000 }), sourceMessageId: isUuid(body.sourceMessageId) ? body.sourceMessageId : null, deleted: !!body.deleted, createdAt: existing?.createdAt ?? now, updatedAt: Number(body.updatedAt) || now };
    };
    rGet('/chats/:chatId/pinned', { preHandler: auth }, async (req) => { const c = await ownedChat(req); return { items: await repository.listPinned(req.user.id, c.id) }; });
    rPost('/chats/:chatId/pinned', { preHandler: auth }, async (req, reply) => { const c = await ownedChat(req); const p = await repository.upsertPinned(req.user.id, pinnedFromBody(req.body, null, nowMs(), c.id)); return reply.code(201).send(p); });
    rPut('/pinned/:id', { preHandler: auth }, async (req) => { const existing = (await repository.listPinned(req.user.id)).find((p) => p.id === req.params.id); if (!existing) throw notFound('Pinned memory not found.'); return repository.upsertPinned(req.user.id, pinnedFromBody(req.body, existing, nowMs(), existing.chatId)); });
    rDelete('/pinned/:id', { preHandler: auth }, async (req, reply) => { const now = nowMs(); await repository.softDeletePinned(req.params.id, req.user.id, now); await repository.addTombstone(req.user.id, 'pinnedMemories', req.params.id, now); return reply.code(204).send(); });

    // ================= SUMMARY + SCENARIO STATE =================
    rGet('/chats/:chatId/summary', { preHandler: auth }, async (req) => { const c = await ownedChat(req); return (await repository.listSummaries(req.user.id)).find((s) => s.chatId === c.id) ?? { chatId: c.id, summaryText: '', summarizedUpToMessageId: null }; });
    rPut('/chats/:chatId/summary', { preHandler: auth }, async (req) => { const c = await ownedChat(req); const b = requireObject(req.body); const now = nowMs(); return repository.upsertSummary(req.user.id, { chatId: c.id, summaryText: optString(b.summaryText, 'summaryText', { max: 50000 }), summarizedUpToMessageId: isUuid(b.summarizedUpToMessageId) ? b.summarizedUpToMessageId : null, deleted: !!b.deleted, createdAt: now, updatedAt: now }); });
    rGet('/chats/:chatId/scenario-state', { preHandler: auth }, async (req) => { const c = await ownedChat(req); return (await repository.getScenarioStateByChat(c.id, req.user.id)) ?? { chatId: c.id, scenarioId: null, progress: [] }; });
    rPut('/chats/:chatId/scenario-state', { preHandler: auth }, async (req) => { const c = await ownedChat(req); const b = requireObject(req.body); const now = nowMs(); const existing = await repository.getScenarioStateByChat(c.id, req.user.id); return repository.upsertScenarioState(req.user.id, { id: existing?.id ?? newId(), chatId: c.id, scenarioId: requireString(b.scenarioId ?? '', 'scenarioId', { max: 36 }), progress: Array.isArray(b.progress) ? b.progress : [], judgeCounter: Number(b.judgeCounter) || 0, deleted: false, createdAt: existing?.createdAt ?? now, updatedAt: now }); });
    rDelete('/chats/:chatId/scenario-state', { preHandler: auth }, async (req, reply) => { const c = await ownedChat(req); const st = await repository.getScenarioStateByChat(c.id, req.user.id); if (st) await repository.softDeleteScenarioState(st.id, req.user.id, nowMs()); return reply.code(204).send(); });

    // ================= SYNC =================
    rGet('/sync/pull', { preHandler: auth }, async (req) => repository.syncPull(req.user.id, parseSince(req.query?.since)), { schema: { tags: ['sync'], summary: 'Incremental pull of everything changed since a timestamp' } });
    rPost('/sync/push', { preHandler: auth }, async (req) => {
      const body = requireObject(req.body);
      const allowed = ['characters', 'personas', 'scenarios', 'chats', 'messages', 'pinnedMemories', 'chatSummaries', 'chatScenarioStates', 'likes', 'appearance', 'tombstones'];
      const payload = {};
      for (const key of allowed) if (Array.isArray(body[key])) payload[key] = body[key].slice(0, 2000);
      return repository.syncPush(req.user.id, payload);
    }, { schema: { tags: ['sync'], summary: 'Push offline changes (last-write-wins by updatedAt; conflicts are reported)' } });

    // ================= ADMIN =================
    rPost('/admin/users/:id/disable', { preHandler: adminOnly }, async (req, reply) => {
      const u = await repository.getUserById(req.params.id);
      if (!u) throw notFound('User not found.');
      const disabled = req.body && typeof req.body.disabled === 'boolean' ? req.body.disabled : true;
      await repository.updateUser(u.id, { disabled, updatedAt: nowMs() });
      if (disabled) await repository.revokeAllRefreshTokens(u.id, nowMs());
      return reply.code(204).send();
    }, { schema: { tags: ['admin'], summary: 'Disable or re-enable a user' } });
    rDelete('/admin/characters/:id', { preHandler: staffOnly }, async (req, reply) => {
      const c = await repository.getCharacter(req.params.id);
      if (!c) throw notFound('Character not found.');
      // Moderators may remove public characters from the directory; administrators may remove any character.
      if (!req.user.isAdmin && c.visibility !== 'public') throw forbidden('Moderators can only remove public characters.');
      const now = nowMs();
      await repository.softDeleteCharacter(c.id, now);
      if (c.ownerId) await repository.addTombstone(c.ownerId, 'characters', c.id, now);
      return reply.code(204).send();
    }, { schema: { tags: ['admin'], summary: 'Delete a character (administrators: any; moderators: public characters)' } });
    rDelete('/admin/comments/:id', { preHandler: staffOnly }, async (req, reply) => {
      const c = await repository.getComment(req.params.id);
      if (!c || c.deleted) throw notFound('Comment not found.');
      await repository.softDeleteComment(c.id, nowMs());
      return reply.code(204).send();
    }, { schema: { tags: ['admin'], summary: 'Delete any comment (administrators and moderators)' } });
    // ================= AI PROXY (web client) =================
    // The browser sends the user's own provider settings + key with every call. The key is used only for that
    // request (forwarded to the provider), never stored or logged by the server.
    rPost('/ai/chat', { preHandler: auth }, async (req, reply) => {
      const parsed = parseChatRequest(req.body);
      reply.hijack();
      const res = reply.raw;
      res.writeHead(200, {
        'Content-Type': 'text/event-stream; charset=utf-8',
        'Cache-Control': 'no-cache, no-transform',
        Connection: 'keep-alive',
        'X-Accel-Buffering': 'no',
      });
      const controller = new AbortController();
      const onClose = () => { if (!res.writableEnded) controller.abort(); };
      res.on('close', onClose);
      const send = (ev) => { if (!res.writableEnded) res.write(`data: ${JSON.stringify(ev)}\n\n`); };
      try {
        for await (const ev of streamChatEvents(parsed, controller.signal)) send(ev);
      } catch (e) {
        if (!(e instanceof HttpError)) req.log.error(e);
        send({
          type: 'error', kind: e instanceof HttpError ? e.code : 'server',
          status: e instanceof HttpError ? e.status : 500,
          message: e instanceof HttpError ? e.message : 'Something went wrong on the server.',
        });
      } finally {
        res.off('close', onClose);
        if (!res.writableEnded) res.end();
      }
    }, { schema: { tags: ['ai'], summary: 'Stream a chat completion from the user\'s AI provider as server-sent events (web client)' } });
    rPost('/ai/models', { preHandler: auth }, async (req) => ({ items: await fetchModels(req.body) }),
      { schema: { tags: ['ai'], summary: 'List models available from the user\'s AI provider' } });
  };

  await api(app);

  if (serveWeb) {
    if (webBase) app.get(webBase, (req, reply) => reply.redirect(`${webBase}/`));
    app.get(`${prefix}/web`, (req, reply) => reply.redirect(`${prefix}/web/`));
  }

  return app;
}
