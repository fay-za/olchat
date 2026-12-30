import test from 'node:test';
import assert from 'node:assert/strict';
import { parseCardJson, exportCardObject, extractCardFromPng, embedCardInPng, base64ToBytes } from '../src/lib/cardCodec.js';

const PNG_1x1 = base64ToBytes('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAFgwJ/lK3Q6wAAAABJRU5ErkJggg==');

test('exportCardObject emits Character Card V2 with olichat extension and round-trips', () => {
  const ch = {
    name: 'Mira', tagline: 'Keeper', description: 'A keeper.', personality: 'Warm.', scenarioText: 'Stormy night.',
    greeting: '*Mira looks up.* "You are late."', exampleDialogue: '{{user}}: Hi', pronouns: 'she/her', category: 'Drama',
    language: 'en', tags: ['slow burn', 'mystery'], creatorName: 'ALPINE', card: { local: { attribution: 'Published by ALPINE' } },
  };
  const card = exportCardObject(ch);
  assert.equal(card.spec, 'chara_card_v2');
  assert.equal(card.data.first_mes, ch.greeting);
  assert.equal(card.data.tags.length, 2);
  assert.equal(card.data.extensions.olchat.tagline, 'Keeper');
  const back = parseCardJson(JSON.stringify(card));
  assert.equal(back.name, 'Mira'); assert.equal(back.tagline, 'Keeper'); assert.equal(back.pronouns, 'she/her');
  assert.deepEqual(back.tags, ['slow burn', 'mystery']);
});

test('parseCardJson accepts V1 flat cards and falls back to pronouns none', () => {
  const v1 = { name: 'Old', description: 'd', personality: 'p', scenario: 's', first_mes: 'hi', mes_example: 'ex', tags: 'a, b' };
  const out = parseCardJson(JSON.stringify(v1));
  assert.equal(out.name, 'Old'); assert.equal(out.greeting, 'hi'); assert.equal(out.pronouns, 'none'); assert.deepEqual(out.tags, ['a', 'b']);
  assert.throws(() => parseCardJson('not json'), /not valid/);
  assert.throws(() => parseCardJson('{}'), /no character name/);
});

test('embedCardInPng stores the card in a tEXt chara chunk and extractCardFromPng reads it back', () => {
  const ch = { name: 'Lake', tagline: 'Calm', description: 'Still water.', personality: 'Quiet.', scenarioText: '', greeting: 'Hello.', exampleDialogue: '', tags: ['calm'], pronouns: 'they/them' };
  const bytes = embedCardInPng(PNG_1x1, exportCardObject(ch));
  assert.deepEqual(Array.from(bytes.slice(0, 8)), [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  const back = extractCardFromPng(bytes);
  assert.equal(back.name, 'Lake'); assert.equal(back.tagline, 'Calm'); assert.equal(back.pronouns, 'they/them');
  // embedding again replaces the old chunk instead of duplicating it
  const ch2 = { ...ch, name: 'Lake 2' };
  const bytes2 = embedCardInPng(bytes, exportCardObject(ch2));
  assert.equal(extractCardFromPng(bytes2).name, 'Lake 2');
  assert.throws(() => extractCardFromPng(PNG_1x1), /No character card/);
  assert.throws(() => extractCardFromPng(new Uint8Array([1, 2, 3])), /not a PNG/);
});
