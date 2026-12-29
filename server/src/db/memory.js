// In-memory repository: development mode and dependency-free tests. Implements the same contract as mysql.js.

const clone = (v) => (v === undefined ? undefined : structuredClone(v));
const TYPE_ORDER = ['characters', 'personas', 'scenarios', 'chats', 'messages', 'pinnedMemories', 'chatSummaries', 'chatScenarioStates', 'likes', 'appearance'];

export class MemoryRepository {
  constructor({ now = () => Date.now() } = {}) {
    this.now = now;
    this.users = new Map();
    this.refreshTokens = new Map(); // hash -> row
    this.characters = new Map();
    this.characterTags = new Map(); // characterId -> Set(tag)
    this.likes = new Map(); // `${userId}:${characterId}` -> row
    this.comments = new Map();
    this.follows = new Map(); // `${follower}:${followee}` -> row
    this.personas = new Map();
    this.scenarios = new Map();
    this.chats = new Map();
    this.messages = new Map();
    this.pinned = new Map();
    this.summaries = new Map(); // chatId -> row
    this.scenarioStates = new Map();
    this.appearance = new Map(); // ownerId -> row
    this.tombstones = new Map(); // `${ownerId}:${type}:${id}` -> row
    // social (0.12.0): friends + shared group chats
    this.friendRequests = new Map(); // id -> row
    this.friendships = new Map(); // `${lowUserId}:${highUserId}` -> row
    this.groups = new Map(); // id -> row
    this.groupMembers = new Map(); // `${groupId}:${userId}` -> row
    this.groupCharacters = new Map(); // `${groupId}:${characterId}` -> row
    this.groupInvites = new Map(); // id -> row
    this.groupMessages = new Map(); // id -> row
    this.groupMessageSeq = 0;
  }

  // ---------- users ----------
  async countUsers() { return this.users.size; }
  async createUser(u) { const row = { deleted: false, isAdmin: false, disabled: false, email: null, ...u }; this.users.set(row.id, row); return clone(row); }
  async getUserById(id) { const u = this.users.get(id); return u && !u.deleted ? clone(u) : null; }
  async getUserByUsername(username) { return clone([...this.users.values()].find((u) => !u.deleted && u.username.toLowerCase() === username.toLowerCase()) ?? null); }
  async getUserByEmail(email) { if (!email) return null; return clone([...this.users.values()].find((u) => !u.deleted && u.email && u.email.toLowerCase() === email.toLowerCase()) ?? null); }
  async updateUser(id, patch) {
    const u = this.users.get(id); if (!u) return null;
    Object.assign(u, patch, { updatedAt: patch.updatedAt ?? this.now() });
    if ('isAdmin' in patch) u.isAdmin = !!patch.isAdmin;
    if ('disabled' in patch) u.disabled = !!patch.disabled;
    return clone(u);
  }
  async deleteUser(id) {
    const ownedChats = new Set([...this.chats.values()].filter((c) => c.ownerId === id).map((c) => c.id));
    for (const [k, m] of this.messages) if (m.ownerId === id || ownedChats.has(m.chatId)) this.messages.delete(k);
    for (const map of [this.chats, this.personas, this.scenarios, this.pinned, this.summaries, this.scenarioStates, this.appearance]) {
      for (const [k, row] of map) if (row.ownerId === id) map.delete(k);
    }
    for (const [k, c] of this.characters) if (c.ownerId === id) this.characters.delete(k);
    for (const [k, l] of this.likes) if (l.userId === id) this.likes.delete(k);
    for (const [k, c] of this.comments) if (c.userId === id) this.comments.delete(k);
    for (const [k, f] of this.follows) if (f.followerId === id || f.followeeId === id) this.follows.delete(k);
    for (const [k, t] of this.refreshTokens) if (t.userId === id) this.refreshTokens.delete(k);
    for (const [k, t] of this.tombstones) if (t.ownerId === id) this.tombstones.delete(k);
    for (const [k, r] of this.friendRequests) if (r.fromUserId === id || r.toUserId === id) this.friendRequests.delete(k);
    for (const [k, f] of this.friendships) if (f.userIdA === id || f.userIdB === id) this.friendships.delete(k);
    for (const [k, m] of this.groupMembers) if (m.userId === id) this.groupMembers.delete(k);
    for (const [k, i] of this.groupInvites) if (i.inviterId === id || i.inviteeId === id) this.groupInvites.delete(k);
    for (const g of this.groups.values()) if (g.ownerId === id) { g.deleted = true; g.updatedAt = this.now(); }
    this.users.delete(id);
  }

