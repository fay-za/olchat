// Publishing local characters to the server's public directory (with avatar upload) and unpublishing.
import { charAvatar } from './util.js';

export function characterToPublicRow(character) {
  const avatar = charAvatar(character);
  const shortAvatar = typeof character.avatarUrl === 'string' && character.avatarUrl.length <= 600 && !character.avatarUrl.startsWith('data:') ? character.avatarUrl : null;
  const card = { ...(character.card || {}), tags: character.tags || [] };
  delete card.local; // never send browser-local bookkeeping to the public card
  if (avatar && !avatar.startsWith('data:image/')) { /* local blob URLs can't be uploaded; ignore */ }
  return {
    name: character.name, tagline: character.tagline || '', description: character.description || '', personality: character.personality || '',
    scenarioText: character.scenarioText || '', greeting: character.greeting || '', exampleDialogue: character.exampleDialogue || '',
    pronouns: character.pronouns || 'none', category: character.category || '', language: character.language || 'en', visibility: 'public',
    tags: character.tags || [], card, remixOfId: character.remixOfId || null,
    avatarUrl: avatar && avatar.startsWith('data:image/') ? avatar : shortAvatar,
  };
}

/**
 * Creates or updates the public copy of `character`; on a vanished public copy (404) creates a fresh one instead.
 * Stores the returned server id locally.
 */
export async function publishCharacter(client, store, character) {
  const row = characterToPublicRow(character);
  const serverId = character.card?.local?.serverId || null;
  let saved;
  if (serverId) {
    try { saved = await client.put(`/characters/${serverId}`, row); }
    catch (e) { if (e?.status === 404) saved = await client.post('/characters', row); else throw e; }
  } else {
    saved = await client.post('/characters', row);
  }
  store.updateCharacter(character.id, {
    serverId: saved.id,
    creatorId: client.user?.id ?? character.creatorId,
    creatorName: client.user?.username ?? character.creatorName,
  });
  return saved;
}

/** Removes the public copy from the server (a copy that is already gone counts as removed) and clears the link. */
export async function unpublishCharacter(client, store, character) {
  const serverId = character.card?.local?.serverId;
  if (serverId) {
    try { await client.del(`/characters/${serverId}`); }
    catch (e) { if (e?.status !== 404) throw e; }
  }
  store.updateCharacter(character.id, { serverId: null });
}
