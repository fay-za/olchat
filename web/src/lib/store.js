// Local data store + cloud sync engine for the web client. Entities mirror the server sync rows so data created
// on the web shows up in the Android app (and vice versa) through /sync/push and /sync/pull.
import { emptyTables, mergePull, mergeConflicts, buildPushPayload, pendingCount, TABLES } from './sync.js';
import { newId, splitTags, sortMessages, scenarioInstruction, completeCurrentMilestone, normalizeProgress } from './util.js';

const CHARACTER_TEXT_FIELDS = ['name', 'tagline', 'description', 'personality', 'scenarioText', 'greeting', 'exampleDialogue', 'pronouns', 'category', 'language', 'visibility'];
const CHAT_FIELDS = ['title', 'characterIds', 'personaId', 'scenarioId', 'providerConfigId', 'model', 'generationOverrides', 'wallpaperOverride', 'summaryText', 'summarizedUpToMessageId', 'deleted'];

export class DataStore {
  constructor(saved = null) {
    this.tables = emptyTables();
    this.meta = { ownerId: null, lastSyncAt: 0, lastSync: null };
    this.dirty = {};
    this.listeners = new Set();
    this.version = 0;
    this.syncing = false;
    this.lastReason = 'init';
    if (saved) this.hydrate(saved);
  }

  /** Clears all local data (used when a different account signs in on this browser). */
  reset(ownerId = null) {
    this.tables = emptyTables();
    this.dirty = {};
    this.meta = { ownerId, lastSyncAt: 0, lastSync: null };
    this.changed('sync');
  }

  hydrate(saved) {
    if (!saved || typeof saved !== 'object') return;
    const base = emptyTables();
    for (const t of TABLES) base[t] = { ...(saved.tables?.[t] || {}) };
    this.tables = base;
    this.meta = { ownerId: null, lastSyncAt: 0, lastSync: null, ...(saved.meta || {}) };
    this.dirty = {};
    for (const t of TABLES) this.dirty[t] = { ...(saved.dirty?.[t] || {}) };
    this.changed('sync');
  }

  serialize() {
    return { version: 1, tables: this.tables, meta: this.meta, dirty: this.dirty };
  }

  subscribe = (fn) => { this.listeners.add(fn); return () => this.listeners.delete(fn); };
  getSnapshot = () => this.version;
  changed(reason = 'local') {
    this.lastReason = reason;
    this.version++;
    for (const fn of this.listeners) { try { fn(reason); } catch { /* listeners must not break the store */ } }
  }

  get(type, id) { return id ? this.tables[type]?.[id] : undefined; }
  list(type, { includeDeleted = false } = {}) {
    const rows = Object.values(this.tables[type] || {});
    return includeDeleted ? rows : rows.filter((r) => !r.deleted);
  }
  charsById() {
    const out = {};
    for (const c of Object.values(this.tables.characters || {})) out[c.id] = c;
    return out;
  }
  messagesFor(chatId) {
    return sortMessages(Object.values(this.tables.messages || {}).filter((m) => m.chatId === chatId && !m.deleted));
  }
  pinnedFor(chatId) {
    return Object.values(this.tables.pinnedMemories || {}).filter((p) => p.chatId === chatId && !p.deleted).sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
  }
  chats() {
    return Object.values(this.tables.chats || {}).filter((c) => !c.deleted).sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
  }
  dirtyCount() { return pendingCount(this.dirty); }

  _nextTs(existing) { return Math.max(Date.now(), (existing?.updatedAt || 0) + 1); }
  _markDirty(type, id, ts) {
    if (!this.dirty[type]) this.dirty[type] = {};
    this.dirty[type][id] = ts;
  }
  _put(type, row, { dirty = true, emit = true } = {}) {
    if (!this.tables[type]) this.tables[type] = {};
    this.tables[type][row.id] = row;
    if (dirty) this._markDirty(type, row.id, row.updatedAt);
    if (emit) this.changed();
    return row;
  }