  async saveRefreshToken(row) { this.refreshTokens.set(row.tokenHash, { revoked: false, replacedBy: null, ...row }); }
  async getRefreshTokenByHash(hash) { return clone(this.refreshTokens.get(hash) ?? null); }
  async revokeRefreshToken(id, replacedBy, now) {
    for (const t of this.refreshTokens.values()) if (t.id === id) { t.revoked = true; t.replacedBy = replacedBy ?? null; t.updatedAt = now; }
  }
  async revokeAllRefreshTokens(userId, now) { for (const t of this.refreshTokens.values()) if (t.userId === userId) { t.revoked = true; t.updatedAt = now; } }

  // ---------- characters ----------
  async createCharacter(row) {
    const r = { likesCount: 0, commentsCount: 0, deleted: false, avatarUrl: null, remixOfId: null, creatorId: null, creatorName: '', ...row };
    r.tags = this._setTags(r.id, r.tags ?? []); this.characters.set(r.id, r); return clone(r);
  }
  async updateCharacter(id, row) {
    const cur = this.characters.get(id); if (!cur) return null;
    const next = { ...cur, ...row, likesCount: cur.likesCount, commentsCount: cur.commentsCount };
    next.tags = this._setTags(id, next.tags ?? []); this.characters.set(id, next); return clone(next);
  }
  _setTags(characterId, tags) { this.characterTags.set(characterId, new Set((tags ?? []).map((t) => String(t).trim().toLowerCase().slice(0, 60)).filter(Boolean))); return [...this.characterTags.get(characterId)]; }
  async getCharacter(id) { return clone(this.characters.get(id) ?? null); }
  async softDeleteCharacter(id, now) { const c = this.characters.get(id); if (c) { c.deleted = true; c.updatedAt = now; } }
  async listOwnerCharacters(ownerId, { includeDeleted = false } = {}) {
    return clone([...this.characters.values()].filter((c) => c.ownerId === ownerId && (includeDeleted || !c.deleted)));
  }
  async countPublicCharactersByOwner(ownerId) { return [...this.characters.values()].filter((c) => c.ownerId === ownerId && !c.deleted && c.visibility === 'public').length; }

  _publicRows() { return [...this.characters.values()].filter((c) => !c.deleted && c.visibility === 'public'); }
  async searchPublicCharacters({ q = '', category = '', tag = '', sort = 'new', limit = 20, offset = 0, viewerId = null } = {}) {
    let rows = this._publicRows();
    // A published character is never shown in its own author's discovery views (the author keeps using the local copy).
    if (viewerId) rows = rows.filter((c) => c.ownerId !== viewerId);
    const needle = q.trim().toLowerCase();
    if (needle) rows = rows.filter((c) => [c.name, c.tagline, c.description, c.personality, (c.tags ?? []).join(' ')].some((f) => String(f ?? '').toLowerCase().includes(needle)));
    if (category) rows = rows.filter((c) => c.category.toLowerCase() === category.toLowerCase());
    if (tag) rows = rows.filter((c) => (c.tags ?? []).some((t) => t.toLowerCase() === tag.toLowerCase()));
    rows = this._sortRows(rows, sort, viewerId);
    return { items: clone(rows.slice(offset, offset + limit)).map((c) => ({ ...c, username: this.users.get(c.userId)?.username ?? c.username ?? '' })), total: rows.length };
  }
  _sortRows(rows, sort, viewerId) {
    const arr = [...rows];
    if (sort === 'trending') arr.sort((a, b) => (b.likesCount * 3 + b.commentsCount * 2 + recentBoost(b.updatedAt)) - (a.likesCount * 3 + a.commentsCount * 2 + recentBoost(a.updatedAt)));
    else if (sort === 'featured') arr.sort((a, b) => (b.likesCount * 4 + b.commentsCount * 3 + recentBoost(b.createdAt)) - (a.likesCount * 4 + a.commentsCount * 3 + recentBoost(a.createdAt)));
    else if (sort === 'recommended') {
      const likedCategories = new Set([...this.likes.values()].filter((l) => l.userId === viewerId && !l.deleted).map((l) => this.characters.get(l.characterId)?.category).filter(Boolean));
      arr.sort((a, b) => (Number(likedCategories.has(b.category)) - Number(likedCategories.has(a.category))) || (b.likesCount - a.likesCount) || (b.createdAt - a.createdAt));
    } else arr.sort((a, b) => b.createdAt - a.createdAt);
    return arr;
  }
  async listTags(limit = 50) {
    const counts = new Map();
    for (const c of this._publicRows()) for (const t of c.tags ?? []) counts.set(t, (counts.get(t) ?? 0) + 1);
    return [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, limit).map(([name, count]) => ({ name, count }));
  }
  async listCategories(limit = 50) {
    const counts = new Map();
    for (const c of this._publicRows()) if (c.category) counts.set(c.category, (counts.get(c.category) ?? 0) + 1);
    return [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, limit).map(([name, count]) => ({ name, count }));
  }
  async likeCharacter(userId, characterId, now) {
    const key = `${userId}:${characterId}`; const cur = this.likes.get(key);
    this.likes.set(key, { userId, characterId, createdAt: cur?.createdAt ?? now, updatedAt: now, deleted: false });
    const c = this.characters.get(characterId); if (c) c.likesCount = this._likeCount(characterId);
    return c?.likesCount ?? 0;
  }
  async unlikeCharacter(userId, characterId, now) {
    const key = `${userId}:${characterId}`; const cur = this.likes.get(key);
    if (cur) { cur.deleted = true; cur.updatedAt = now; }
    const c = this.characters.get(characterId); if (c) c.likesCount = this._likeCount(characterId);
    return c?.likesCount ?? 0;
  }
  _likeCount(characterId) { return [...this.likes.values()].filter((l) => l.characterId === characterId && !l.deleted).length; }
  async isLiked(userId, characterId) { const l = this.likes.get(`${userId}:${characterId}`); return !!(l && !l.deleted); }
  async listLikesByUser(userId, since = 0) { return clone([...this.likes.values()].filter((l) => l.userId === userId && l.updatedAt > since)); }

