// MySQL / MariaDB repository. All SQL uses parameterized queries; no user input is interpolated into SQL text.

import fs from 'node:fs';
import crypto from 'node:crypto';
import mysql from 'mysql2/promise';

const num = (v) => (v === null || v === undefined ? null : Number(v));
const bool = (v) => !!Number(v);
const jsonArg = (v) => (v === undefined || v === null ? null : JSON.stringify(v));
const jsonParse = (v, fallback) => {
  if (v === null || v === undefined) return fallback;
  if (typeof v === 'object') return v;
  try { return JSON.parse(v); } catch { return fallback; }
};
const TYPE_ORDER = ['characters', 'personas', 'scenarios', 'chats', 'messages', 'pinnedMemories', 'chatSummaries', 'chatScenarioStates', 'likes', 'appearance'];

export function createMysqlPool(dbCfg) {
  const ssl = dbCfg.requireSsl
    ? { rejectUnauthorized: !!dbCfg.rejectUnauthorized, ...(dbCfg.sslCaPath ? { ca: fs.readFileSync(dbCfg.sslCaPath, 'utf8') } : {}) }
    : undefined;
  return mysql.createPool({
    host: dbCfg.host, port: dbCfg.port, user: dbCfg.user, password: dbCfg.password, database: dbCfg.database, ssl,
    waitForConnections: true, connectionLimit: 10, queueLimit: 0, charset: 'utf8mb4', timezone: 'Z',
  });
}

function mapUser(r) {
  if (!r) return null;
  return { id: r.id, username: r.username, email: r.email ?? null, passwordHash: r.password_hash, isAdmin: bool(r.is_admin), disabled: bool(r.disabled), deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) };
}
function mapCharacter(r) {
  if (!r) return null;
  const card = jsonParse(r.card_json, null);
  const tags = Array.isArray(card?.tags) ? card.tags : [];
  return {
    id: r.id, ownerId: r.owner_id ?? null, name: r.name, tagline: r.tagline ?? '', description: r.description ?? '', personality: r.personality ?? '',
    scenarioText: r.scenario_text ?? '', greeting: r.greeting ?? '', exampleDialogue: r.example_dialogue ?? '', avatarUrl: r.avatar_url ?? null,
    pronouns: r.pronouns ?? 'none', category: r.category ?? '', language: r.language ?? 'en', visibility: r.visibility, tags, card,
    likesCount: num(r.likes_count) ?? 0, commentsCount: num(r.comments_count) ?? 0, remixOfId: r.remix_of_id ?? null,
    creatorId: r.creator_id ?? null, creatorName: r.creator_name ?? '', deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at),
  };
}
function mapPersona(r) { return r && { id: r.id, ownerId: r.owner_id, name: r.name, description: r.description ?? '', avatarUrl: r.avatar_url ?? null, isDefault: bool(r.is_default), deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) }; }
function mapChat(r, summary = null) {
  if (!r) return null;
  const s = summary ?? {};
  return {
    id: r.id, ownerId: r.owner_id, title: r.title ?? '', characterIds: jsonParse(r.character_ids, []), personaId: r.persona_id ?? null, scenarioId: r.scenario_id ?? null,
    providerConfigId: r.provider_config_id ?? null, model: r.model ?? null, generationOverrides: jsonParse(r.generation_overrides, null), wallpaperOverride: jsonParse(r.wallpaper_override, null),
    summaryText: s.summary_text ?? r.summary_text ?? '', summarizedUpToMessageId: s.summarized_up_to_message_id ?? r.summarized_up_to_message_id ?? null,
    deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: Math.max(num(r.updated_at) ?? 0, num(s.updated_at) ?? 0),
  };
}
function mapMessage(r) {
  return r && { id: r.id, chatId: r.chat_id, ownerId: r.owner_id, role: r.role, characterId: r.character_id ?? null, sortIndex: num(r.sort_index), alternates: jsonParse(r.alternates, []), selectedAlternateIndex: num(r.selected_alternate_index) ?? 0, alternateMeta: jsonParse(r.alternate_meta, []), deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) };
}
function mapPinned(r) { return r && { id: r.id, chatId: r.chat_id, ownerId: r.owner_id, text: r.text, sourceMessageId: r.source_message_id ?? null, deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) }; }
function mapSummary(r) { return r && { id: r.chat_id, chatId: r.chat_id, ownerId: r.owner_id, summaryText: r.summary_text ?? '', summarizedUpToMessageId: r.summarized_up_to_message_id ?? null, deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) }; }
function mapState(r) { return r && { id: r.id, chatId: r.chat_id, ownerId: r.owner_id, scenarioId: r.scenario_id, progress: jsonParse(r.progress, []), judgeCounter: num(r.judge_counter) ?? 0, deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) }; }
function mapAppearance(r) { return r && { id: 'appearance', ownerId: r.user_id, appearance: jsonParse(r.appearance, null), deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) }; }
function mapMilestone(m) { return { id: m.id, title: m.title ?? '', whatMustHappen: m.what_must_happen ?? '', notes: m.notes ?? '', pacingMinMessages: m.pacing_min === null || m.pacing_min === undefined ? null : num(m.pacing_min), pacingMaxMessages: m.pacing_max === null || m.pacing_max === undefined ? null : num(m.pacing_max), createdAt: num(m.created_at), updatedAt: num(m.updated_at) }; }
function mapScenario(r, milestones) {
  return r && { id: r.id, ownerId: r.owner_id, title: r.title, description: r.description ?? '', characterId: r.character_id ?? null, orderMode: r.order_mode ?? 'STRICT', milestones: milestones.map(mapMilestone), deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) };
}

export class MySqlRepository {
  constructor(pool) { this.pool = pool; }

