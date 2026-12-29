// Shared group chats: sharing a local group chat to the server, importing invitations, polling new messages
// and flushing the local outbox. Mirrors the Android SocialRepository behaviour.
import { messageText } from './util.js';

export function rosterForChat(store, chat) {
  return (chat.characterIds || []).map((id) => store.get('characters', id)).filter((c) => c && !c.deleted).map((c) => ({
    id: c.id, name: c.name || 'Character', description: (c.description || '').slice(0, 8000),
    personality: (c.personality || '').slice(0, 8000), pronouns: c.pronouns || 'none', greeting: (c.greeting || '').slice(0, 8000),
  }));
}

/** Shares a local group chat to the server (idempotent; the group id is the chat id). */
export async function shareChatToServer(client, store, chat) {
  const characters = rosterForChat(store, chat);
  if (!characters.length) throw new Error('Add at least one character to the chat before sharing it.');
  const name = (chat.title || '').trim() || characters.map((c) => c.name).join(' & ');
  const group = await client.createGroup({ id: chat.id, name, characters });
  store.updateChat(chat.id, { sharedGroupId: group.id, title: chat.title || group.name });
  return group;
}

function applyGroupMessages(store, chat, messages) {
  let added = 0;
  const sorted = [...(messages || [])].sort((a, b) => (a.seq || 0) - (b.seq || 0));
  for (const m of sorted) {
    if (!m?.id || !m.seq) continue;
    const existing = store.get('messages', m.id);
    if (existing) {
      if (existing.deleted) continue;
      // Fill in the shared sequence for messages we posted and the server acked under the same id.
      if (!existing.sharedSeq || existing.sharedSeq !== m.seq || existing.synced === false) {
        store.updateMessage(m.id, { sharedSeq: m.seq, senderName: m.senderName || existing.senderName, synced: true, sortIndex: m.seq, createdAt: m.createdAt || existing.createdAt });
      }
      continue;
    }
    store.addMessage(chat.id, {
      id: m.id, role: m.role === 'CHARACTER' ? 'CHARACTER' : 'USER', text: m.text, alternates: [m.text],
      characterId: m.characterId || null, sortIndex: m.seq, sharedSeq: m.seq, senderName: m.senderName || '',
      synced: true, createdAt: m.createdAt || Date.now(), touch: false,
    });
    added++;
  }
  if (added) store.touchChat(chat.id);
  return added;
}

/** Creates/updates the local mirror chat for a server group (characters keep the group's character ids). */
export function importGroupToLocal(store, group) {
  if (!group?.id) throw new Error('Missing group');
  for (const gc of group.characters || []) store.ensureGroupCharacter(gc);
  let chat = store.get('chats', group.id);
  const charIds = (group.characters || []).map((c) => c.id);
  if (!chat || chat.deleted) {
    chat = store.createChat({ id: group.id, characterIds: charIds, title: group.name || 'Group chat', sharedGroupId: group.id, withGreeting: false });
  } else {
    const patch = {};
    if (chat.sharedGroupId !== group.id) patch.sharedGroupId = group.id;
    if (!chat.title && group.name) patch.title = group.name;
    if (JSON.stringify(chat.characterIds || []) !== JSON.stringify(charIds) && charIds.length) patch.characterIds = charIds;
    if (Object.keys(patch).length) chat = store.updateChat(chat.id, patch);
  }
  const added = applyGroupMessages(store, chat, group.messages || []);
  return { chat: store.get('chats', group.id), added };
}

async function postSharedMessage(client, store, chat, msg) {
  const saved = await client.postGroupMessage(chat.sharedGroupId, {
    id: msg.id, role: msg.role === 'CHARACTER' ? 'CHARACTER' : 'USER', text: messageText(msg),
    ...(msg.role === 'CHARACTER' && msg.characterId ? { characterId: msg.characterId } : {}),
  });
  store.updateMessage(msg.id, {
    sharedSeq: saved.seq, senderName: saved.senderName || '', synced: true, sortIndex: saved.seq, createdAt: saved.createdAt || msg.createdAt,
  });
  return saved;
}

/**
 * One shared-chat sync pass: flush unsynced local messages (outbox) in order, then pull messages after the last
 * seen server sequence. Returns { sent, added }; throws on network/server errors (caller keeps polling).
 */
export async function syncSharedChat(client, store, chat) {
  if (!chat?.sharedGroupId) return { sent: 0, added: 0, skipped: true };
  let sent = 0;
  const outbox = Object.values(store.tables.messages || {})
    .filter((m) => m.chatId === chat.id && !m.deleted && m.synced === false)
    .sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0) || (a.sortIndex || 0) - (b.sortIndex || 0));
  for (const m of outbox) {
    await postSharedMessage(client, store, chat, m);
    sent++;
  }
  const current = store.get('chats', chat.id) || chat;
  const local = store.messagesFor(current.id);
  const since = local.reduce((a, m) => Math.max(a, m.sharedSeq || 0), 0);
  const res = await client.groupMessages(current.sharedGroupId, since);
  const added = applyGroupMessages(store, current, res?.items || []);
  return { sent, added, skipped: false };
}

/** Posts a newly created local message to the shared group right away; on failure it stays in the outbox. */
export async function sendSharedMessage(client, store, chat, msg) {
  try { await postSharedMessage(client, store, chat, msg); return { ok: true }; }
  catch (e) { return { ok: false, error: e }; }
}

export async function leaveSharedGroup(client, store, chat) {
  await client.leaveGroup(chat.sharedGroupId);
  store.updateChat(chat.id, { sharedGroupId: null });
}