  // ---------------- characters ----------------
  _applyCharacterFields(row, patch) {
    const next = { ...row, card: { ...(row.card || {}), local: { ...(row.card?.local || {}) } } };
    for (const k of CHARACTER_TEXT_FIELDS) if (patch[k] !== undefined && patch[k] !== null) next[k] = k === 'visibility' ? (['private', 'unlisted', 'public'].includes(patch[k]) ? patch[k] : 'private') : String(patch[k]);
    for (const k of ['remixOfId', 'avatarUrl', 'creatorId', 'creatorName']) if (patch[k] !== undefined) next[k] = patch[k];
    if (patch.tags !== undefined) { next.tags = splitTags(patch.tags); next.card.tags = next.tags; }
    if (patch.avatarData !== undefined) next.card.local.avatarData = patch.avatarData || null;
    if (patch.serverId !== undefined) next.card.local.serverId = patch.serverId || null;
    if (patch.sourceId !== undefined) next.card.local.sourceId = patch.sourceId || null;
    if (patch.sourceType !== undefined) next.card.local.sourceType = patch.sourceType;
    if (patch.attribution !== undefined) next.card.local.attribution = patch.attribution;
    if (patch.isFavorite !== undefined) next.card.local.isFavorite = !!patch.isFavorite;
    if (patch.formatRuleEnabled !== undefined) next.card.local.formatRuleEnabled = patch.formatRuleEnabled;
    if (patch.defaultProviderConfigId !== undefined) next.card.local.defaultProviderConfigId = patch.defaultProviderConfigId || null;
    return next;
  }

  createCharacter(fields, owner) {
    const ts = Date.now();
    const base = {
      id: newId(), name: 'Unnamed character', tagline: '', description: '', personality: '', scenarioText: '', greeting: '',
      exampleDialogue: '', avatarUrl: null, pronouns: 'none', category: '', language: 'en', visibility: 'private', tags: [],
      card: { tags: [], local: { sourceType: 'LOCAL', isFavorite: false, serverId: null } },
      remixOfId: null, creatorId: owner?.id ?? null, creatorName: owner?.username ?? '', deleted: false, createdAt: ts, updatedAt: ts,
    };
    const row = this._applyCharacterFields(base, { ...fields, name: (fields.name || '').trim() || 'Unnamed character' });
    row.updatedAt = ts;
    return this._put('characters', row);
  }

  updateCharacter(id, patch) {
    const existing = this.get('characters', id);
    if (!existing) return null;
    const next = this._applyCharacterFields(existing, patch);
    next.updatedAt = this._nextTs(existing);
    return this._put('characters', next);
  }

  setCharacterServerId(id, serverId) {
    return this.updateCharacter(id, { serverId: serverId || null });
  }

  deleteCharacter(id) {
    const existing = this.get('characters', id);
    if (!existing) return;
    const ts = this._nextTs(existing);
    this._put('characters', { ...existing, deleted: true, updatedAt: ts });
  }

  /** Imports a public/server character as an editable private local copy; returns the existing copy when present. */
  importRemoteCharacter(remote) {
    if (!remote || !remote.id) throw new Error('Missing character');
    const sameId = this.get('characters', remote.id);
    if (sameId && !sameId.deleted) return sameId;
    const existing = this.list('characters').find((c) => c.card?.local?.sourceId === remote.id || c.card?.local?.serverId === remote.id);
    if (existing) return existing;
    const ts = Date.now();
    const tags = splitTags(remote.tags || remote.card?.tags || []);
    const avatarData = remote.card?.avatarData && String(remote.card.avatarData).startsWith('data:') ? remote.card.avatarData : null;
    const row = {
      id: newId(), name: remote.name || 'Character', tagline: remote.tagline || '', description: remote.description || '',
      personality: remote.personality || '', scenarioText: remote.scenarioText || '', greeting: remote.greeting || '',
      exampleDialogue: remote.exampleDialogue || '', avatarUrl: null,
      pronouns: remote.pronouns || 'none', category: remote.category || '', language: remote.language || 'en', visibility: 'private',
      tags, card: {
        tags,
        local: {
          sourceType: 'SERVER', sourceId: remote.id, serverId: null, avatarData, isFavorite: false,
          attribution: `Published by ${remote.creatorName || 'a community member'}`,
        },
      },
      remixOfId: remote.remixOfId ?? null, creatorId: remote.creatorId ?? null, creatorName: remote.creatorName || '',
      deleted: false, createdAt: ts, updatedAt: ts,
    };
    return this._put('characters', row);
  }