  async addComment(row) {
    const r = { deleted: false, ...row, username: this.users.get(row.userId)?.username ?? '' }; this.comments.set(r.id, r);
    const c = this.characters.get(r.characterId); if (c) c.commentsCount = this._commentCount(r.characterId);
    return clone(r);
  }
  _commentCount(characterId) { return [...this.comments.values()].filter((c) => c.characterId === characterId && !c.deleted).length; }
  async getComment(id) {
    const c = this.comments.get(id); if (!c) return null;
    return clone({ ...c, username: this.users.get(c.userId)?.username ?? c.username ?? '' });
  }
  async listComments(characterId, limit = 20, offset = 0) {
    const rows = [...this.comments.values()].filter((c) => c.characterId === characterId && !c.deleted).sort((a, b) => b.createdAt - a.createdAt);
    return { items: clone(rows.slice(offset, offset + limit)).map((c) => ({ ...c, username: this.users.get(c.userId)?.username ?? c.username ?? '' })), total: rows.length };
  }
  async softDeleteComment(id, now) {
    const c = this.comments.get(id); if (!c) return null;
    c.deleted = true; c.updatedAt = now;
    const ch = this.characters.get(c.characterId); if (ch) ch.commentsCount = this._commentCount(c.characterId);
    return clone(c);
  }
  async similarCharacters(id, limit = 10, viewerId = null) {
    const base = this.characters.get(id); if (!base) return [];
    const tags = new Set(base.tags ?? []);
    return clone(this._publicRows().filter((c) => c.id !== id && !(viewerId && c.ownerId === viewerId))
      .map((c) => ({ c, score: (c.category && c.category === base.category ? 2 : 0) + (c.tags ?? []).filter((t) => tags.has(t)).length }))
      .filter((x) => x.score > 0).sort((a, b) => b.score - a.score || b.c.likesCount - a.c.likesCount).slice(0, limit).map((x) => x.c));
  }

  // ---------- follows ----------
  async follow(followerId, followeeId, now) {
    const key = `${followerId}:${followeeId}`; const cur = this.follows.get(key);
    this.follows.set(key, { followerId, followeeId, createdAt: cur?.createdAt ?? now, updatedAt: now, deleted: false });
  }
  async unfollow(followerId, followeeId, now) { const f = this.follows.get(`${followerId}:${followeeId}`); if (f) { f.deleted = true; f.updatedAt = now; } }
  async isFollowing(followerId, followeeId) { const f = this.follows.get(`${followerId}:${followeeId}`); return !!(f && !f.deleted); }
  async followerCount(userId) { return [...this.follows.values()].filter((f) => f.followeeId === userId && !f.deleted).length; }
  async followingCount(userId) { return [...this.follows.values()].filter((f) => f.followerId === userId && !f.deleted).length; }
  async listFollowingIds(userId) { return [...this.follows.values()].filter((f) => f.followerId === userId && !f.deleted).map((f) => f.followeeId); }