  async q(sql, params = []) { const [rows] = await this.pool.query(sql, params); return rows; }
  async one(sql, params = []) { const rows = await this.q(sql, params); return rows[0] ?? null; }
  async exec(sql, params = []) { return this.pool.query(sql, params); }
  // ---------- friends (mutual) ----------
  async searchUsers(viewerId, q, limit = 20) {
    const needle = String(q ?? '').trim();
    if (needle.length < 2) return [];
    const rows = await this.q('SELECT id, username, created_at FROM users WHERE deleted = 0 AND disabled = 0 AND id <> ? AND username LIKE ? ORDER BY username ASC LIMIT ?', [viewerId, `%${needle.replace(/[%_]/g, '')}%`, limit]);
    return rows.map((r) => ({ id: r.id, username: r.username, createdAt: num(r.created_at) }));
  }
  _friendPair(a, b) { return a < b ? [a, b] : [b, a]; }
  async areFriends(a, b) { const [low, high] = this._friendPair(a, b); return !!(await this.one('SELECT 1 AS x FROM friendships WHERE user_low = ? AND user_high = ?', [low, high])); }
  async createFriendship(a, b, now) { const [low, high] = this._friendPair(a, b); await this.exec('INSERT IGNORE INTO friendships (user_low, user_high, created_at) VALUES (?,?,?)', [low, high, now]); }
  async deleteFriendship(a, b) { const [low, high] = this._friendPair(a, b); await this.exec('DELETE FROM friendships WHERE user_low = ? AND user_high = ?', [low, high]); }
  async listFriends(userId) {
    const rows = await this.q('SELECT u.id AS id, u.username AS username, f.created_at AS since FROM friendships f JOIN users u ON u.id = IF(f.user_low = ?, f.user_high, f.user_low) WHERE (f.user_low = ? OR f.user_high = ?) AND u.deleted = 0 ORDER BY f.created_at DESC', [userId, userId, userId]);
    return rows.map((r) => ({ id: r.id, username: r.username, since: num(r.since) }));
  }
  _mapFriendRequest(r) { return { id: r.id, fromUserId: r.from_user_id, toUserId: r.to_user_id, status: r.status, createdAt: num(r.created_at), updatedAt: num(r.updated_at) }; }
  async getFriendRequest(id) { const r = await this.one('SELECT * FROM friend_requests WHERE id = ?', [id]); return r ? this._mapFriendRequest(r) : null; }
  async getFriendRequestBetween(a, b) { const r = await this.one('SELECT * FROM friend_requests WHERE (from_user_id = ? AND to_user_id = ?) OR (from_user_id = ? AND to_user_id = ?) LIMIT 1', [a, b, b, a]); return r ? this._mapFriendRequest(r) : null; }
  async createFriendRequest(row) { await this.exec('INSERT INTO friend_requests (id, from_user_id, to_user_id, status, created_at, updated_at) VALUES (?,?,?,?,?,?)', [row.id, row.fromUserId, row.toUserId, 'PENDING', row.createdAt, row.updatedAt ?? row.createdAt]); return this.getFriendRequest(row.id); }
  async updateFriendRequest(id, patch) {
    const sets = []; const params = [];
    if ('fromUserId' in patch) { sets.push('from_user_id = ?'); params.push(patch.fromUserId); }
    if ('toUserId' in patch) { sets.push('to_user_id = ?'); params.push(patch.toUserId); }
    if ('status' in patch) { sets.push('status = ?'); params.push(patch.status); }
    sets.push('updated_at = ?'); params.push(patch.updatedAt ?? Date.now());
    params.push(id);
    await this.exec(`UPDATE friend_requests SET ${sets.join(', ')} WHERE id = ?`, params);
    return this.getFriendRequest(id);
  }
  async deleteFriendRequest(id) { await this.exec('DELETE FROM friend_requests WHERE id = ?', [id]); }
  async listFriendRequests(userId) {
    const incoming = await this.q("SELECT fr.id, fr.from_user_id, fr.to_user_id, fr.created_at, u.username AS from_username FROM friend_requests fr JOIN users u ON u.id = fr.from_user_id WHERE fr.to_user_id = ? AND fr.status = 'PENDING' AND u.deleted = 0 ORDER BY fr.created_at DESC", [userId]);
    const outgoing = await this.q("SELECT fr.id, fr.from_user_id, fr.to_user_id, fr.created_at, u.username AS to_username FROM friend_requests fr JOIN users u ON u.id = fr.to_user_id WHERE fr.from_user_id = ? AND fr.status = 'PENDING' AND u.deleted = 0 ORDER BY fr.created_at DESC", [userId]);
    const me = await this.getUserById(userId);
    return {
      incoming: incoming.map((r) => ({ id: r.id, fromUserId: r.from_user_id, fromUsername: r.from_username, toUserId: r.to_user_id, toUsername: me?.username ?? '', createdAt: num(r.created_at) })),
      outgoing: outgoing.map((r) => ({ id: r.id, fromUserId: r.from_user_id, fromUsername: me?.username ?? '', toUserId: r.to_user_id, toUsername: r.to_username, createdAt: num(r.created_at) })),
    };
  }

