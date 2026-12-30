import test from 'node:test';
import assert from 'node:assert/strict';
import { characterTranslationPrompt, parseCharacterTranslation, characterLanguageName } from '../src/lib/characterTranslate.js';

const ch = {
  id: 'c1', name: 'Mira', tagline: 'Lighthouse keeper', description: 'A keeper.', personality: 'Warm.',
  scenarioText: 'Stormy night.', greeting: '*Mira looks up.* "You are late."', exampleDialogue: '{{user}}: Hi',
  category: 'Drama', tags: ['slow burn', 'mystery'],
};

test('character translation prompt asks for JSON in the target language and preserves placeholders', () => {
  assert.equal(characterLanguageName('ru'), 'Russian');
  assert.equal(characterLanguageName('uk'), 'Ukrainian');
  const msgs = characterTranslationPrompt(ch, 'fr');
  assert.equal(msgs[0].role, 'system');
  assert.match(msgs[0].content, /French/);
  assert.match(msgs[0].content, /\{\{char\}\}/);
  const payload = JSON.parse(msgs[1].content);
  assert.equal(payload.name, 'Mira'); assert.equal(payload.exampleDialogue, '{{user}}: Hi');
  assert.deepEqual(payload.tags, ['slow burn', 'mystery']);
});

test('parseCharacterTranslation accepts fenced JSON and keeps original fields when missing', () => {
  const reply = '```json\n' + JSON.stringify({
    name: 'Мира', tagline: 'Смотритель маяка', description: 'Смотрительница.', personality: '', greeting: '*Мира поднимает взгляд.* «Ты опоздал.»',
    category: 'Драма', tags: ['медленное развитие'],
  }) + '\n```';
  const out = parseCharacterTranslation(reply, ch, 'ru');
  assert.equal(out.name, 'Мира'); assert.equal(out.tagline, 'Смотритель маяка');
  assert.equal(out.personality, 'Warm.'); // blank translation falls back to the original
  assert.equal(out.scenarioText, 'Stormy night.'); // missing key falls back to the original
  assert.deepEqual(out.tags, ['медленное развитие']);
  assert.equal(out.language, 'ru');
  assert.equal(out.id, 'c1');
});

test('parseCharacterTranslation rejects answers without a JSON object', () => {
  assert.throws(() => parseCharacterTranslation('Sorry, I cannot do that.', ch, 'es'), /not valid JSON/);
});