  async addTombstone(ownerId, entityType, entityId, now) {
    this.tombstones.set(`${ownerId}:${entityType}:${entityId}`, { ownerId, entityType, entityId, createdAt: now, updatedAt: now });
  }
  async listTombstones(ownerId, since = 0) {
    return clone([...this.tombstones.values()].filter((t) => t.ownerId === ownerId && t.updatedAt > since));
  }

  // ---------- user data (owned rows) ----------
  _list(map, ownerId, since) { return clone([...map.values()].filter((r) => r.ownerId === ownerId && (since ? r.updatedAt > since : !r.deleted))); }
  _get(map, id, ownerId) { const r = map.get(id); return r && (ownerId === undefined || r.ownerId === ownerId) ? clone(r) : null; }
  _soft(map, id, ownerId, now) { const r = map.get(id); if (!r || r.ownerId !== ownerId) return null; r.deleted = true; r.updatedAt = now; return clone(r); }

  async listPersonas(ownerId, since = 0) { return this._list(this.personas, ownerId, since); }
  async getPersona(id, ownerId) { return this._get(this.personas, id, ownerId); }
  async upsertPersona(ownerId, row) { const cur = this.personas.get(row.id); const r = { ...(cur ?? {}), ...row, ownerId, createdAt: cur?.createdAt ?? row.createdAt, deleted: !!row.deleted }; this.personas.set(r.id, r); return clone(r); }
  async softDeletePersona(id, ownerId, now) { return this._soft(this.personas, id, ownerId, now); }

  async listScenarios(ownerId, since = 0) { return this._list(this.scenarios, ownerId, since); }
  async getScenario(id, ownerId) { return this._get(this.scenarios, id, ownerId); }
  async upsertScenario(ownerId, row) { const cur = this.scenarios.get(row.id); const r = { ...(cur ?? {}), ...row, ownerId, createdAt: cur?.createdAt ?? row.createdAt }; this.scenarios.set(r.id, r); return clone(r); }
  async softDeleteScenario(id, ownerId, now) { return this._soft(this.scenarios, id, ownerId, now); }

  async listChats(ownerId, since = 0) { return this._list(this.chats, ownerId, since); }
  async getChat(id, ownerId) { return this._get(this.chats, id, ownerId); }
  async upsertChat(ownerId, row) { const cur = this.chats.get(row.id); const r = { ...(cur ?? {}), ...row, ownerId, createdAt: cur?.createdAt ?? row.createdAt }; this.chats.set(r.id, r); return clone(r); }
  async softDeleteChat(id, ownerId, now) { return this._soft(this.chats, id, ownerId, now); }

  async listMessages(ownerId, chatId = null, since = 0) { return clone([...this.messages.values()].filter((m) => m.ownerId === ownerId && (!chatId || m.chatId === chatId) && (since ? m.updatedAt > since : !m.deleted)).sort((a, b) => a.sortIndex - b.sortIndex)); }
  async getMessage(id, ownerId) { return this._get(this.messages, id, ownerId); }
  async upsertMessage(ownerId, row) { const cur = this.messages.get(row.id); const r = { ...(cur ?? {}), ...row, ownerId, createdAt: cur?.createdAt ?? row.createdAt }; this.messages.set(r.id, r); return clone(r); }
  async softDeleteMessage(id, ownerId, now) { return this._soft(this.messages, id, ownerId, now); }

  async listPinned(ownerId, chatId = null, since = 0) { return clone([...this.pinned.values()].filter((p) => p.ownerId === ownerId && (!chatId || p.chatId === chatId) && (since ? p.updatedAt > since : !p.deleted)).sort((a, b) => a.createdAt - b.createdAt)); }
  async upsertPinned(ownerId, row) { const cur = this.pinned.get(row.id); const r = { ...(cur ?? {}), ...row, ownerId, createdAt: cur?.createdAt ?? row.createdAt }; this.pinned.set(r.id, r); return clone(r); }
  async softDeletePinned(id, ownerId, now) { return this._soft(this.pinned, id, ownerId, now); }