  // ---------- shared group chats ----------
  async createGroup({ id, name, ownerId, characters, now }) {
    await this.exec('INSERT INTO group_chats (id, name, owner_id, created_at, updated_at, deleted) VALUES (?,?,?,?,?,0)', [id, name, ownerId, now, now]);
    await this.exec('INSERT INTO group_chat_members (group_id, user_id, role, joined_at, deleted) VALUES (?,?,?,?,0)', [id, ownerId, 'owner', now]);
    let pos = 0;
    for (const c of characters) {
      await this.exec('INSERT INTO group_chat_characters (group_id, id, position, name, description, personality, pronouns, greeting, created_at, updated_at, deleted) VALUES (?,?,?,?,?,?,?,?,?,?,0)',
        [id, c.id, pos++, c.name, c.description ?? '', c.personality ?? '', c.pronouns ?? 'none', c.greeting ?? '', now, now]);
    }
    return this.getGroup(id);
  }
  async getGroupRow(id) {
    const r = await this.one('SELECT * FROM group_chats WHERE id = ? AND deleted = 0', [id]);
    return r ? { id: r.id, name: r.name, ownerId: r.owner_id, createdAt: num(r.created_at), updatedAt: num(r.updated_at), deleted: false } : null;
  }
  async getGroup(id) {
    const g = await this.getGroupRow(id); if (!g) return null;
    const members = await this.q('SELECT m.user_id, m.role, u.username FROM group_chat_members m JOIN users u ON u.id = m.user_id WHERE m.group_id = ? AND m.deleted = 0 ORDER BY m.joined_at ASC', [id]);
    const chars = await this.q('SELECT * FROM group_chat_characters WHERE group_id = ? AND deleted = 0 ORDER BY position ASC', [id]);
    return {
      ...g,
      members: members.map((m) => ({ id: m.user_id, username: m.username, role: m.role })),
      characters: chars.map((c) => ({ id: c.id, name: c.name, description: c.description, personality: c.personality, pronouns: c.pronouns, greeting: c.greeting })),
    };
  }
  async isGroupMember(groupId, userId) { return !!(await this.one('SELECT 1 AS x FROM group_chat_members WHERE group_id = ? AND user_id = ? AND deleted = 0', [groupId, userId])); }
  async groupRole(groupId, userId) { const r = await this.one('SELECT role FROM group_chat_members WHERE group_id = ? AND user_id = ? AND deleted = 0', [groupId, userId]); return r?.role ?? null; }
  async listUserGroups(userId) {
    const rows = await this.q('SELECT group_id FROM group_chat_members WHERE user_id = ? AND deleted = 0', [userId]);
    const out = [];
    for (const r of rows) { const g = await this.getGroup(r.group_id); if (g) out.push(g); }
    return out.sort((a, b) => b.updatedAt - a.updatedAt);
  }
  async addGroupMember(groupId, userId, now) {
    await this.exec('INSERT INTO group_chat_members (group_id, user_id, role, joined_at, deleted) VALUES (?,?,?,?,0) ON DUPLICATE KEY UPDATE deleted = 0', [groupId, userId, 'member', now]);
    await this.touchGroup(groupId, now);
  }
  async removeGroupMember(groupId, userId, now) { await this.exec('UPDATE group_chat_members SET deleted = 1 WHERE group_id = ? AND user_id = ?', [groupId, userId]); await this.touchGroup(groupId, now); }
  async touchGroup(id, now) { await this.exec('UPDATE group_chats SET updated_at = ? WHERE id = ?', [now, id]); }
  async renameGroup(id, name, now) { await this.exec('UPDATE group_chats SET name = ?, updated_at = ? WHERE id = ?', [name, now, id]); }
  async deleteGroup(id, now) { await this.exec('UPDATE group_chats SET deleted = 1, updated_at = ? WHERE id = ?', [now, id]); }
  _mapGroupInvite(r) { return { id: r.id, groupId: r.group_id, inviterId: r.inviter_id, inviteeId: r.invitee_id, status: r.status, createdAt: num(r.created_at), updatedAt: num(r.updated_at) }; }
  async createGroupInvite(row) { await this.exec('INSERT INTO group_chat_invites (id, group_id, inviter_id, invitee_id, status, created_at, updated_at) VALUES (?,?,?,?,?,?,?)', [row.id, row.groupId, row.inviterId, row.inviteeId, 'PENDING', row.createdAt, row.createdAt]); return this.getGroupInvite(row.id); }
  async getGroupInvite(id) { const r = await this.one('SELECT * FROM group_chat_invites WHERE id = ?', [id]); return r ? this._mapGroupInvite(r) : null; }
  async getGroupInviteBetween(groupId, inviteeId) { const r = await this.one('SELECT * FROM group_chat_invites WHERE group_id = ? AND invitee_id = ? LIMIT 1', [groupId, inviteeId]); return r ? this._mapGroupInvite(r) : null; }
  async updateGroupInvite(id, patch) {
    const sets = []; const params = [];
    if ('inviterId' in patch) { sets.push('inviter_id = ?'); params.push(patch.inviterId); }
    if ('status' in patch) { sets.push('status = ?'); params.push(patch.status); }
    if ('createdAt' in patch) { sets.push('created_at = ?'); params.push(patch.createdAt); }
    sets.push('updated_at = ?'); params.push(patch.updatedAt ?? Date.now());
    params.push(id);
    await this.exec(`UPDATE group_chat_invites SET ${sets.join(', ')} WHERE id = ?`, params);
    return this.getGroupInvite(id);
  }
  async deleteGroupInvite(id) { await this.exec('DELETE FROM group_chat_invites WHERE id = ?', [id]); }
  async listIncomingGroupInvites(userId) {
    const rows = await this.q("SELECT i.id, i.group_id, i.inviter_id, i.created_at, g.name AS group_name, u.username AS inviter_name FROM group_chat_invites i JOIN group_chats g ON g.id = i.group_id AND g.deleted = 0 JOIN users u ON u.id = i.inviter_id WHERE i.invitee_id = ? AND i.status = 'PENDING' ORDER BY i.created_at DESC", [userId]);
    const out = [];
    for (const r of rows) {
      if (await this.isGroupMember(r.group_id, userId)) continue;
      const g = await this.getGroup(r.group_id); if (!g) continue;
      out.push({ id: r.id, groupId: r.group_id, groupName: g.name, inviterName: r.inviter_name, toUserId: userId, createdAt: num(r.created_at), memberCount: g.members.length, characterNames: g.characters.map((c) => c.name) });
    }
    return out;
  }
  _mapGroupMessage(r) { return { id: r.id, groupId: r.group_id, senderId: r.sender_id ?? null, senderName: r.sender_name ?? '', role: r.role, characterId: r.character_id ?? null, text: r.text, seq: num(r.seq), createdAt: num(r.created_at) }; }
  async addGroupMessage(row) {
    await this.exec('INSERT INTO group_chat_messages (id, group_id, sender_id, sender_name, role, character_id, text, created_at, deleted) VALUES (?,?,?,?,?,?,?,?,0)',
      [row.id, row.groupId, row.senderId ?? null, row.senderName ?? '', row.role, row.characterId ?? null, row.text, row.createdAt]);
    await this.touchGroup(row.groupId, row.createdAt);
    return this.getGroupMessage(row.id);
  }
  async getGroupMessage(id) { const r = await this.one('SELECT * FROM group_chat_messages WHERE id = ?', [id]); return r ? this._mapGroupMessage(r) : null; }
  async listGroupMessages(groupId, sinceSeq = 0, limit = 500) {
    const rows = await this.q('SELECT * FROM group_chat_messages WHERE group_id = ? AND deleted = 0 AND seq > ? ORDER BY seq ASC LIMIT ?', [groupId, sinceSeq, limit]);
    return rows.map((r) => this._mapGroupMessage(r));
  }

  async close() { await this.pool.end(); }

  // ---------- users ----------
  async countUsers() { return num((await this.one('SELECT COUNT(*) AS c FROM users WHERE deleted = 0')).c); }
  async createUser(u) {
    await this.exec('INSERT INTO users (id, username, email, password_hash, is_admin, disabled, created_at, updated_at, deleted) VALUES (?,?,?,?,?,?,?,?,0)',
      [u.id, u.username, u.email ?? null, u.passwordHash, u.isAdmin ? 1 : 0, u.disabled ? 1 : 0, u.createdAt, u.updatedAt]);
    return this.getUserById(u.id);
  }
  async getUserById(id) { return mapUser(await this.one('SELECT * FROM users WHERE id = ? AND deleted = 0', [id])); }
  async getUserByUsername(username) { return mapUser(await this.one('SELECT * FROM users WHERE username = ? AND deleted = 0', [username])); }
  async getUserByEmail(email) { if (!email) return null; return mapUser(await this.one('SELECT * FROM users WHERE email = ? AND deleted = 0', [email])); }
  async updateUser(id, patch) {
    const sets = []; const params = [];
    if ('email' in patch) { sets.push('email = ?'); params.push(patch.email ?? null); }
    if ('passwordHash' in patch) { sets.push('password_hash = ?'); params.push(patch.passwordHash); }
    if ('isAdmin' in patch) { sets.push('is_admin = ?'); params.push(patch.isAdmin ? 1 : 0); }
    if ('disabled' in patch) { sets.push('disabled = ?'); params.push(patch.disabled ? 1 : 0); }
    sets.push('updated_at = ?'); params.push(patch.updatedAt ?? Date.now());
    params.push(id);
    await this.exec(`UPDATE users SET ${sets.join(', ')} WHERE id = ?`, params);
    return this.getUserById(id);
  }
  async deleteUser(id) { await this.exec('DELETE FROM users WHERE id = ?', [id]); }