  /** Local copy for a shared-group roster character (keeps the group's character id so history lines up). */
  ensureGroupCharacter(gc, privateNotDirty = false) {
    const existing = this.get('characters', gc.id);
    if (existing && !existing.deleted) return existing;
    const ts = Date.now();
    const row = {
      id: gc.id, name: gc.name || 'Character', tagline: '', description: gc.description || '', personality: gc.personality || '',
      scenarioText: '', greeting: gc.greeting || '', exampleDialogue: '', avatarUrl: null, pronouns: gc.pronouns || 'none',
      category: '', language: 'en', visibility: 'private', tags: [],
      card: { tags: [], local: { sourceType: 'SHARED_GROUP', isFavorite: false, serverId: null, attribution: 'Shared group character' } },
      remixOfId: null, creatorId: null, creatorName: '', deleted: false, createdAt: ts, updatedAt: ts,
    };
    return this._put('characters', row, { dirty: !privateNotDirty });
  }

  // ---------------- chats ----------------
  createChat({ characterIds, title = '', personaId = null, scenarioId = null, providerConfigId = null, model = null, id = null, sharedGroupId = null, silent = false, withGreeting = true }) {
    if (id) { const existing = this.get('chats', id); if (existing && !existing.deleted) return existing; }
    const ts = Date.now();
    const chat = {
      id: id || newId(), title: (title || '').trim(), characterIds: [...characterIds], personaId: personaId ?? null, scenarioId: scenarioId ?? null,
      providerConfigId: providerConfigId ?? null, model: model || null, generationOverrides: null, wallpaperOverride: null,
      summaryText: '', summarizedUpToMessageId: null, sharedGroupId: sharedGroupId ?? null, deleted: false, createdAt: ts, updatedAt: ts,
    };
    this._put('chats', chat);
    if (withGreeting && chat.characterIds.length) {
      const first = this.get('characters', chat.characterIds[0]);
      if (first?.greeting?.trim()) {
        this.addMessage(chat.id, { role: 'CHARACTER', text: first.greeting, characterId: first.id });
        return this.get('chats', chat.id);
      }
    }
    return this.get('chats', chat.id);
  }

  latestChatForCharacter(characterId) {
    return this.chats().find((c) => !c.sharedGroupId && c.characterIds?.length === 1 && c.characterIds[0] === characterId) || null;
  }

  updateChat(id, patch) {
    const existing = this.get('chats', id);
    if (!existing) return null;
    const next = { ...existing };
    for (const k of CHAT_FIELDS) if (patch[k] !== undefined) next[k] = patch[k];
    if (patch.sharedGroupId !== undefined) next.sharedGroupId = patch.sharedGroupId || null;
    next.updatedAt = this._nextTs(existing);
    return this._put('chats', next);
  }

  touchChat(id) {
    const existing = this.get('chats', id);
    if (!existing) return;
    return this.updateChat(id, {});
  }

  deleteChat(id) {
    const existing = this.get('chats', id);
    if (!existing) return;
    const ts = this._nextTs(existing);
    this._put('chats', { ...existing, deleted: true, updatedAt: ts });
  }

  // ---------------- messages ----------------
  addMessage(chatId, {
    role, text = '', characterId = null, alternates = null, selectedAlternateIndex = 0, senderName = null,
    synced = true, sharedSeq = 0, id = null, sortIndex = null, createdAt = null, touch = true, dirty = true,
  }) {
    if (id) {
      const existing = this.get('messages', id);
      if (existing) {
        const next = { ...existing, ...(role !== undefined ? { role } : {}) };
        return this.updateMessage(id, next);
      }
    }
    const msgs = Object.values(this.tables.messages || {}).filter((m) => m.chatId === chatId);
    const maxSort = msgs.reduce((a, m) => Math.max(a, m.sortIndex || 0), 0);
    const ts = createdAt ?? Date.now();
    const alts = Array.isArray(alternates) && alternates.length ? alternates : [String(text ?? '')];
    const row = {
      id: id || newId(), chatId, role, characterId: characterId ?? null,
      sortIndex: sortIndex ?? (sharedSeq ? sharedSeq : maxSort + 1), alternates: alts,
      selectedAlternateIndex: Math.min(Math.max(Number(selectedAlternateIndex) || 0, 0), alts.length - 1),
      alternateMeta: [], senderName: senderName ?? null, synced, sharedSeq: sharedSeq || 0,
      deleted: false, createdAt: ts, updatedAt: ts,
    };
    this._put('messages', row, { dirty, emit: false });
    if (touch) this.touchChat(chatId); else this.changed();
    return row;
  }