  async listSummaries(ownerId, since = 0) { return clone([...this.summaries.values()].filter((s) => s.ownerId === ownerId && (since ? s.updatedAt > since : !s.deleted))); }
  async upsertSummary(ownerId, row) { const cur = this.summaries.get(row.chatId); const r = { ...(cur ?? {}), ...row, ownerId, createdAt: cur?.createdAt ?? row.createdAt, id: row.chatId }; this.summaries.set(row.chatId, r); return clone(r); }
  async softDeleteSummary(chatId, ownerId, now) { return this._soft(this.summaries, chatId, ownerId, now); }

  async listScenarioStates(ownerId, since = 0) { return this._list(this.scenarioStates, ownerId, since); }
  async getScenarioStateByChat(chatId, ownerId) { const s = [...this.scenarioStates.values()].find((x) => x.chatId === chatId && x.ownerId === ownerId && !x.deleted); return clone(s ?? null); }
  async upsertScenarioState(ownerId, row) { const cur = this.scenarioStates.get(row.id); const r = { ...(cur ?? {}), ...row, ownerId, createdAt: cur?.createdAt ?? row.createdAt }; this.scenarioStates.set(r.id, r); return clone(r); }
  async softDeleteScenarioState(id, ownerId, now) { return this._soft(this.scenarioStates, id, ownerId, now); }

  async getAppearance(ownerId) { const a = this.appearance.get(ownerId); return a ? clone(a) : null; }
  async setAppearance(ownerId, row) { const cur = this.appearance.get(ownerId); const r = { ...row, id: 'appearance', ownerId, createdAt: cur?.createdAt ?? row.createdAt }; this.appearance.set(ownerId, r); return clone(r); }

  // ---------- sync ----------
  async syncPull(ownerId, since = 0) {
    const after = (r) => r.updatedAt > since;
    return {
      serverTime: this.now(),
      characters: clone([...this.characters.values()].filter((c) => c.ownerId === ownerId && after(c))),
      personas: await this.listPersonas(ownerId, since || 1),
      scenarios: await this.listScenarios(ownerId, since || 1),
      chats: await this.listChats(ownerId, since || 1),
      messages: await this.listMessages(ownerId, null, since || 1),
      pinnedMemories: await this.listPinned(ownerId, null, since || 1),
      chatSummaries: await this.listSummaries(ownerId, since || 1),
      chatScenarioStates: await this.listScenarioStates(ownerId, since || 1),
      likes: (await this.listLikesByUser(ownerId, since)).map((l) => ({ characterId: l.characterId, deleted: l.deleted, createdAt: l.createdAt, updatedAt: l.updatedAt })),
      appearance: (() => { const a = this.appearance.get(ownerId); return a && after(a) ? [clone(a)] : []; })(),
      tombstones: await this.listTombstones(ownerId, since),
    };
  }

  /**
   * Last-write-wins push: an incoming row replaces the stored row when incoming.updatedAt >= stored.updatedAt.
   * Older incoming rows are reported as conflicts together with the server's current row (the server keeps its version).
   */
  async syncPush(ownerId, payload) {
    const now = this.now();
    const applied = {}; const conflicts = {}; const rejected = {};
    if (Array.isArray(payload.tombstones) && payload.tombstones.length) {
      applied.tombstones = [];
      for (const raw of payload.tombstones.slice(0, 2000)) {
        try {
          if (!raw || !raw.entityType || !raw.entityId) throw new Error('entityType and entityId are required');
          const at = Number.isFinite(Number(raw.updatedAt)) && Number(raw.updatedAt) > 0 ? Number(raw.updatedAt) : now;
          await this.addTombstone(ownerId, String(raw.entityType).slice(0, 32), String(raw.entityId), at);
          applied.tombstones.push(raw.entityId);
        } catch (e) { (rejected.tombstones ??= []).push({ id: raw?.entityId ?? null, reason: e.message }); }
      }
    }
    for (const type of TYPE_ORDER) {
      const rows = payload[type];
      if (!Array.isArray(rows) || rows.length === 0) continue;
      applied[type] = []; conflicts[type] = []; rejected[type] = [];
      for (const raw of rows) {
        try {
          const row = this._normalizePush(type, ownerId, raw, now);
          const outcome = await this._pushOne(type, ownerId, row, now);
          if (outcome === 'applied') applied[type].push(row.id ?? row.chatId); else conflicts[type].push({ id: row.id ?? row.chatId, server: outcome });
        } catch (e) {
          rejected[type].push({ id: raw?.id ?? raw?.chatId ?? null, reason: e.message });
        }
      }
    }
    return { serverTime: this.now(), applied, conflicts, rejected };
  }