  async saveRefreshToken(row) { await this.exec('INSERT INTO refresh_tokens (id, user_id, token_hash, expires_at, revoked, created_at, updated_at) VALUES (?,?,?,?,0,?,?)', [row.id, row.userId, row.tokenHash, row.expiresAt, row.createdAt, row.createdAt]); }
  async getRefreshTokenByHash(hash) {
    const r = await this.one('SELECT * FROM refresh_tokens WHERE token_hash = ?', [hash]);
    return r && { id: r.id, userId: r.user_id, tokenHash: r.token_hash, expiresAt: num(r.expires_at), revoked: bool(r.revoked), replacedBy: r.replaced_by ?? null, createdAt: num(r.created_at) };
  }
  async revokeRefreshToken(id, replacedBy, now) { await this.exec('UPDATE refresh_tokens SET revoked = 1, replaced_by = ?, updated_at = ? WHERE id = ?', [replacedBy ?? null, now, id]); }
  async revokeAllRefreshTokens(userId, now) { await this.exec('UPDATE refresh_tokens SET revoked = 1, updated_at = ? WHERE user_id = ?', [now, userId]); }

  // ---------- characters ----------
  async _replaceTags(characterId, tags, category) {
    await this.exec('DELETE FROM character_tags WHERE character_id = ?', [characterId]);
    const clean = [...new Set((tags ?? []).map((t) => String(t).trim().toLowerCase().slice(0, 60)).filter(Boolean))].slice(0, 30);
    for (const tag of clean) {
      await this.exec('INSERT IGNORE INTO tags (name) VALUES (?)', [tag]);
      const t = await this.one('SELECT id FROM tags WHERE name = ?', [tag]);
      if (t) await this.exec('INSERT IGNORE INTO character_tags (character_id, tag_id) VALUES (?, ?)', [characterId, t.id]);
    }
    if (category) await this.exec('INSERT IGNORE INTO categories (name) VALUES (?)', [category]);
    return clean;
  }
  _characterParams(row) {
    const tagsText = (row.tags ?? []).map((t) => String(t).toLowerCase().slice(0, 60)).join(' ').slice(0, 500);
    return [row.name, row.tagline ?? '', row.description ?? '', row.personality ?? '', row.scenarioText ?? '', row.greeting ?? '', row.exampleDialogue ?? '', row.avatarUrl ?? null,
      row.pronouns ?? 'none', row.category ?? '', row.language ?? 'en', row.visibility ?? 'private', tagsText, jsonArg(row.card ?? null),
      row.remixOfId ?? null, row.creatorId ?? null, row.creatorName ?? '', row.updatedAt, row.createdAt];
  }
  async createCharacter(row) {
    await this.exec(`INSERT INTO characters (id, owner_id, name, tagline, description, personality, scenario_text, greeting, example_dialogue, avatar_url, pronouns, category, language, visibility, tags_text, card_json, remix_of_id, creator_id, creator_name, updated_at, created_at, deleted)
      VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)`, [row.id, row.ownerId ?? null, ...this._characterParams(row)]);
    await this._replaceTags(row.id, row.tags, row.category);
    return this.getCharacter(row.id);
  }
  async updateCharacter(id, row) {
    // The SET list has 18 placeholders (created_at is preserved, not rewritten); _characterParams also ends with createdAt.
    await this.exec(`UPDATE characters SET name=?, tagline=?, description=?, personality=?, scenario_text=?, greeting=?, example_dialogue=?, avatar_url=?, pronouns=?, category=?, language=?, visibility=?, tags_text=?, card_json=?, remix_of_id=?, creator_id=?, creator_name=?, updated_at=?, created_at=created_at WHERE id = ?`,
      [...this._characterParams(row).slice(0, 18), id]);
    await this._replaceTags(id, row.tags, row.category);
    return this.getCharacter(id);
  }
  async getCharacter(id) { return mapCharacter(await this.one('SELECT * FROM characters WHERE id = ?', [id])); }
  async softDeleteCharacter(id, now) { await this.exec('UPDATE characters SET deleted = 1, updated_at = ? WHERE id = ?', [now, id]); }
  async listOwnerCharacters(ownerId, { includeDeleted = false } = {}) {
    const rows = await this.q(`SELECT * FROM characters WHERE owner_id = ?${includeDeleted ? '' : ' AND deleted = 0'} ORDER BY updated_at DESC`, [ownerId]);
    return rows.map(mapCharacter);
  }
  async countPublicCharactersByOwner(ownerId) { return num((await this.one("SELECT COUNT(*) AS c FROM characters WHERE owner_id = ? AND deleted = 0 AND visibility = 'public'", [ownerId])).c); }

