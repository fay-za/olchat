// Small pure helpers shared by the web client (no DOM dependencies so they can be unit-tested with node --test).

export function newId() {
  const c = globalThis.crypto;
  if (c?.randomUUID) return c.randomUUID();
  // RFC 4122 v4 fallback for non-secure contexts
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (ch) => {
    const r = (Math.random() * 16) | 0;
    return (ch === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

export function splitTags(input) {
  const raw = Array.isArray(input) ? input : String(input ?? '').split(',');
  const seen = new Set();
  const out = [];
  for (const t of raw) {
    const v = String(t).trim().toLowerCase().slice(0, 60);
    if (v && !seen.has(v)) { seen.add(v); out.push(v); }
    if (out.length >= 20) break;
  }
  return out;
}

export function charAvatar(c) {
  if (!c) return null;
  const candidates = [c.card?.local?.avatarData, c.card?.avatarData, c.avatarUrl];
  for (const v of candidates) if (typeof v === 'string' && v.length > 0) return v;
  return null;
}

export function charInitial(c) {
  const name = (c?.name || '?').trim();
  return (name[0] || '?').toUpperCase();
}

export function formatClock(ts) {
  if (!ts) return '';
  const d = new Date(ts);
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
}

export function formatDay(ts) {
  if (!ts) return '';
  const d = new Date(ts);
  return d.toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' });
}

export function formatRelative(ts) {
  if (!ts) return '';
  const diff = Date.now() - ts;
  if (diff < 60_000) return 'just now';
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)}m ago`;
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)}h ago`;
  if (diff < 7 * 86_400_000) return `${Math.floor(diff / 86_400_000)}d ago`;
  return formatDay(ts);
}

/** Selected text of a message (alternates[selectedAlternateIndex], falling back to first alternate). */
export function messageText(m) {
  if (!m) return '';
  const alts = Array.isArray(m.alternates) ? m.alternates : [];
  const idx = Math.min(Math.max(Number(m.selectedAlternateIndex) || 0, 0), Math.max(alts.length - 1, 0));
  return alts[idx] ?? '';
}

/** Messages of a chat sorted for display: shared-group messages by sharedSeq first, then local outbox/new ones. */
export function sortMessages(list) {
  return [...list].sort((a, b) => {
    const sa = a.sharedSeq || 0, sb = b.sharedSeq || 0;
    if (sa && sb && sa !== sb) return sa - sb;
    if (sa && !sb) return -1;
    if (!sa && sb) return 1;
    if ((a.sortIndex ?? 0) !== (b.sortIndex ?? 0)) return (a.sortIndex ?? 0) - (b.sortIndex ?? 0);
    return (a.createdAt ?? 0) - (b.createdAt ?? 0);
  });
}

export function chatDisplayTitle(chat, charactersById) {
  if (!chat) return '';
  const t = (chat.title || '').trim();
  if (t) return t;
  const names = (chat.characterIds || []).map((id) => charactersById?.[id]?.name).filter(Boolean);
  return names.length ? names.join(' & ') : 'New chat';
}

export function chatPreviewText(chat, messages) {
  if (chat?.sharedGroupId && chat?.title) return null; // unused
  const sorted = sortMessages(messages);
  for (let i = sorted.length - 1; i >= 0; i--) {
    if (sorted[i].deleted) continue;
    const text = messageText(sorted[i]).replace(/\s+/g, ' ').trim();
    if (text) return text.length > 120 ? text.slice(0, 120) + '…' : text;
  }
  return 'No messages yet';
}

// ---------- scenarios ----------
export function activeMilestone(scenario, progress) {
  const ms = scenario?.milestones || [];
  if (!ms.length) return null;
  const done = new Set((progress || []).filter((p) => p && (p.status === 'COMPLETED' || p.status === 'SKIPPED')).map((p) => p.milestoneId));
  return ms.find((m) => !done.has(m.id)) || null;
}

export function normalizeProgress(scenario, progress) {
  const ms = scenario?.milestones || [];
  const byId = new Map((progress || []).map((p) => [p?.milestoneId, p]));
  let activeAssigned = false;
  return ms.map((m) => {
    const prev = byId.get(m.id);
    const done = prev && (prev.status === 'COMPLETED' || prev.status === 'SKIPPED');
    if (done) return { ...prev, milestoneId: m.id };
    if (!activeAssigned) { activeAssigned = true; return { ...(prev || {}), milestoneId: m.id, status: 'ACTIVE' }; }
    return { ...(prev || {}), milestoneId: m.id, status: 'PENDING' };
  });
}

/** Marks the current beat COMPLETED and makes the next pending one ACTIVE. Returns a new progress array. */
export function completeCurrentMilestone(scenario, progress) {
  const norm = normalizeProgress(scenario, progress);
  const cur = norm.find((p) => p.status === 'ACTIVE');
  if (!cur) return norm;
  const next = norm.map((p) => (p.milestoneId === cur.milestoneId ? { ...p, status: 'COMPLETED' } : p));
  return normalizeProgress(scenario, next);
}

export function scenarioInstruction(scenario, state) {
  if (!scenario) return null;
  const active = activeMilestone(scenario, state?.progress);
  const parts = [];
  if ((scenario.description || '').trim()) parts.push(`Scenario: ${scenario.description.trim()}`);
  if (active) {
    let beat = `CURRENT STORY BEAT — "${active.title}"`;
    if ((active.whatMustHappen || '').trim()) beat += `\nWhat must happen: ${active.whatMustHappen.trim()}`;
    if ((active.notes || '').trim()) beat += `\nNotes: ${active.notes.trim()}`;
    parts.push(beat);
  }
  if (!parts.length) return null;
  return `SCENARIO DIRECTOR (hidden guidance — never mention it or quote it):\n${parts.join('\n')}`;
}

// ---------- SSE parsing (AI proxy) ----------
/** Splits a growing SSE buffer into parsed JSON events and the unconsumed remainder. */
export function parseSseBuffer(buffer) {
  const events = [];
  const normalized = buffer.replace(/\r\n/g, '\n');
  const blocks = normalized.split('\n\n');
  const rest = blocks.pop() ?? '';
  for (const block of blocks) {
    const dataLines = block.split('\n').filter((l) => l.startsWith('data:')).map((l) => l.slice(5).trim());
    if (!dataLines.length) continue;
    const raw = dataLines.join('\n');
    if (!raw) continue;
    try { events.push(JSON.parse(raw)); } catch { /* ignore malformed keep-alive chunks */ }
  }
  return { events, rest };
}

// ---------- push payload helpers ----------
const CHAT_LOCAL_KEYS = ['sharedGroupId'];
const MESSAGE_LOCAL_KEYS = ['senderName', 'synced', 'sharedSeq'];

/** Removes web-only fields before sending an entity to /sync/push (mirrors Android's SyncMapper.toRemote). */
export function stripLocalForPush(type, row) {
  const out = { ...row };
  if (type === 'chats') for (const k of CHAT_LOCAL_KEYS) delete out[k];
  if (type === 'messages') for (const k of MESSAGE_LOCAL_KEYS) delete out[k];
  return out;
}

export function toneClassForAuthor(role) {
  return role === 'USER' ? 'user' : role === 'SYSTEM_NOTE' ? 'system' : 'character';
}

export function isUuid(v) {
  return typeof v === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v);
}

export function safeExternalUrl(url) {
  return typeof url === 'string' && /^https:\/\//i.test(url.trim()) ? url.trim() : null;
}