  _normalizePush(type, ownerId, raw, now) {
    if (!raw || typeof raw !== 'object') throw new Error('row must be an object');
    const r = { ...raw };
    r.createdAt = Number.isFinite(Number(r.createdAt)) ? Number(r.createdAt) : now;
    r.updatedAt = Number.isFinite(Number(r.updatedAt)) ? Number(r.updatedAt) : now;
    r.deleted = !!r.deleted;
    if (type === 'appearance') { r.id = 'appearance'; r.ownerId = ownerId; return r; }
    if (type === 'chatSummaries') { r.chatId = r.chatId ?? r.id; if (!r.chatId) throw new Error('chatId is required'); r.id = r.chatId; return r; }
    if (!r.id) throw new Error('id is required');
    if (type === 'likes') {
      if (!r.characterId) throw new Error('characterId is required');
      r.id = r.characterId; this._pushLikeUser = undefined; return r;
    }
    return r;
  }

  async _pushOne(type, ownerId, row, now) {
    const lww = (stored) => (stored && stored.updatedAt > row.updatedAt ? stored : null);
    switch (type) {
      case 'characters': {
        const stored = this.characters.get(row.id);
        if (stored && stored.ownerId && stored.ownerId !== ownerId) return clone(stored); // never overwrite someone else's character
        const conflict = lww(stored); if (conflict) return clone(conflict);
        const cur = stored ?? {};
        const next = { ...cur, ...row, ownerId: cur.ownerId ?? ownerId, likesCount: cur.likesCount ?? 0, commentsCount: cur.commentsCount ?? 0, deleted: !!row.deleted };
        // Keep a published avatar when a sync push carries a card without avatarData.
        if (cur.card || row.card) next.card = { ...(cur.card ?? {}), ...(row.card ?? {}) };
        if (!next.card?.avatarData && cur.card?.avatarData) next.card = { ...next.card, avatarData: cur.card.avatarData };
        this.characters.set(next.id, next); this._setTags(next.id, next.tags ?? []); return 'applied';
      }
      case 'personas': { const s = this.personas.get(row.id); const c = lww(s); return c ? clone(c) : (await this.upsertPersona(ownerId, row), 'applied'); }
      case 'scenarios': { const s = this.scenarios.get(row.id); const c = lww(s); return c ? clone(c) : (await this.upsertScenario(ownerId, row), 'applied'); }
      case 'chats': { const s = this.chats.get(row.id); const c = lww(s); return c ? clone(c) : (await this.upsertChat(ownerId, row), 'applied'); }
      case 'messages': {
        const s = this.messages.get(row.id); const c = lww(s); if (c) return clone(c);
        if (!this.chats.has(row.chatId) || this.chats.get(row.chatId).ownerId !== ownerId) throw new Error('chat not found');
        await this.upsertMessage(ownerId, row); return 'applied';
      }
      case 'pinnedMemories': {
        const s = this.pinned.get(row.id); const c = lww(s); if (c) return clone(c);
        if (!this.chats.has(row.chatId) || this.chats.get(row.chatId).ownerId !== ownerId) throw new Error('chat not found');
        await this.upsertPinned(ownerId, row); return 'applied';
      }
      case 'chatSummaries': {
        const s = this.summaries.get(row.chatId); const c = s && s.updatedAt > row.updatedAt ? s : null; if (c) return clone(c);
        if (!this.chats.has(row.chatId) || this.chats.get(row.chatId).ownerId !== ownerId) throw new Error('chat not found');
        await this.upsertSummary(ownerId, row); return 'applied';
      }
      case 'chatScenarioStates': {
        const s = this.scenarioStates.get(row.id); const c = lww(s); if (c) return clone(c);
        if (!this.chats.has(row.chatId) || this.chats.get(row.chatId).ownerId !== ownerId) throw new Error('chat not found');
        await this.upsertScenarioState(ownerId, row); return 'applied';
      }
      case 'likes': {
        if (!this.characters.has(row.characterId)) throw new Error('character not found');
        const key = `${ownerId}:${row.characterId}`; const s = this.likes.get(key); const c = lww(s); if (c) return { ...c, id: c.characterId };
        await (row.deleted ? this.unlikeCharacter(ownerId, row.characterId, now) : this.likeCharacter(ownerId, row.characterId, now));
        const l = this.likes.get(key); l.updatedAt = row.updatedAt; return 'applied';
      }
      case 'appearance': {
        const s = this.appearance.get(ownerId); if (s && s.updatedAt > row.updatedAt) return clone(s);
        await this.setAppearance(ownerId, row); return 'applied';
      }
      default: throw new Error('unsupported type');
    }
  }