  async searchPublicCharacters({ q = '', category = '', tag = '', sort = 'new', limit = 20, offset = 0, viewerId = null } = {}) {
    const where = ["c.deleted = 0", "c.visibility = 'public'"]; const params = []; let orderBy = 'c.created_at DESC';
    // Hidden from the author's own discovery views: they keep using their local copy.
    if (viewerId) { where.push('(c.owner_id IS NULL OR c.owner_id <> ?)'); params.push(viewerId); }
    const needle = q.trim();
    if (needle) {
      if (needle.length >= 3) {
        where.push('MATCH (c.name, c.tagline, c.description, c.personality, c.tags_text) AGAINST (? IN NATURAL LANGUAGE MODE)'); params.push(needle);
      } else {
        where.push('(c.name LIKE ? OR c.tagline LIKE ? OR c.tags_text LIKE ?)'); const like = `%${needle.replace(/[%_]/g, '')}%`; params.push(like, like, like);
      }
    }
    if (category) { where.push('c.category = ?'); params.push(category); }
    if (tag) { where.push('EXISTS (SELECT 1 FROM character_tags ct JOIN tags t ON t.id = ct.tag_id WHERE ct.character_id = c.id AND t.name = ?)'); params.push(tag.toLowerCase()); }
    const whereSql = where.join(' AND ');
    if (sort === 'trending') orderBy = '(c.likes_count * 3 + c.comments_count * 2) DESC, c.updated_at DESC';
    else if (sort === 'featured') orderBy = '(c.likes_count * 4 + c.comments_count * 3) DESC, c.created_at DESC';
    else if (sort === 'recommended' && viewerId) {
      orderBy = "(c.category IN (SELECT c2.category FROM likes l JOIN characters c2 ON c2.id = l.character_id WHERE l.user_id = ? AND l.deleted = 0 AND c2.category <> '')) DESC, c.likes_count DESC, c.created_at DESC";
    } else if (sort === 'recommended') orderBy = '(c.likes_count * 3 + c.comments_count * 2) DESC, c.created_at DESC';
    const total = num((await this.one(`SELECT COUNT(*) AS total FROM characters c WHERE ${whereSql}`, params)).total);
    const rows = (sort === 'recommended' && viewerId)
      ? await this.q(`SELECT c.* FROM characters c WHERE ${whereSql} ORDER BY ${orderBy} LIMIT ? OFFSET ?`, [...params, viewerId, limit, offset])
      : await this.q(`SELECT c.* FROM characters c WHERE ${whereSql} ORDER BY ${orderBy} LIMIT ? OFFSET ?`, [...params, limit, offset]);
    return { items: rows.map(mapCharacter), total };
  }
  async listTags(limit = 50) {
    const rows = await this.q(`SELECT t.name AS name, COUNT(*) AS count FROM tags t JOIN character_tags ct ON ct.tag_id = t.id JOIN characters c ON c.id = ct.character_id AND c.deleted = 0 AND c.visibility = 'public' GROUP BY t.id, t.name ORDER BY count DESC, t.name ASC LIMIT ?`, [limit]);
    return rows.map((r) => ({ name: r.name, count: num(r.count) }));
  }
  async listCategories(limit = 50) {
    const rows = await this.q("SELECT category AS name, COUNT(*) AS count FROM characters WHERE deleted = 0 AND visibility = 'public' AND category <> '' GROUP BY category ORDER BY count DESC LIMIT ?", [limit]);
    return rows.map((r) => ({ name: r.name, count: num(r.count) }));
  }
  async _recountLikes(characterId) { await this.exec('UPDATE characters SET likes_count = (SELECT COUNT(*) FROM likes WHERE character_id = ? AND deleted = 0) WHERE id = ?', [characterId, characterId]); return num((await this.one('SELECT likes_count FROM characters WHERE id = ?', [characterId]))?.likes_count) ?? 0; }
  async likeCharacter(userId, characterId, now) {
    await this.exec('INSERT INTO likes (user_id, character_id, created_at, updated_at, deleted) VALUES (?,?,?,?,0) ON DUPLICATE KEY UPDATE deleted = 0, updated_at = VALUES(updated_at)', [userId, characterId, now, now]);
    return this._recountLikes(characterId);
  }
  async unlikeCharacter(userId, characterId, now) {
    await this.exec('UPDATE likes SET deleted = 1, updated_at = ? WHERE user_id = ? AND character_id = ?', [now, userId, characterId]);
    return this._recountLikes(characterId);
  }
  async isLiked(userId, characterId) { const r = await this.one('SELECT deleted FROM likes WHERE user_id = ? AND character_id = ?', [userId, characterId]); return !!(r && !bool(r.deleted)); }
  async listLikesByUser(userId, since = 0) {
    const rows = await this.q('SELECT character_id, deleted, created_at, updated_at FROM likes WHERE user_id = ? AND updated_at > ?', [userId, since]);
    return rows.map((r) => ({ userId, characterId: r.character_id, deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) }));
  }
  async _recountComments(characterId) { await this.exec('UPDATE characters SET comments_count = (SELECT COUNT(*) FROM comments WHERE character_id = ? AND deleted = 0) WHERE id = ?', [characterId, characterId]); }
  async addComment(row) {
    await this.exec('INSERT INTO comments (id, character_id, user_id, body, created_at, updated_at, deleted) VALUES (?,?,?,?,?,?,0)', [row.id, row.characterId, row.userId, row.body, row.createdAt, row.updatedAt]);
    await this._recountComments(row.characterId);
    return this.getComment(row.id);
  }
  async getComment(id) {
    const r = await this.one('SELECT cm.*, u.username FROM comments cm JOIN users u ON u.id = cm.user_id WHERE cm.id = ?', [id]);
    return r && { id: r.id, characterId: r.character_id, userId: r.user_id, username: r.username, body: r.body, deleted: bool(r.deleted), createdAt: num(r.created_at), updatedAt: num(r.updated_at) };
  }
  async listComments(characterId, limit = 20, offset = 0) {
    const total = num((await this.one('SELECT COUNT(*) AS c FROM comments WHERE character_id = ? AND deleted = 0', [characterId])).c);
    const rows = await this.q('SELECT cm.*, u.username FROM comments cm JOIN users u ON u.id = cm.user_id WHERE cm.character_id = ? AND cm.deleted = 0 ORDER BY cm.created_at DESC LIMIT ? OFFSET ?', [characterId, limit, offset]);
    return { total, items: rows.map((r) => ({ id: r.id, characterId: r.character_id, userId: r.user_id, username: r.username, body: r.body, createdAt: num(r.created_at), updatedAt: num(r.updated_at) })) };
  }
  async softDeleteComment(id, now) {
    const c = await this.one('SELECT character_id FROM comments WHERE id = ?', [id]); if (!c) return null;
    await this.exec('UPDATE comments SET deleted = 1, updated_at = ? WHERE id = ?', [now, id]);
    await this._recountComments(c.character_id);
    return { id, characterId: c.character_id };
  }
  async similarCharacters(id, limit = 10, viewerId = null) {
    const base = await this.getCharacter(id); if (!base) return [];
    const tagRows = await this.q('SELECT t.name FROM character_tags ct JOIN tags t ON t.id = ct.tag_id WHERE ct.character_id = ?', [id]);
    const tags = tagRows.map((r) => r.name);
    let tagSql = ''; const params = [id, base.category ?? ''];
    const ownFilter = viewerId ? ' AND (c.owner_id IS NULL OR c.owner_id <> ?)' : '';
    if (viewerId) params.push(viewerId);
    if (tags.length) { tagSql = ` OR EXISTS (SELECT 1 FROM character_tags ct2 JOIN tags t2 ON t2.id = ct2.tag_id WHERE ct2.character_id = c.id AND t2.name IN (${tags.map(() => '?').join(',')}))`; params.push(...tags); }
    const rows = await this.q(`SELECT c.* FROM characters c WHERE c.deleted = 0 AND c.visibility = 'public' AND c.id <> ? AND (c.category = ?${tagSql})${ownFilter} ORDER BY c.likes_count DESC, c.created_at DESC LIMIT ?`, [...params, limit]);
    return rows.map(mapCharacter);
  }

  // ---------- follows ----------
  async follow(followerId, followeeId, now) { await this.exec('INSERT INTO follows (follower_id, followee_id, created_at, updated_at, deleted) VALUES (?,?,?,?,0) ON DUPLICATE KEY UPDATE deleted = 0, updated_at = VALUES(updated_at)', [followerId, followeeId, now, now]); }
  async unfollow(followerId, followeeId, now) { await this.exec('UPDATE follows SET deleted = 1, updated_at = ? WHERE follower_id = ? AND followee_id = ?', [now, followerId, followeeId]); }
  async isFollowing(followerId, followeeId) { const r = await this.one('SELECT deleted FROM follows WHERE follower_id = ? AND followee_id = ?', [followerId, followeeId]); return !!(r && !bool(r.deleted)); }
  async followerCount(userId) { return num((await this.one('SELECT COUNT(*) AS c FROM follows WHERE followee_id = ? AND deleted = 0', [userId])).c); }
  async followingCount(userId) { return num((await this.one('SELECT COUNT(*) AS c FROM follows WHERE follower_id = ? AND deleted = 0', [userId])).c); }
  async listFollowingIds(userId) { const rows = await this.q('SELECT followee_id FROM follows WHERE follower_id = ? AND deleted = 0', [userId]); return rows.map((r) => r.followee_id); }

  async addTombstone(ownerId, entityType, entityId, now) {
    // id is a CHAR(36) UUID column; uniqueness of a tombstone is (owner_id, entity_type, entity_id).
    await this.exec('INSERT INTO sync_tombstones (id, owner_id, entity_type, entity_id, created_at, updated_at) VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE updated_at = VALUES(updated_at)',
      [crypto.randomUUID(), ownerId, entityType, entityId, now, now]);
  }
  async listTombstones(ownerId, since = 0) {
    const rows = await this.q('SELECT * FROM sync_tombstones WHERE owner_id = ? AND updated_at > ?', [ownerId, since]);
    return rows.map((r) => ({ entityType: r.entity_type, entityId: r.entity_id, createdAt: num(r.created_at), updatedAt: num(r.updated_at) }));
  }

  // ---------- personas ----------
  async listPersonas(ownerId, since = 0) {
    const rows = since ? await this.q('SELECT * FROM personas WHERE owner_id = ? AND updated_at > ?', [ownerId, since]) : await this.q('SELECT * FROM personas WHERE owner_id = ? AND deleted = 0 ORDER BY created_at ASC', [ownerId]);
    return rows.map(mapPersona);
  }
  async getPersona(id, ownerId) { return mapPersona(await this.one('SELECT * FROM personas WHERE id = ? AND owner_id = ?', [id, ownerId])); }
  async upsertPersona(ownerId, r) {
    await this.exec('INSERT INTO personas (id, owner_id, name, description, avatar_url, is_default, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE name=VALUES(name), description=VALUES(description), avatar_url=VALUES(avatar_url), is_default=VALUES(is_default), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [r.id, ownerId, r.name ?? 'Persona', r.description ?? '', r.avatarUrl ?? null, r.isDefault ? 1 : 0, r.deleted ? 1 : 0, r.createdAt ?? Date.now(), r.updatedAt ?? Date.now()]);
    return this.getPersona(r.id, ownerId);
  }
  async softDeletePersona(id, ownerId, now) { await this.exec('UPDATE personas SET deleted = 1, updated_at = ? WHERE id = ? AND owner_id = ?', [now, id, ownerId]); }

  // ---------- scenarios + milestones ----------
  async listScenarios(ownerId, since = 0) {
    const rows = since ? await this.q('SELECT * FROM scenarios WHERE owner_id = ? AND updated_at > ?', [ownerId, since]) : await this.q('SELECT * FROM scenarios WHERE owner_id = ? AND deleted = 0 ORDER BY updated_at DESC', [ownerId]);
    const out = [];
    for (const r of rows) out.push(await this._scenarioWithMilestones(r));
    return out;
  }
  async _scenarioWithMilestones(r) {
    const ms = r.deleted ? [] : await this.q('SELECT * FROM scenario_milestones WHERE scenario_id = ? AND deleted = 0 ORDER BY position ASC', [r.id]);
    return mapScenario(r, ms);
  }
  async getScenario(id, ownerId) { const r = await this.one('SELECT * FROM scenarios WHERE id = ? AND owner_id = ?', [id, ownerId]); return r ? this._scenarioWithMilestones(r) : null; }
  async upsertScenario(ownerId, r) {
    const now = Date.now();
    await this.exec('INSERT INTO scenarios (id, owner_id, title, description, character_id, order_mode, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE title=VALUES(title), description=VALUES(description), character_id=VALUES(character_id), order_mode=VALUES(order_mode), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [r.id, ownerId, r.title ?? 'Scenario', r.description ?? '', r.characterId ?? null, r.orderMode ?? 'STRICT', r.deleted ? 1 : 0, r.createdAt ?? now, r.updatedAt ?? now]);
    if (!r.deleted && Array.isArray(r.milestones)) {
      await this.exec('DELETE FROM scenario_milestones WHERE scenario_id = ?', [r.id]);
      let pos = 0;
      for (const m of r.milestones) {
        if (!m || !m.id) continue;
        await this.exec('INSERT INTO scenario_milestones (id, scenario_id, position, title, what_must_happen, notes, pacing_min, pacing_max, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,0,?,?) ON DUPLICATE KEY UPDATE scenario_id=VALUES(scenario_id), position=VALUES(position), title=VALUES(title), what_must_happen=VALUES(what_must_happen), notes=VALUES(notes), pacing_min=VALUES(pacing_min), pacing_max=VALUES(pacing_max), deleted=0, updated_at=VALUES(updated_at)',
          [m.id, r.id, pos++, m.title ?? '', m.whatMustHappen ?? '', m.notes ?? '', m.pacingMinMessages ?? null, m.pacingMaxMessages ?? null, m.createdAt ?? now, m.updatedAt ?? now]);
      }
    }
    return this.getScenario(r.id, ownerId);
  }
  async softDeleteScenario(id, ownerId, now) { await this.exec('UPDATE scenarios SET deleted = 1, updated_at = ? WHERE id = ? AND owner_id = ?', [now, id, ownerId]); }

  // ---------- chats ----------
  async listChats(ownerId, since = 0) {
    const rows = since ? await this.q('SELECT * FROM chats WHERE owner_id = ? AND updated_at > ?', [ownerId, since]) : await this.q('SELECT * FROM chats WHERE owner_id = ? AND deleted = 0 ORDER BY updated_at DESC', [ownerId]);
    return rows.map((r) => mapChat(r));
  }
  async getChat(id, ownerId) { const r = await this.one('SELECT * FROM chats WHERE id = ? AND owner_id = ?', [id, ownerId]); return mapChat(r); }
  async upsertChat(ownerId, r) {
    await this.exec('INSERT INTO chats (id, owner_id, title, character_ids, persona_id, scenario_id, provider_config_id, model, generation_overrides, wallpaper_override, summary_text, summarized_up_to_message_id, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE title=VALUES(title), character_ids=VALUES(character_ids), persona_id=VALUES(persona_id), scenario_id=VALUES(scenario_id), provider_config_id=VALUES(provider_config_id), model=VALUES(model), generation_overrides=VALUES(generation_overrides), wallpaper_override=VALUES(wallpaper_override), summary_text=VALUES(summary_text), summarized_up_to_message_id=VALUES(summarized_up_to_message_id), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [r.id, ownerId, r.title ?? '', jsonArg(r.characterIds ?? []), r.personaId ?? null, r.scenarioId ?? null, r.providerConfigId ?? null, r.model ?? null, jsonArg(r.generationOverrides ?? null), jsonArg(r.wallpaperOverride ?? null), r.summaryText ?? '', r.summarizedUpToMessageId ?? null, r.deleted ? 1 : 0, r.createdAt ?? Date.now(), r.updatedAt ?? Date.now()]);
    return this.getChat(r.id, ownerId);
  }
  async softDeleteChat(id, ownerId, now) { await this.exec('UPDATE chats SET deleted = 1, updated_at = ? WHERE id = ? AND owner_id = ?', [now, id, ownerId]); }

  // ---------- messages / pinned / summaries / state ----------
  async listMessages(ownerId, chatId = null, since = 0) {
    let rows;
    if (chatId) rows = await this.q('SELECT * FROM messages WHERE owner_id = ? AND chat_id = ? AND deleted = 0 ORDER BY sort_index ASC', [ownerId, chatId]);
    else if (since) rows = await this.q('SELECT * FROM messages WHERE owner_id = ? AND updated_at > ? ORDER BY sort_index ASC', [ownerId, since]);
    else rows = await this.q('SELECT * FROM messages WHERE owner_id = ? AND deleted = 0 ORDER BY sort_index ASC', [ownerId]);
    return rows.map(mapMessage);
  }
  async getMessage(id, ownerId) { return mapMessage(await this.one('SELECT * FROM messages WHERE id = ? AND owner_id = ?', [id, ownerId])); }
  async upsertMessage(ownerId, r) {
    await this.exec('INSERT INTO messages (id, chat_id, owner_id, role, character_id, sort_index, alternates, selected_alternate_index, alternate_meta, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE role=VALUES(role), character_id=VALUES(character_id), sort_index=VALUES(sort_index), alternates=VALUES(alternates), selected_alternate_index=VALUES(selected_alternate_index), alternate_meta=VALUES(alternate_meta), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [r.id, r.chatId, ownerId, r.role ?? 'USER', r.characterId ?? null, Number(r.sortIndex ?? 0), jsonArg(r.alternates ?? []), Number(r.selectedAlternateIndex ?? 0), jsonArg(r.alternateMeta ?? []), r.deleted ? 1 : 0, r.createdAt ?? Date.now(), r.updatedAt ?? Date.now()]);
    return this.getMessage(r.id, ownerId);
  }
  async softDeleteMessage(id, ownerId, now) { await this.exec('UPDATE messages SET deleted = 1, updated_at = ? WHERE id = ? AND owner_id = ?', [now, id, ownerId]); }

  async listPinned(ownerId, chatId = null, since = 0) {
    let rows;
    if (chatId) rows = await this.q('SELECT * FROM pinned_memories WHERE owner_id = ? AND chat_id = ? AND deleted = 0 ORDER BY created_at ASC', [ownerId, chatId]);
    else if (since) rows = await this.q('SELECT * FROM pinned_memories WHERE owner_id = ? AND updated_at > ? ORDER BY created_at ASC', [ownerId, since]);
    else rows = await this.q('SELECT * FROM pinned_memories WHERE owner_id = ? AND deleted = 0 ORDER BY created_at ASC', [ownerId]);
    return rows.map(mapPinned);
  }
  async upsertPinned(ownerId, r) {
    await this.exec('INSERT INTO pinned_memories (id, chat_id, owner_id, text, source_message_id, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE text=VALUES(text), source_message_id=VALUES(source_message_id), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [r.id, r.chatId, ownerId, r.text ?? '', r.sourceMessageId ?? null, r.deleted ? 1 : 0, r.createdAt ?? Date.now(), r.updatedAt ?? Date.now()]);
    return mapPinned(await this.one('SELECT * FROM pinned_memories WHERE id = ? AND owner_id = ?', [r.id, ownerId]));
  }
  async softDeletePinned(id, ownerId, now) { await this.exec('UPDATE pinned_memories SET deleted = 1, updated_at = ? WHERE id = ? AND owner_id = ?', [now, id, ownerId]); }

  async listSummaries(ownerId, since = 0) {
    const rows = since ? await this.q('SELECT * FROM chat_summaries WHERE owner_id = ? AND updated_at > ?', [ownerId, since]) : await this.q('SELECT * FROM chat_summaries WHERE owner_id = ? AND deleted = 0', [ownerId]);
    return rows.map(mapSummary);
  }
  async upsertSummary(ownerId, r) {
    await this.exec('INSERT INTO chat_summaries (chat_id, owner_id, summary_text, summarized_up_to_message_id, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE summary_text=VALUES(summary_text), summarized_up_to_message_id=VALUES(summarized_up_to_message_id), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [r.chatId, ownerId, r.summaryText ?? '', r.summarizedUpToMessageId ?? null, r.deleted ? 1 : 0, r.createdAt ?? Date.now(), r.updatedAt ?? Date.now()]);
    return mapSummary(await this.one('SELECT * FROM chat_summaries WHERE chat_id = ? AND owner_id = ?', [r.chatId, ownerId]));
  }
  async softDeleteSummary(chatId, ownerId, now) { await this.exec('UPDATE chat_summaries SET deleted = 1, updated_at = ? WHERE chat_id = ? AND owner_id = ?', [now, chatId, ownerId]); }

  async listScenarioStates(ownerId, since = 0) {
    const rows = since ? await this.q('SELECT * FROM chat_scenario_state WHERE owner_id = ? AND updated_at > ?', [ownerId, since]) : await this.q('SELECT * FROM chat_scenario_state WHERE owner_id = ? AND deleted = 0', [ownerId]);
    return rows.map(mapState);
  }
  async getScenarioStateByChat(chatId, ownerId) { return mapState(await this.one('SELECT * FROM chat_scenario_state WHERE chat_id = ? AND owner_id = ? AND deleted = 0', [chatId, ownerId])); }
  async upsertScenarioState(ownerId, r) {
    await this.exec('INSERT INTO chat_scenario_state (id, chat_id, owner_id, scenario_id, progress, judge_counter, deleted, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE scenario_id=VALUES(scenario_id), progress=VALUES(progress), judge_counter=VALUES(judge_counter), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [r.id, r.chatId, ownerId, r.scenarioId ?? '', jsonArg(r.progress ?? []), Number(r.judgeCounter ?? 0), r.deleted ? 1 : 0, r.createdAt ?? Date.now(), r.updatedAt ?? Date.now()]);
    return mapState(await this.one('SELECT * FROM chat_scenario_state WHERE id = ? AND owner_id = ?', [r.id, ownerId]));
  }
  async softDeleteScenarioState(id, ownerId, now) { await this.exec('UPDATE chat_scenario_state SET deleted = 1, updated_at = ? WHERE id = ? AND owner_id = ?', [now, id, ownerId]); }

  async getAppearance(ownerId) { return mapAppearance(await this.one('SELECT * FROM user_settings WHERE user_id = ? AND deleted = 0', [ownerId])); }
  async setAppearance(ownerId, r) {
    await this.exec('INSERT INTO user_settings (user_id, appearance, deleted, created_at, updated_at) VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE appearance=VALUES(appearance), deleted=VALUES(deleted), updated_at=VALUES(updated_at)',
      [ownerId, jsonArg(r.appearance ?? null), r.deleted ? 1 : 0, r.createdAt ?? Date.now(), r.updatedAt ?? Date.now()]);
    return mapAppearance(await this.one('SELECT * FROM user_settings WHERE user_id = ?', [ownerId]));
  }

  // ---------- sync ----------
  async _ownedChat(chatId, ownerId) { const r = await this.one('SELECT id FROM chats WHERE id = ? AND owner_id = ?', [chatId, ownerId]); return !!r; }

  async syncPull(ownerId, since = 0) {
    const after = (r) => r.updatedAt > since;
    const chars = (await this.q('SELECT * FROM characters WHERE owner_id = ? AND updated_at > ?', [ownerId, since])).map(mapCharacter);
    const app = await this.one('SELECT * FROM user_settings WHERE user_id = ? AND updated_at > ?', [ownerId, since]);
    return {
      serverTime: Date.now(),
      characters: chars,
      personas: await this.listPersonas(ownerId, since || 1),
      scenarios: await this.listScenarios(ownerId, since || 1),
      chats: await this.listChats(ownerId, since || 1),
      messages: await this.listMessages(ownerId, null, since || 1),
      pinnedMemories: await this.listPinned(ownerId, null, since || 1),
      chatSummaries: await this.listSummaries(ownerId, since || 1),
      chatScenarioStates: await this.listScenarioStates(ownerId, since || 1),
      likes: (await this.listLikesByUser(ownerId, since)).map((l) => ({ characterId: l.characterId, deleted: l.deleted, createdAt: l.createdAt, updatedAt: l.updatedAt })),
      appearance: app ? [mapAppearance(app)] : [],
      tombstones: await this.listTombstones(ownerId, since),
    };
  }

  async syncPush(ownerId, payload) {
    const now = Date.now();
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
          const r = this._normalize(type, ownerId, raw, now);
          const current = await this._current(type, ownerId, r);
          if (current && current.updatedAt > r.updatedAt) { conflicts[type].push({ id: r.id, server: current }); continue; }
          if (type === 'characters' && current && current.ownerId && current.ownerId !== ownerId) { conflicts[type].push({ id: r.id, server: current }); continue; }
          await this._applyPush(type, ownerId, r, current, now);
          applied[type].push(type === 'chatSummaries' ? r.chatId : r.id);
        } catch (e) {
          rejected[type].push({ id: raw?.id ?? raw?.chatId ?? null, reason: e.message });
        }
      }
    }
    return { serverTime: now, applied, conflicts, rejected };
  }

  _normalize(type, ownerId, raw, now) {
    if (!raw || typeof raw !== 'object') throw new Error('row must be an object');
    const r = { ...raw };
    r.createdAt = Number.isFinite(Number(r.createdAt)) && Number(r.createdAt) > 0 ? Number(r.createdAt) : now;
    r.updatedAt = Number.isFinite(Number(r.updatedAt)) && Number(r.updatedAt) > 0 ? Number(r.updatedAt) : now;
    r.deleted = !!r.deleted;
    if (type === 'appearance') { r.id = 'appearance'; return r; }
    if (type === 'chatSummaries') { r.chatId = r.chatId ?? r.id; if (!r.chatId) throw new Error('chatId is required'); r.id = r.chatId; return r; }
    if (type === 'likes') { if (!r.characterId) throw new Error('characterId is required'); r.id = r.characterId; return r; }
    if (!r.id) throw new Error('id is required');
    return r;
  }
  async _current(type, ownerId, r) {
    switch (type) {
      case 'characters': return this.getCharacter(r.id);
      case 'personas': return this.getPersona(r.id, ownerId);
      case 'scenarios': return this.getScenario(r.id, ownerId);
      case 'chats': return this.getChat(r.id, ownerId);
      case 'messages': return this.getMessage(r.id, ownerId);
      case 'pinnedMemories': { const row = await this.one('SELECT * FROM pinned_memories WHERE id = ? AND owner_id = ?', [r.id, ownerId]); return mapPinned(row); }
      case 'chatSummaries': return mapSummary(await this.one('SELECT * FROM chat_summaries WHERE chat_id = ? AND owner_id = ?', [r.chatId, ownerId]));
      case 'chatScenarioStates': { const row = await this.one('SELECT * FROM chat_scenario_state WHERE id = ? AND owner_id = ?', [r.id, ownerId]); return mapState(row); }
      case 'likes': { const l = await this.one('SELECT * FROM likes WHERE user_id = ? AND character_id = ?', [ownerId, r.characterId]); return l ? { id: r.characterId, userId: ownerId, characterId: r.characterId, deleted: bool(l.deleted), createdAt: num(l.created_at), updatedAt: num(l.updated_at) } : null; }
      case 'appearance': return mapAppearance(await this.one('SELECT * FROM user_settings WHERE user_id = ?', [ownerId]));
      default: throw new Error('unsupported type');
    }
  }
  async _applyPush(type, ownerId, r, current, now) {
    const base = { ...(current ?? {}), ...r, ownerId: type === 'characters' ? (current?.ownerId ?? ownerId) : ownerId, createdAt: current?.createdAt ?? r.createdAt };
    switch (type) {
      case 'characters': {
        // Keep a published avatar when a sync push carries a card without avatarData.
        if (current || r.card) base.card = { ...(current?.card ?? {}), ...(r.card ?? {}) };
        if (!base.card?.avatarData && current?.card?.avatarData) base.card = { ...base.card, avatarData: current.card.avatarData };
        if (current) await this.updateCharacter(r.id, base); else await this.createCharacter(base);
        return;
      }
      case 'personas': await this.upsertPersona(ownerId, base); return;
      case 'scenarios': await this.upsertScenario(ownerId, base); return;
      case 'chats': await this.upsertChat(ownerId, base); return;
      case 'messages': if (!(await this._ownedChat(r.chatId, ownerId))) throw new Error('chat not found'); await this.upsertMessage(ownerId, base); return;
      case 'pinnedMemories': if (!(await this._ownedChat(r.chatId, ownerId))) throw new Error('chat not found'); await this.upsertPinned(ownerId, base); return;
      case 'chatSummaries': if (!(await this._ownedChat(r.chatId, ownerId))) throw new Error('chat not found'); await this.upsertSummary(ownerId, base); return;
      case 'chatScenarioStates': if (!(await this._ownedChat(r.chatId, ownerId))) throw new Error('chat not found'); await this.upsertScenarioState(ownerId, base); return;
      case 'likes': {
        const exists = await this.one('SELECT id FROM characters WHERE id = ?', [r.characterId]);
        if (!exists) throw new Error('character not found');
        await this.exec('INSERT INTO likes (user_id, character_id, created_at, updated_at, deleted) VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE deleted=VALUES(deleted), updated_at=VALUES(updated_at)', [ownerId, r.characterId, current?.createdAt ?? r.createdAt, r.updatedAt, r.deleted ? 1 : 0]);
        await this._recountLikes(r.characterId); return;
      }
      case 'appearance': await this.setAppearance(ownerId, base); return;
      default: throw new Error('unsupported type');
    }
  }
}