  updateMessage(id, patch) {
    const existing = this.get('messages', id);
    if (!existing) return null;
    const next = { ...existing };
    for (const k of ['role', 'characterId', 'sortIndex', 'alternates', 'selectedAlternateIndex', 'alternateMeta', 'deleted', 'createdAt']) if (patch[k] !== undefined) next[k] = patch[k];
    for (const k of ['senderName', 'synced', 'sharedSeq']) if (patch[k] !== undefined) next[k] = patch[k];
    if (!Array.isArray(next.alternates) || !next.alternates.length) next.alternates = [''];
    next.selectedAlternateIndex = Math.min(Math.max(Number(next.selectedAlternateIndex) || 0, 0), next.alternates.length - 1);
    next.updatedAt = this._nextTs(existing);
    return this._put('messages', next);
  }

  deleteMessage(id) {
    const existing = this.get('messages', id);
    if (!existing) return;
    this.updateMessage(id, { deleted: true });
    this.touchChat(existing.chatId);
  }

  // ---------------- personas / scenarios ----------------
  createPersona({ name, description = '', avatarData = null }) {
    const ts = Date.now();
    const row = {
      id: newId(), name: (name || '').trim() || 'Persona', description: String(description || ''),
      avatarUrl: avatarData || null, isDefault: !this.list('personas').length, deleted: false, createdAt: ts, updatedAt: ts,
    };
    return this._put('personas', row);
  }
  updatePersona(id, patch) {
    const existing = this.get('personas', id);
    if (!existing) return null;
    const next = { ...existing, ...patch };
    if (patch.isDefault === true) {
      for (const p of this.list('personas')) if (p.id !== id && p.isDefault) this._put('personas', { ...p, isDefault: false, updatedAt: this._nextTs(p) });
    }
    next.updatedAt = this._nextTs(existing);
    return this._put('personas', next);
  }
  deletePersona(id) {
    const existing = this.get('personas', id);
    if (!existing) return;
    this._put('personas', { ...existing, deleted: true, updatedAt: this._nextTs(existing) });
  }
  defaultPersona() { return this.list('personas').find((p) => p.isDefault) || null; }

  createScenario({ title, description = '', characterId = null, orderMode = 'STRICT', milestones = [] }) {
    const ts = Date.now();
    const row = {
      id: newId(), title: (title || '').trim() || 'Scenario', description: String(description || ''),
      characterId: characterId || null, orderMode, milestones: milestones.map((m) => ({
        id: m.id || newId(), title: m.title || '', whatMustHappen: m.whatMustHappen || '', notes: m.notes || '',
        pacingMinMessages: m.pacingMinMessages ?? null, pacingMaxMessages: m.pacingMaxMessages ?? null,
      })), deleted: false, createdAt: ts, updatedAt: ts,
    };
    return this._put('scenarios', row);
  }
  updateScenario(id, patch) {
    const existing = this.get('scenarios', id);
    if (!existing) return null;
    const next = { ...existing, ...patch };
    next.updatedAt = this._nextTs(existing);
    return this._put('scenarios', next);
  }
  deleteScenario(id) {
    const existing = this.get('scenarios', id);
    if (!existing) return;
    this._put('scenarios', { ...existing, deleted: true, updatedAt: this._nextTs(existing) });
  }