  // ---------- friends (mutual) ----------
  _friendKey(a, b) { return a < b ? `${a}:${b}` : `${b}:${a}`; }
  async searchUsers(viewerId, q, limit = 20) {
    const needle = String(q ?? '').trim().toLowerCase();
    if (needle.length < 2) return [];
    return clone([...this.users.values()].filter((u) => !u.deleted && !u.disabled && u.id !== viewerId && u.username.toLowerCase().includes(needle)).slice(0, limit));
  }
  async areFriends(a, b) { return this.friendships.has(this._friendKey(a, b)); }
  async createFriendship(a, b, now) {
    const [low, high] = a < b ? [a, b] : [b, a];
    if (!this.friendships.has(`${low}:${high}`)) this.friendships.set(`${low}:${high}`, { userIdA: low, userIdB: high, createdAt: now });
  }
  async deleteFriendship(a, b) { this.friendships.delete(this._friendKey(a, b)); }
  async listFriends(userId) {
    const out = [];
    for (const f of this.friendships.values()) {
      const other = f.userIdA === userId ? f.userIdB : f.userIdB === userId ? f.userIdA : null;
      const u = other ? this.users.get(other) : null;
      if (u && !u.deleted) out.push({ id: u.id, username: u.username, since: f.createdAt });
    }
    return out.sort((a, b) => b.since - a.since);
  }
  async getFriendRequestBetween(a, b) {
    return clone([...this.friendRequests.values()].find((r) => (r.fromUserId === a && r.toUserId === b) || (r.fromUserId === b && r.toUserId === a)) ?? null);
  }
  async getFriendRequest(id) { return clone(this.friendRequests.get(id) ?? null); }
  async createFriendRequest(row) { this.friendRequests.set(row.id, { status: 'PENDING', ...row }); return clone(this.friendRequests.get(row.id)); }
  async updateFriendRequest(id, patch) { const r = this.friendRequests.get(id); if (!r) return null; Object.assign(r, patch); return clone(r); }
  async deleteFriendRequest(id) { this.friendRequests.delete(id); }
  async listFriendRequests(userId) {
    const incoming = []; const outgoing = [];
    for (const r of this.friendRequests.values()) {
      if (r.status !== 'PENDING') continue;
      if (r.toUserId === userId) {
        const u = this.users.get(r.fromUserId);
        if (u && !u.deleted) incoming.push({ id: r.id, fromUserId: u.id, fromUsername: u.username, toUserId: userId, toUsername: this.users.get(userId)?.username ?? '', createdAt: r.createdAt });
      } else if (r.fromUserId === userId) {
        const u = this.users.get(r.toUserId);
        if (u && !u.deleted) outgoing.push({ id: r.id, fromUserId: userId, fromUsername: this.users.get(userId)?.username ?? '', toUserId: u.id, toUsername: u.username, createdAt: r.createdAt });
      }
    }
    return { incoming: incoming.sort((a, b) => b.createdAt - a.createdAt), outgoing: outgoing.sort((a, b) => b.createdAt - a.createdAt) };
  }

