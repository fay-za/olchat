import test from 'node:test';
import assert from 'node:assert/strict';
import { speechTextFrom } from '../src/lib/speech.js';
import { THEMES, THEME_IDS, APPEARANCE_DEFAULTS } from '../src/lib/config.js';

test('speechTextFrom reads quoted dialogue only by default and full text with readActions', () => {
  const raw = '*Mira looks up from her book.* "You are late," she says. *She smiles.* "Sit down."';
  assert.equal(speechTextFrom(raw, false), 'You are late, Sit down.');
  assert.match(speechTextFrom(raw, true), /Mira looks up from her book/);
  assert.equal(speechTextFrom('Plain text without quotes.', false), 'Plain text without quotes.');
  assert.equal(speechTextFrom('[SCENARIO: storm] "Hello."', false), 'Hello.');
});

test('app-like theme presets and appearance defaults exist', () => {
  assert.deepEqual(THEME_IDS, ['system', 'light', 'dark', 'amoled', 'ocean', 'forest', 'sunset', 'lavender']);
  for (const id of THEME_IDS.filter((x) => x !== 'system')) {
    const t = THEMES[id];
    assert.ok(t.label && t.colors && t.colors.bg && t.colors.accent);
    assert.equal(typeof t.dark, 'boolean');
  }
  assert.equal(APPEARANCE_DEFAULTS.bubbleRadius, 18);
  assert.equal(APPEARANCE_DEFAULTS.showAvatars, true);
  assert.equal(APPEARANCE_DEFAULTS.autoSpeak, false);
});