  scenarioStateFor(chatId) {
    return Object.values(this.tables.chatScenarioStates || {}).find((s) => s.chatId === chatId && !s.deleted) || null;
  }
  scenarioInstructionFor(chat) {
    const scenario = chat?.scenarioId ? this.get('scenarios', chat.scenarioId) : null;
    if (!scenario || scenario.deleted) return null;
    return scenarioInstruction(scenario, this.scenarioStateFor(chat.id));
  }
  ensureScenarioState(chat) {
    const scenario = chat?.scenarioId ? this.get('scenarios', chat.scenarioId) : null;
    if (!scenario || scenario.deleted) return null;
    const existing = this.scenarioStateFor(chat.id);
    const progress = normalizeProgress(scenario, existing?.progress || []);
    const ts = Date.now();
    const row = {
      id: existing?.id || newId(), chatId: chat.id, scenarioId: scenario.id, progress, judgeCounter: existing?.judgeCounter || 0,
      deleted: false, createdAt: existing?.createdAt || ts, updatedAt: existing ? this._nextTs(existing) : ts,
    };
    return this._put('chatScenarioStates', row, { dirty: !existing });
  }
  completeCurrentBeat(chatId) {
    const chat = this.get('chats', chatId);
    const scenario = chat?.scenarioId ? this.get('scenarios', chat.scenarioId) : null;
    if (!scenario) return null;
    const existing = this.scenarioStateFor(chatId);
    const progress = completeCurrentMilestone(scenario, existing?.progress || []);
    const ts = existing ? this._nextTs(existing) : Date.now();
    const row = {
      id: existing?.id || newId(), chatId, scenarioId: scenario.id, progress, judgeCounter: existing?.judgeCounter || 0,
      deleted: false, createdAt: existing?.createdAt || ts, updatedAt: ts,
    };
    return this._put('chatScenarioStates', row);
  }

  // ---------------- pinned memories ----------------
  addPinned(chatId, text, sourceMessageId = null) {
    const clean = String(text || '').trim();
    if (!clean) return null;
    const ts = Date.now();
    const row = { id: newId(), chatId, text: clean.slice(0, 2000), sourceMessageId: sourceMessageId || null, deleted: false, createdAt: ts, updatedAt: ts };
    return this._put('pinnedMemories', row);
  }
  deletePinned(id) {
    const existing = this.get('pinnedMemories', id);
    if (!existing) return;
    this._put('pinnedMemories', { ...existing, deleted: true, updatedAt: this._nextTs(existing) });
  }

  // ---------------- sync ----------------
  /** Push local dirty rows, then pull everything changed since lastSyncAt. Last-write-wins by updatedAt. */
  async sync(client, { silent = false } = {}) {
    if (!client?.session || this.syncing) return { skipped: true };
    this.syncing = true;
    this.changed('sync');
    try {
      const snapshot = JSON.parse(JSON.stringify(this.dirty));
      const { payload, count } = buildPushPayload(this.tables, this.dirty);
      if (count > 0) {
        const res = await client.post('/sync/push', payload);
        const cm = mergeConflicts(this.tables, res?.conflicts);
        if (cm.applied) this.tables = cm.tables;
        for (const t of TABLES) {
          for (const id of Object.keys(snapshot[t] || {})) {
            const row = this.tables[t]?.[id];
            const snapTs = snapshot[t][id];
            if (!row) { delete this.dirty[t]?.[id]; continue; }
            const conflictIds = new Set((res?.conflicts?.[t] || []).map((c) => c?.server?.id ?? c?.id));
            if (this.dirty[t]?.[id] === snapTs && ((row.updatedAt ?? 0) <= snapTs || conflictIds.has(id))) delete this.dirty[t][id];
          }
        }
      }
      const pull = await client.get(`/sync/pull?since=${encodeURIComponent(this.meta.lastSyncAt || 0)}`);
      const merged = mergePull(this.tables, pull);
      let applied = 0;
      if (merged.applied || merged.removed) { this.tables = merged.tables; applied = merged.applied + merged.removed; }
      // Rows dropped by a pull (e.g. messages of a chat deleted elsewhere) can't be pushed any more.
      for (const t of TABLES) {
        for (const id of Object.keys(this.dirty[t] || {})) {
          if (!this.tables[t]?.[id]) delete this.dirty[t][id];
        }
      }
      const serverTime = Number(pull?.serverTime) || Date.now();
      this.meta.lastSyncAt = serverTime;
      this.meta.lastSync = { at: Date.now(), pushed: count, applied, error: null };
      return { pushed: count, applied, serverTime, error: null };
    } catch (e) {
      const message = e?.message || 'Sync failed.';
      this.meta.lastSync = { at: Date.now(), pushed: 0, applied: 0, error: message };
      if (!silent) return { error: e };
      return { error: e, silent };
    } finally {
      this.syncing = false;
      this.changed('sync');
    }
  }
}