  // ---------- shared group chats ----------
  async createGroup({ id, name, ownerId, characters, now }) {
    this.groups.set(id, { id, name, ownerId, createdAt: now, updatedAt: now, deleted: false });
    this.groupMembers.set(`${id}:${ownerId}`, { groupId: id, userId: ownerId, role: 'owner', joinedAt: now, deleted: false });
    let pos = 0;
    for (const c of characters) {
      this.groupCharacters.set(`${id}:${c.id}`, { groupId: id, id: c.id, position: pos++, name: c.name, description: c.description ?? '', personality: c.personality ?? '', pronouns: c.pronouns ?? 'none', greeting: c.greeting ?? '', createdAt: now, updatedAt: now, deleted: false });
    }
    return this.getGroup(id);
  }
  async getGroupRow(id) { const g = this.groups.get(id); return g && !g.deleted ? clone(g) : null; }
  async getGroup(id) {
    const g = this.groups.get(id);
    if (!g || g.deleted) return null;
    const members = [...this.groupMembers.values()].filter((m) => m.groupId === id && !m.deleted)
      .map((m) => ({ id: m.userId, username: this.users.get(m.userId)?.username ?? '', role: m.role }));
    const characters = [...this.groupCharacters.values()].filter((c) => c.groupId === id && !c.deleted).sort((a, b) => a.position - b.position)
      .map((c) => ({ id: c.id, name: c.name, description: c.description, personality: c.personality, pronouns: c.pronouns, greeting: c.greeting }));
    return { ...clone(g), members, characters };
  }
  async isGroupMember(groupId, userId) { const m = this.groupMembers.get(`${groupId}:${userId}`); return !!(m && !m.deleted); }
  async groupRole(groupId, userId) { const m = this.groupMembers.get(`${groupId}:${userId}`); return m && !m.deleted ? m.role : null; }
  async listUserGroups(userId) {
    const out = [];
    for (const m of this.groupMembers.values()) {
      if (m.userId !== userId || m.deleted) continue;
      const g = await this.getGroup(m.groupId);
      if (g) out.push(g);
    }
    return out.sort((a, b) => b.updatedAt - a.updatedAt);
  }
  async addGroupMember(groupId, userId, now) {
    const k = `${groupId}:${userId}`; const cur = this.groupMembers.get(k);
    this.groupMembers.set(k, { groupId, userId, role: cur?.role ?? 'member', joinedAt: cur?.joinedAt ?? now, deleted: false });
    await this.touchGroup(groupId, now);
  }
  async removeGroupMember(groupId, userId, now) { const m = this.groupMembers.get(`${groupId}:${userId}`); if (m) m.deleted = true; await this.touchGroup(groupId, now); }
  async touchGroup(id, now) { const g = this.groups.get(id); if (g) g.updatedAt = now; }
  async renameGroup(id, name, now) { const g = this.groups.get(id); if (g) { g.name = name; g.updatedAt = now; } }
  async deleteGroup(id, now) { const g = this.groups.get(id); if (g) { g.deleted = true; g.updatedAt = now; } }
  async createGroupInvite(row) { this.groupInvites.set(row.id, { status: 'PENDING', ...row }); return clone(this.groupInvites.get(row.id)); }
  async getGroupInvite(id) { return clone(this.groupInvites.get(id) ?? null); }
  async getGroupInviteBetween(groupId, inviteeId) { return clone([...this.groupInvites.values()].find((i) => i.groupId === groupId && i.inviteeId === inviteeId) ?? null); }
  async updateGroupInvite(id, patch) { const i = this.groupInvites.get(id); if (!i) return null; Object.assign(i, patch); return clone(i); }
  async deleteGroupInvite(id) { this.groupInvites.delete(id); }
  async listIncomingGroupInvites(userId) {
    const out = [];
    for (const i of this.groupInvites.values()) {
      if (i.inviteeId !== userId || i.status !== 'PENDING') continue;
      const g = await this.getGroup(i.groupId);
      if (g && !(await this.isGroupMember(i.groupId, userId))) {
        out.push({ id: i.id, groupId: g.id, groupName: g.name, inviterName: this.users.get(i.inviterId)?.username ?? '', toUserId: userId, createdAt: i.createdAt, memberCount: g.members.length, characterNames: g.characters.map((c) => c.name) });
      }
    }
    return out.sort((a, b) => b.createdAt - a.createdAt);
  }
  async addGroupMessage(row) {
    const seq = ++this.groupMessageSeq;
    const m = { seq, deleted: false, ...row, senderName: row.senderName ?? this.users.get(row.senderId)?.username ?? '' };
    this.groupMessages.set(m.id, m);
    const g = this.groups.get(m.groupId);
    if (g) g.updatedAt = m.createdAt;
    return clone(m);
  }
  async getGroupMessage(id) { return clone(this.groupMessages.get(id) ?? null); }
  async listGroupMessages(groupId, sinceSeq = 0, limit = 500) {
    return clone([...this.groupMessages.values()].filter((m) => m.groupId === groupId && !m.deleted && m.seq > sinceSeq).sort((a, b) => a.seq - b.seq).slice(0, limit));
  }

  async close() { /* nothing to close */ }
}

function recentBoost(ts) {
  // gentle recency weight: up to 20 points for items updated within the last ~2 weeks
  const ageDays = Math.max(0, (Date.now() - (ts ?? 0)) / 86400000);
  return Math.max(0, 20 - ageDays * 1.4);
}
