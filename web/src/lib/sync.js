// Pure last-write-wins merge helpers for the OLChat sync protocol (/sync/push + /sync/pull).
import { stripLocalForPush } from './util.js';

export const TABLES = ['characters', 'personas', 'scenarios', 'chats', 'messages', 'pinnedMemories', 'chatScenarioStates'];
export const TOMBSTONE_TABLE = {
  characters: 'characters', personas: 'personas', scenarios: 'scenarios', chats: 'chats',
  messages: 'messages', pinnedMemories: 'pinnedMemories', chatScenarioStates: 'chatScenarioStates',
};

export function emptyTables() {
  return Object.fromEntries(TABLES.map((t) => [t, {}]));
}

/** Merges local-only fields preserved on the web client into a server row (mirrors Android's SyncMapper.fromRemote). */
export function mergeRow(type, row, existing) {
  if (!row || typeof row !== 'object') return row;
  if (type === 'characters') {
    const card = { ...(existing?.card || {}), ...(row.card || {}) };
    card.local = { ...(existing?.card?.local || {}), ...(row.card?.local || {}) };
    if (row.card?.avatarData) card.avatarData = row.card.avatarData;
    else if (existing?.card?.avatarData) card.avatarData = existing.card.avatarData;
    const merged = { ...row, card };
    // Keep avatarUrl/visibility etc. from the server row; never lose local-only flag when the server omits it.
    return merged;
  }
  if (type === 'chats') return { ...row, sharedGroupId: row.sharedGroupId ?? existing?.sharedGroupId ?? null };
  if (type === 'messages') {
    return {
      ...row,
      senderName: row.senderName ?? existing?.senderName ?? null,
      synced: row.synced ?? existing?.synced ?? true,
      sharedSeq: row.sharedSeq ?? existing?.sharedSeq ?? 0,
      alternates: Array.isArray(row.alternates) && row.alternates.length ? row.alternates : [''],
    };
  }
  if (type === 'personas') return { ...row, avatarUrl: row.avatarUrl ?? existing?.avatarUrl ?? null };
  if (type === 'scenarios') return { ...row, milestones: Array.isArray(row.milestones) ? row.milestones : [] };
  return { ...row };
}

/**
 * Applies a /sync/pull response to the local tables (returns new tables + counters). Rules match Android's
 * SyncRepository: a remote row is applied when strictly newer than the local copy (or when no local copy exists
 * and the row is not deleted); tombstones mark newer-or-equal local rows deleted.
 */
export function mergePull(tables, pull) {
  const next = {};
  for (const t of TABLES) next[t] = { ...(tables[t] || {}) };
  let applied = 0, removed = 0;
  if (!pull || typeof pull !== 'object') return { tables: next, applied, removed };
  for (const t of TABLES) {
    const rows = Array.isArray(pull[t]) ? pull[t] : [];
    for (const row of rows) {
      if (!row || !row.id) continue;
      const existing = next[t][row.id];
      if (!existing) {
        if (!row.deleted) { next[t][row.id] = mergeRow(t, row, null); applied++; }
      } else if ((row.updatedAt ?? 0) > (existing.updatedAt ?? 0)) {
        next[t][row.id] = mergeRow(t, row, existing);
        applied++;
      }
    }
  }
  for (const tomb of Array.isArray(pull.tombstones) ? pull.tombstones : []) {
    const table = TOMBSTONE_TABLE[tomb?.entityType];
    if (!table || !tomb?.entityId) continue;
    const row = next[table][tomb.entityId];
    if (row && (row.updatedAt ?? 0) <= (tomb.updatedAt ?? 0)) {
      next[table][tomb.entityId] = { ...row, deleted: true, updatedAt: tomb.updatedAt };
      removed++;
    }
  }
  // Drop messages/pins/states whose chat was deleted by a tombstone (Android filters them by chat existence).
  for (const t of ['messages', 'pinnedMemories', 'chatScenarioStates']) {
    for (const [id, row] of Object.entries(next[t])) {
      if (row.chatId && next.chats[row.chatId]?.deleted) delete next[t][id];
    }
  }
  return { tables: next, applied, removed };
}

/** Resolves conflicts returned by /sync/push: the server's row wins when it is at least as new as ours. */
export function mergeConflicts(tables, conflicts) {
  const next = { ...tables };
  let applied = 0;
  if (!conflicts || typeof conflicts !== 'object') return { tables: next, applied };
  for (const t of TABLES) {
    const list = Array.isArray(conflicts[t]) ? conflicts[t] : [];
    if (!list.length) continue;
    next[t] = { ...(next[t] || {}) };
    for (const item of list) {
      const row = item?.server;
      const id = row?.id ?? item?.id;
      if (!row || !id) continue;
      const existing = next[t][id];
      if (!existing || (row.updatedAt ?? 0) >= (existing.updatedAt ?? 0)) {
        next[t][id] = mergeRow(t, row, existing);
        applied++;
      }
    }
  }
  return { tables: next, applied };
}

/** Builds the /sync/push payload from dirty rows (only rows that still exist locally). */
export function buildPushPayload(tables, dirty) {
  const payload = {};
  let count = 0;
  for (const t of TABLES) {
    const ids = Object.keys(dirty?.[t] || {});
    if (!ids.length) continue;
    const rows = [];
    for (const id of ids) {
      const row = tables[t]?.[id];
      if (row) { rows.push(stripLocalForPush(t, row)); count++; }
    }
    if (rows.length) payload[t] = rows;
  }
  return { payload, count };
}

export function pendingCount(dirty) {
  let n = 0;
  for (const t of TABLES) n += Object.keys(dirty?.[t] || {}).length;
  return n;
}
