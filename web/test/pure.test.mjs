import test from 'node:test';
import assert from 'node:assert/strict';
import { buildPrompt, buildChatHistory, formatRuleText, parsePronouns, aiPayload, shortName } from '../src/lib/prompt.js';
import { parseSseBuffer, sortMessages, completeCurrentMilestone, activeMilestone, normalizeProgress, scenarioInstruction, splitTags, chatDisplayTitle, messageText, stripLocalForPush } from '../src/lib/util.js';
import { mergePull, mergeConflicts, buildPushPayload, emptyTables, pendingCount } from '../src/lib/sync.js';
import { normalizeServerUrl, OLChatClient, ApiError } from '../src/lib/api.js';
import { resolveAiSettings, aiConfigProblem, newAiConfig, emptyAiState, providerInfo } from '../src/lib/config.js';
import { characterToPublicRow } from '../src/lib/publishing.js';
import { DataStore } from '../src/lib/store.js';
import { importGroupToLocal, syncSharedChat, shareChatToServer, leaveSharedGroup } from '../src/lib/shared.js';

test('prompt builder mirrors the Android section order and format rule', () => {
  const character = { id: 'c1', name: 'Mira', description: 'A librarian.', personality: 'Teasing.', scenarioText: 'Rainy night.', exampleDialogue: 'Ex.', pronouns: 'she/her' };
  const built = buildPrompt({
    character, persona: { name: 'Alex', description: 'A traveller.' }, pinned: ['She hates thunder', ' '],
    summary: 'They met yesterday.', globalFormatRuleEnabled: true, scenarioInstruction: scenarioInstruction({ description: 'Find the book', milestones: [{ id: 'm1', title: 'Search', whatMustHappen: 'Look around', notes: 'Quietly' }] }, null),
    history: [{ role: 'user', content: 'Hi' }, { role: 'assistant', content: 'Hello' }, { role: 'user', content: '   ' }],
  });
  assert.deepEqual(built.messages.map((m) => m.role), ['system', 'user', 'assistant']);
  const sys = built.systemPrompt;
  const order = ['You are Mira.', 'THE USER', 'PINNED MEMORIES', 'She hates thunder', 'SUMMARY OF EARLIER CONVERSATION', 'MESSAGE FORMAT RULE', 'SCENARIO DIRECTOR', 'CURRENT STORY BEAT — "Search"', 'What must happen: Look around'];
  let pos = -1;
  for (const piece of order) { const i = sys.indexOf(piece); assert.ok(i > pos, `expected "${piece}" after index ${pos} (got ${i})`); pos = i; }
  assert.ok(!sys.includes('undefined'));
  assert.match(sys, /Mira picks up her pen/);
  assert.match(sys, /she\/her/);
  assert.match(sys, /using "Mira" or pronouns instead of repeating the name/);
  // format rule off, no persona/pins/summary/scenario
  const bare = buildPrompt({ character, globalFormatRuleEnabled: false });
  assert.ok(!bare.systemPrompt.includes('MESSAGE FORMAT RULE'));
  assert.ok(!bare.systemPrompt.includes('THE USER'));
  assert.equal(bare.messages.length, 1);
  // character-level override wins
  const overridden = buildPrompt({ character: { ...character, card: { local: { formatRuleEnabled: false } } }, globalFormatRuleEnabled: true });
  assert.ok(!overridden.systemPrompt.includes('MESSAGE FORMAT RULE'));
  // group chat adds the participant list and group note
  const group = buildPrompt({ character, others: [{ name: 'Theo', description: 'A guard.' }] });
  assert.match(group.systemPrompt, /GROUP CHAT/);
  assert.match(group.systemPrompt, /Other participants in this group chat:\n- Theo: A guard\./);
  assert.match(group.systemPrompt, /This is a group chat/);
  assert.deepEqual(parsePronouns('they/them'), { subject: 'they', possessive: 'their' });
  assert.deepEqual(parsePronouns('none'), { subject: null, possessive: null });
  assert.match(formatRuleText('Mira', ''), /Pronouns: none are set for Mira/);
  assert.match(formatRuleText('Mira', ''), /you may also use pronouns that fit the character's description/);
  assert.match(formatRuleText('Mira', ''), /\*Mira picks up a pen and smiles softly\.\*/);
  assert.match(formatRuleText('Mira', 'he/him'), /picks up his pen/);
  assert.match(formatRuleText('Mira', 'they/them'), /\*They step closer\.\*/);
  const longName = formatRuleText('Mira Nightshade', 'she/her');
  assert.match(longName, /\*Mira picks up her pen/);
  assert.match(longName, /Mira Nightshade can be called just "Mira" \(first name\)/);
  assert.ok(!longName.includes('*Mira Nightshade picks up'));
  assert.equal(shortName('Mira Nightshade'), 'Mira');
  assert.equal(shortName('Dr. Mira Vane'), 'Mira');
  assert.equal(shortName('Professor Wren'), 'Wren');
  assert.equal(shortName('Aria'), 'Aria');
});

test('chat history prefixes group speakers and other members of shared chats', () => {
  const chat = { characterIds: ['c1', 'c2'], sharedGroupId: 'g1' };
  const charactersById = { c1: { id: 'c1', name: 'Mira' }, c2: { id: 'c2', name: 'Theo' } };
  const messages = [
    { id: 'm1', role: 'USER', alternates: ['Hello'], selectedAlternateIndex: 0, senderName: 'me' },
    { id: 'm2', role: 'CHARACTER', characterId: 'c1', alternates: ['Hi there'], selectedAlternateIndex: 0 },
    { id: 'm3', role: 'USER', alternates: ['Hey Mira'], selectedAlternateIndex: 0, senderName: 'bob', sharedSeq: 5 },
    { id: 'm4', role: 'CHARACTER', characterId: 'c2', alternates: ['Alt one', 'Alt two'], selectedAlternateIndex: 1 },
    { id: 'm5', role: 'SYSTEM_NOTE', alternates: ['note'], selectedAlternateIndex: 0 },
    { id: 'm6', role: 'CHARACTER', characterId: 'c1', alternates: [''], selectedAlternateIndex: 0 },
    { id: 'm7', role: 'USER', alternates: ['deleted'], selectedAlternateIndex: 0, deleted: true },
  ];
  const history = buildChatHistory({ chat, messages, charactersById, targetCharacter: charactersById.c1, currentUser: 'me' });
  assert.deepEqual(history, [
    { role: 'user', content: 'Hello' },
    { role: 'assistant', content: 'Mira: Hi there' },
    { role: 'user', content: 'bob: Hey Mira' },
    { role: 'assistant', content: 'Theo: Alt two' },
  ]);
  const oneOnOne = buildChatHistory({
    chat: { characterIds: ['c1'] }, charactersById, targetCharacter: charactersById.c1, currentUser: 'me',
    messages: [{ role: 'USER', alternates: ['Hi'], selectedAlternateIndex: 0 }, { role: 'CHARACTER', characterId: 'c1', alternates: ['Hello'], selectedAlternateIndex: 0 }],
  });
  assert.deepEqual(oneOnOne, [{ role: 'user', content: 'Hi' }, { role: 'assistant', content: 'Hello' }]);
});

test('SSE parser handles split chunks, CRLF and malformed events', () => {
  let buf = 'data: {"type":"delta","text":"Hel"}\n\ndata: {"type":"del';
  let r = parseSseBuffer(buf);
  assert.deepEqual(r.events, [{ type: 'delta', text: 'Hel' }]);
  buf = r.rest + 'ta","text":"lo"}\r\n\r\n: keepalive\n\ndata: not-json\n\ndata: [DONE]\n\n';
  r = parseSseBuffer(buf);
  assert.deepEqual(r.events, [{ type: 'delta', text: 'lo' }]); // non-JSON data lines (e.g. [DONE], keepalive garbage) are ignored
  assert.equal(r.rest, '');
});

test('message sorting puts shared seq in order and local outbox after, then by sortIndex', () => {
  const sorted = sortMessages([
    { id: 'c', sharedSeq: 0, sortIndex: 9 },
    { id: 'a', sharedSeq: 2, sortIndex: 2 },
    { id: 'b', sharedSeq: 1, sortIndex: 1 },
    { id: 'd', sharedSeq: 0, sortIndex: 3 },
    { id: 'e', sharedSeq: 3, sortIndex: 1 },
  ]);
  assert.deepEqual(sorted.map((m) => m.id), ['b', 'a', 'e', 'd', 'c']);
  assert.equal(messageText({ alternates: ['a', 'b'], selectedAlternateIndex: 5 }), 'b');
  assert.equal(messageText(null), '');
  assert.equal(chatDisplayTitle({ title: '', characterIds: ['c1', 'c2'] }, { c1: { name: 'Mira' }, c2: { name: 'Theo' } }), 'Mira & Theo');
  assert.equal(chatDisplayTitle({ title: 'Custom' }, {}), 'Custom');
  assert.deepEqual(splitTags('Fantasy, romance , FANTASY, , x'.repeat(1)), ['fantasy', 'romance', 'x']);
  assert.equal(splitTags(Array.from({ length: 30 }, (_, i) => `t${i}`)).length, 20);
});

test('scenario progress: active beat, completion and hidden instruction text', () => {
  const scenario = { description: 'A heist.', milestones: [{ id: 'm1', title: 'Plan', whatMustHappen: 'Meet the crew', notes: 'In a tavern' }, { id: 'm2', title: 'Execute', whatMustHappen: 'Break in' }] };
  assert.equal(activeMilestone(scenario, []).id, 'm1');
  const norm = normalizeProgress(scenario, []);
  assert.deepEqual(norm.map((p) => p.status), ['ACTIVE', 'PENDING']);
  const after = completeCurrentMilestone(scenario, norm);
  assert.deepEqual(after.map((p) => [p.milestoneId, p.status]), [['m1', 'COMPLETED'], ['m2', 'ACTIVE']]);
  assert.equal(activeMilestone(scenario, after).id, 'm2');
  const done = completeCurrentMilestone(scenario, after);
  assert.equal(activeMilestone(scenario, done), null);
  assert.deepEqual(completeCurrentMilestone(scenario, done), done);
  const text = scenarioInstruction(scenario, null);
  assert.match(text, /SCENARIO DIRECTOR/); assert.match(text, /"Plan"/); assert.match(text, /In a tavern/);
  assert.equal(scenarioInstruction(null, null), null);
  assert.equal(scenarioInstruction({ milestones: [] }, null), null);
});

test('sync merge: LWW, tombstones, chat deletion cascade, conflicts and push payload', () => {
  const local = emptyTables();
  local.characters.c1 = { id: 'c1', name: 'Old', updatedAt: 100 };
  local.chats.ch1 = { id: 'ch1', title: 'T', updatedAt: 100, sharedGroupId: 'g1' };
  local.messages.m1 = { id: 'm1', chatId: 'ch1', alternates: ['hi'], updatedAt: 100, senderName: 'me', synced: true, sharedSeq: 4 };
  local.messages.m2 = { id: 'm2', chatId: 'ch1', alternates: ['del'], updatedAt: 100 };
  const pull = {
    characters: [
      { id: 'c1', name: 'Newer', updatedAt: 200 },           // applied
      { id: 'c1', name: 'Older', updatedAt: 150 },           // ignored (second copy older)
      { id: 'c2', name: 'Fresh', updatedAt: 50 },            // new row
      { id: 'c3', name: 'Deleted', updatedAt: 300, deleted: true }, // tombstone row for unknown id: skipped
    ],
    personas: [], scenarios: [],
    chats: [{ id: 'ch1', title: 'Server title', updatedAt: 150, card: undefined }],
    messages: [{ id: 'm1', chatId: 'ch1', alternates: ['remote'], selectedAlternateIndex: 0, updatedAt: 120 }],
    pinnedMemories: [], chatScenarioStates: [],
    tombstones: [{ entityType: 'messages', entityId: 'm2', updatedAt: 150 }, { entityType: 'characters', entityId: 'c1', updatedAt: 120 }, { entityType: 'unknown', entityId: 'x', updatedAt: 999 }],
  };
  const res = mergePull(local, pull);
  assert.equal(res.tables.characters.c1.name, 'Newer');
  assert.notEqual(res.tables.characters.c1.deleted, true); // tombstone at 120 is older than the row (newer edits resurrect it)
  assert.equal(res.tables.characters.c2.name, 'Fresh');
  assert.equal(res.tables.characters.c3, undefined);
  assert.equal(res.tables.chats.ch1.title, 'Server title');
  assert.equal(res.tables.chats.ch1.sharedGroupId, 'g1');
  assert.equal(res.tables.messages.m1.alternates[0], 'remote');
  assert.equal(res.tables.messages.m1.senderName, 'me');
  assert.equal(res.tables.messages.m1.sharedSeq, 4);
  assert.equal(res.tables.messages.m2.deleted, true);
  assert.equal(local.characters.c1.name, 'Old'); // input not mutated

  // chat tombstone clears its messages
  const pulled2 = mergePull(res.tables, { chats: [{ id: 'ch1', title: 'T', updatedAt: 500, deleted: true }], tombstones: [] });
  assert.equal(pulled2.tables.messages.m1, undefined);

  // conflicts: server row at least as new wins
  const conf = mergeConflicts({ ...emptyTables(), characters: { c1: { id: 'c1', name: 'Mine', updatedAt: 100 } } }, { characters: [{ id: 'c1', server: { id: 'c1', name: 'Theirs', updatedAt: 100 } }] });
  assert.equal(conf.tables.characters.c1.name, 'Theirs');
  const confOlder = mergeConflicts({ ...emptyTables(), characters: { c1: { id: 'c1', name: 'Mine', updatedAt: 200 } } }, { characters: [{ id: 'c1', server: { id: 'c1', name: 'Theirs', updatedAt: 100 } }] });
  assert.equal(confOlder.tables.characters.c1.name, 'Mine');

  // push payload strips web-only fields and skips missing rows
  const tables = {
    ...emptyTables(),
    chats: { ch1: { id: 'ch1', title: 'T', sharedGroupId: 'g1', updatedAt: 5 } },
    messages: { m1: { id: 'm1', chatId: 'ch1', alternates: ['hi'], senderName: 'me', synced: false, sharedSeq: 0, updatedAt: 5 } },
  };
  const { payload, count } = buildPushPayload(tables, { chats: { ch1: 5, gone: 5 }, messages: { m1: 5 } });
  assert.equal(count, 2);
  assert.equal(payload.chats[0].sharedGroupId, undefined);
  assert.deepEqual(payload.messages[0], { id: 'm1', chatId: 'ch1', alternates: ['hi'], updatedAt: 5 });
  assert.equal(pendingCount({ chats: { a: 1 }, messages: { b: 1, c: 1 } }), 3);
  assert.equal(stripLocalForPush('chats', { sharedGroupId: 'x', title: 't' }).sharedGroupId, undefined);
});

test('server URL normalization and client session refresh flow', async () => {
  assert.equal(normalizeServerUrl('/olchat-api', 'https://spacegd.online'), 'https://spacegd.online/olchat-api');
  assert.equal(normalizeServerUrl('spacegd.online/olchat-api/', 'https://x'), 'https://spacegd.online/olchat-api');
  assert.equal(normalizeServerUrl('http://192.168.1.5:8787/olchat-api', 'https://x'), 'http://192.168.1.5:8787/olchat-api');
  assert.throws(() => normalizeServerUrl('ftp://x', 'https://x'), /https/);

  const calls = [];
  let refreshCount = 0;
  const responses = [
    // first request -> 401
    () => new Response(JSON.stringify({ error: { code: 'expired', message: 'expired' } }), { status: 401 }),
    // refresh
    () => { refreshCount++; return new Response(JSON.stringify({ user: { id: 'u1', username: 'alice' }, accessToken: 'new-access', refreshToken: 'new-refresh' }), { status: 200 }); },
    // retried request
    () => new Response(JSON.stringify({ ok: true, seen: calls[calls.length - 1].headers.Authorization }), { status: 200 }),
  ];
  const storeMap = new Map();
  const storage = { getItem: (k) => storeMap.get(k) ?? null, setItem: (k, v) => storeMap.set(k, v), removeItem: (k) => storeMap.delete(k) };
  storage.setItem('olchat_web_server', 'https://example.test/olchat-api');
  storage.setItem('olchat_web_session', JSON.stringify({ user: { id: 'u1', username: 'alice' }, accessToken: 'old', refreshToken: 'old-refresh' }));
  const client = new OLChatClient({
    storage, origin: 'https://example.test',
    fetchImpl: async (url, init = {}) => { calls.push({ url, ...init }); return responses.shift()(); },
  });
  let authEvents = 0; client.onAuthChange = () => { authEvents++; };
  const result = await client.get('/me');
  assert.equal(result.ok, true);
  assert.equal(result.seen, 'Bearer new-access');
  assert.equal(refreshCount, 1);
  assert.equal(calls[0].url, 'https://example.test/olchat-api/me');
  assert.equal(calls[1].url, 'https://example.test/olchat-api/auth/refresh');
  assert.equal(client.session.refreshToken, 'new-refresh');
  assert.ok(authEvents >= 1);

  // chatStream parses SSE deltas, returns error events as ApiError with partial text, handles done
  const makeClient = (chunks) => {
    const c = new OLChatClient({ storage, origin: 'https://example.test', fetchImpl: async () => new Response(new ReadableStream({
      start(ctrl) { for (const ch of chunks) ctrl.enqueue(new TextEncoder().encode(ch)); ctrl.close(); },
    }), { status: 200, headers: { 'content-type': 'text/event-stream' } }) });
    return c;
  };
  const deltas = [];
  const ok = await makeClient(['data: {"type":"delta","text":"Hel"}\n\n', 'data: {"type":"delta","text":"lo"}\n\ndata: {"type":"done"}\n\n']).chatStream({}, { onDelta: (d) => deltas.push(d) });
  assert.equal(ok.text, 'Hello'); assert.deepEqual(deltas, ['Hel', 'lo']);
  await assert.rejects(() => makeClient(['data: {"type":"delta","text":"Part"}\n\ndata: {"type":"error","status":401,"kind":"auth","message":"Bad key"}\n\n']).chatStream({}), (e) => e instanceof ApiError && e.status === 401 && e.code === 'auth' && e.partial === 'Part');
});

test('AI config resolution and public character payload', () => {
  const c1 = newAiConfig({ name: 'OpenAI', provider: 'openai', apiKey: 'sk-1', model: 'gpt-x' });
  const c2 = newAiConfig({ name: 'Ollama', provider: 'ollama', model: '' });
  assert.equal(c2.model, 'llama3.1');
  const state = { configs: [c1, c2], defaultId: c1.id };
  assert.equal(resolveAiSettings(state, null, null).id, c1.id);
  assert.equal(resolveAiSettings(state, { id: 'ch', card: { local: { defaultProviderConfigId: c2.id } } }, null).id, c2.id);
  assert.equal(resolveAiSettings(state, null, { providerConfigId: c2.id, model: 'override' }).model, 'override');
  assert.equal(resolveAiSettings(emptyAiState(), null, null), null);
  assert.match(aiConfigProblem(null), /No AI provider/);
  assert.match(aiConfigProblem({ provider: 'openai', apiKey: '', model: 'm' }), /API key/);
  assert.match(aiConfigProblem({ provider: 'openai_compatible', apiKey: '', model: 'm', baseUrl: '' }), /base URL/);
  assert.equal(aiConfigProblem({ provider: 'openai', apiKey: 'k', model: 'm' }), null);
  assert.equal(providerInfo('unknown').id, 'openai');

  const row = characterToPublicRow({
    name: 'Mira', tagline: 't', description: 'd', personality: 'p', scenarioText: 's', greeting: 'g', exampleDialogue: 'e', pronouns: 'she/her',
    category: 'Fantasy', language: 'en', tags: ['magic'], avatarUrl: null, remixOfId: null,
    card: { tags: ['magic'], avatarData: 'data:image/jpeg;base64,OLD', local: { avatarData: 'data:image/jpeg;base64,NEW', serverId: 'x', isFavorite: true } },
  });
  assert.equal(row.visibility, 'public');
  assert.equal(row.avatarUrl, 'data:image/jpeg;base64,NEW');
  assert.equal(row.card.local, undefined);
  assert.equal(row.card.tags[0], 'magic');
});

test('DataStore CRUD, greetings, latest chat, alternates, memories and sync with a fake client', async () => {
  const store = new DataStore();
  const me = { id: 'u1', username: 'alice' };
  const mira = store.createCharacter({ name: 'Mira', greeting: 'Hello there.', tags: 'fantasy, magic', description: 'Librarian' }, me);
  assert.equal(mira.creatorId, 'u1');
  assert.equal(mira.card.tags.length, 2);
  assert.equal(store.dirtyCount(), 1);
  const updated = store.updateCharacter(mira.id, { name: 'Mira II' });
  assert.ok(updated.updatedAt > mira.updatedAt);
  assert.equal(store.get('characters', mira.id).name, 'Mira II');

  const chat = store.createChat({ characterIds: [mira.id] });
  const msgs = store.messagesFor(chat.id);
  assert.equal(msgs.length, 1);
  assert.equal(msgs[0].role, 'CHARACTER');
  assert.equal(msgs[0].alternates[0], 'Hello there.');
  assert.equal(store.latestChatForCharacter(mira.id).id, chat.id);

  const userMsg = store.addMessage(chat.id, { role: 'USER', text: 'Hi' });
  assert.equal(userMsg.sortIndex, 2);
  const reply = store.addMessage(chat.id, { role: 'CHARACTER', text: 'One', characterId: mira.id });
  store.updateMessage(reply.id, { alternates: ['One', 'Two'], selectedAlternateIndex: 1 });
  assert.equal(messageText(store.get('messages', reply.id)), 'Two');
  const pin = store.addPinned(chat.id, 'Likes tea');
  assert.equal(store.pinnedFor(chat.id).length, 1);
  store.deletePinned(pin.id);
  assert.equal(store.pinnedFor(chat.id).length, 0);

  // import public character creates a private copy linked by sourceId, deduplicated
  const remote = { id: 'r1', name: 'Theo', greeting: 'Yo', creatorName: 'bob', card: { avatarData: 'data:image/jpeg;base64,AAA' }, tags: ['guard'] };
  const copy = store.importRemoteCharacter(remote);
  assert.notEqual(copy.id, 'r1'); assert.equal(copy.visibility, 'private'); assert.equal(copy.card.local.sourceId, 'r1');
  assert.equal(store.importRemoteCharacter(remote).id, copy.id);
  assert.equal(store.chats().length, 1);
  // own published character: the local library copy linked by card.local.serverId is reused (no duplicate import),
  // and Discover's localForRemote matches it by serverId even though its sourceType is LOCAL.
  const ownLocal = store.updateCharacter(mira.id, { serverId: 'pub-own-1' });
  const ownRemote = { id: 'pub-own-1', name: 'Mira II', visibility: 'public', tags: ['fantasy'], creatorName: 'alice' };
  assert.equal(store.importRemoteCharacter(ownRemote).id, ownLocal.id);
  assert.equal(store.list('characters').length, 2); // mira + imported Theo copy: no duplicate row for own published copy

  // scenario state
  const sc = store.createScenario({ title: 'Quest', description: 'Find it', milestones: [{ title: 'Start', whatMustHappen: 'Begin' }, { title: 'End', whatMustHappen: 'Finish' }] });
  const chatWithScenario = store.updateChat(chat.id, { scenarioId: sc.id });
  store.ensureScenarioState(chatWithScenario);
  assert.match(store.scenarioInstructionFor(chatWithScenario), /"Start"/);
  store.completeCurrentBeat(chat.id);
  assert.match(store.scenarioInstructionFor(store.get('chats', chat.id)), /"End"/);

  // sync with a fake client
  const pushed = [];
  let goneEntityId = '';
  const serverT = 5000;
  const serverChar = { id: 'srv-1', name: 'From phone', visibility: 'private', tags: [], card: { local: { sourceType: 'LOCAL' } }, createdAt: 10, updatedAt: 4000 };
  const fakeClient = {
    session: { accessToken: 't', refreshToken: 'r', user: me },
    async post(path, body) {
      pushed.push({ path, body });
      // conflict on our first chat: server has a newer title
      return { serverTime: serverT, applied: {}, conflicts: { chats: [{ id: chat.id, server: { ...store.get('chats', chat.id), title: 'Server wins', updatedAt: Date.now() + 100000 } }] }, rejected: {} };
    },
    async get(path) {
      pushed.push({ path });
      return {
        serverTime: serverT,
        characters: [serverChar],
        personas: [], scenarios: [],
        chats: [{ id: 'new-chat', title: 'New from phone', characterIds: [], createdAt: 1, updatedAt: 4500 }],
        messages: [{ id: 'm-phone', chatId: 'new-chat', role: 'USER', sortIndex: 1, alternates: ['yo'], selectedAlternateIndex: 0, alternateMeta: [], createdAt: 1, updatedAt: 4600 }],
        pinnedMemories: [], chatScenarioStates: [], likes: [], appearance: [],
        tombstones: [{ entityType: 'characters', entityId: goneEntityId, updatedAt: 4700 }],
      };
    },
  };
  // seed a local 'gone' char to be removed by the tombstone
  const gone = store.createCharacter({ name: 'Gone' }, me);
  goneEntityId = gone.id;
  // manually mark it synced/old so tombstone removes it: make updatedAt smaller than tombstone
  store.tables.characters[gone.id].updatedAt = 100;
  const before = store.dirtyCount();
  assert.ok(before > 0);
  const res = await store.sync(fakeClient);
  assert.equal(res.error, null);
  assert.equal(res.pushed, before);
  assert.equal(pushed[0].path, '/sync/push');
  assert.ok(Array.isArray(pushed[0].body.characters));
  assert.equal(pushed[0].body.messages[0].synced, undefined); // local-only fields stripped
  assert.equal(pushed[1].path, '/sync/pull?since=0');
  assert.equal(store.dirtyCount(), 0);
  assert.equal(store.meta.lastSyncAt, 5000);
  assert.equal(store.get('characters', 'srv-1').name, 'From phone');
  assert.equal(store.get('chats', chat.id).title, 'Server wins');
  assert.equal(store.get('chats', 'new-chat').title, 'New from phone');
  assert.equal(store.get('messages', 'm-phone').alternates[0], 'yo');
  assert.equal(store.get('characters', gone.id).deleted, true);
  // a second sync with no dirty rows skips the push and pulls since=5000
  pushed.length = 0;
  const res2 = await store.sync(fakeClient);
  assert.equal(res2.pushed, 0);
  assert.equal(pushed[0].path, '/sync/pull?since=5000');

  // restores from serialized state
  const restored = new DataStore(JSON.parse(JSON.stringify(store.serialize())));
  assert.equal(restored.get('chats', 'new-chat').title, 'New from phone');
  assert.deepEqual(restored.meta.lastSyncAt, 5000);
});

test('shared groups: share, import, outbox flush and poll, leave', async () => {
  const store = new DataStore();
  const me = { id: 'u1', username: 'alice' };
  const c1 = store.createCharacter({ name: 'Mira', greeting: 'Hi' }, me);
  const c2 = store.createCharacter({ name: 'Theo' }, me);
  const chat = store.createChat({ characterIds: [c1.id, c2.id], title: 'Duo' });
  let group = { id: chat.id, name: 'Duo', ownerId: me.id, members: [{ id: me.id, username: 'alice', role: 'owner' }], characters: [{ id: c1.id, name: 'Mira', description: 'x', personality: 'y', pronouns: 'she/her', greeting: 'Hi' }, { id: c2.id, name: 'Theo', description: '', personality: '', pronouns: 'none', greeting: '' }], messages: [] };
  const calls = [];
  const client = {
    async createGroup(body) { calls.push(['createGroup', body]); return { ...group, name: body.name }; },
    async postGroupMessage(groupId, body) { calls.push(['post', groupId, body]); return { id: body.id, seq: 7, senderName: 'alice', role: body.role, characterId: body.characterId ?? null, text: body.text, createdAt: 1234 }; },
    async groupMessages(groupId, since) { calls.push(['poll', groupId, since]); return { items: [{ id: 'm-remote', seq: 8, role: 'USER', senderName: 'bob', characterId: null, text: 'Hey all', createdAt: 2000 }, { id: 'm-char', seq: 9, role: 'CHARACTER', senderName: 'Mira', characterId: c1.id, text: 'Welcome', createdAt: 2100 }] }; },
    async leaveGroup(groupId) { calls.push(['leave', groupId]); },
  };
  const shared = await shareChatToServer(client, store, chat);
  assert.equal(shared.id, chat.id);
  assert.equal(store.get('chats', chat.id).sharedGroupId, chat.id);
  assert.equal(calls[0][1].characters.length, 2);

  // outbox message is posted and gets the server sequence + sender
  const out = store.addMessage(chat.id, { role: 'USER', text: 'hello', senderName: 'alice', synced: false });
  const r = await syncSharedChat(client, store, store.get('chats', chat.id));
  assert.equal(r.sent, 1);
  assert.equal(r.added, 2);
  assert.equal(store.get('messages', out.id).synced, true);
  assert.equal(store.get('messages', out.id).sharedSeq, 7);
  assert.equal(store.get('messages', 'm-remote').senderName, 'bob');
  assert.equal(store.get('messages', 'm-char').role, 'CHARACTER');
  assert.equal(calls.find((c) => c[0] === 'poll')[2], 7);
  // ordering uses sharedSeq: outbox(7), friend(8), char(9) ... plus earlier local messages without seq
  const seqs = store.messagesFor(chat.id).filter((m) => m.sharedSeq).map((m) => m.sharedSeq);
  assert.deepEqual(seqs, [7, 8, 9]);

  // importing on a friend's device creates the private characters with the SAME ids, the mirror chat and history
  const bobStore = new DataStore();
  const imported = importGroupToLocal(bobStore, { ...group, members: [...group.members, { id: 'u2', username: 'bob', role: 'member' }], messages: [{ id: 'm1', seq: 1, role: 'USER', senderName: 'alice', characterId: null, text: 'Hi', createdAt: 100 }, { id: 'm2', seq: 2, role: 'CHARACTER', senderName: 'Mira', characterId: c1.id, text: 'Hello!', createdAt: 200 }] });
  assert.equal(imported.added, 2);
  assert.equal(imported.chat.id, group.id);
  assert.equal(imported.chat.sharedGroupId, group.id);
  assert.equal(bobStore.get('characters', c1.id).visibility, 'private');
  assert.equal(bobStore.get('characters', c2.id).name, 'Theo');
  assert.deepEqual(bobStore.messagesFor(group.id).map((m) => m.id), ['m1', 'm2']);
  // re-import is idempotent
  assert.equal(importGroupToLocal(bobStore, { ...group, messages: [{ id: 'm1', seq: 1, role: 'USER', senderName: 'alice', characterId: null, text: 'Hi', createdAt: 100 }] }).added, 0);

  await leaveSharedGroup(client, store, store.get('chats', chat.id));
  assert.equal(store.get('chats', chat.id).sharedGroupId, null);
  assert.equal(calls[calls.length - 1][0], 'leave');
});
