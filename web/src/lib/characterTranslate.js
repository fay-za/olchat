// Prompt + answer parsing for translating a public character's text fields when copying it into the local library.
export const CHARACTER_LANGUAGE_NAMES = { en: 'English', ru: 'Russian', uk: 'Ukrainian', es: 'Spanish', fr: 'French' };

export function characterLanguageName(code) { return CHARACTER_LANGUAGE_NAMES[code] || 'English'; }

export function characterSource(character) {
  const c = character || {};
  return {
    name: String(c.name || ''), tagline: String(c.tagline || ''), description: String(c.description || ''),
    personality: String(c.personality || ''), scenarioText: String(c.scenarioText || ''), greeting: String(c.greeting || ''),
    exampleDialogue: String(c.exampleDialogue || ''), category: String(c.category || ''),
    tags: Array.isArray(c.tags) ? c.tags.map((t) => String(t)) : [],
  };
}

export function characterTranslationPrompt(character, targetCode) {
  const src = characterSource(character);
  const language = characterLanguageName(targetCode);
  const system = `You translate AI character cards into ${language}. The user message is a JSON object with character fields. ` +
    `Translate every string value and every tag into ${language}, keeping the same meaning, tone, formatting, line breaks, ` +
    `*asterisk action* notation, dialogue quotation style, and any {{char}} or {{user}} placeholders. Do not add, remove, ` +
    `summarize or censor content. Keep tags short. If a field is empty, leave it empty. Return only one valid JSON object ` +
    `with exactly the same keys as the input, with no markdown fences, notes or explanation.`;
  return [{ role: 'system', content: system }, { role: 'user', content: JSON.stringify(src) }];
}

/** Parses the model's JSON answer; missing/blank/malformed fields keep the original English value. */
export function parseCharacterTranslation(reply, character, targetCode) {
  const src = characterSource(character);
  let text = String(reply || '').trim().replace(/^```(?:json)?\s*/i, '').replace(/\s*```$/i, '').trim();
  const start = text.indexOf('{'); const end = text.lastIndexOf('}');
  if (start < 0 || end <= start) throw new Error('The translation answer was not valid JSON.');
  let obj;
  try { obj = JSON.parse(text.slice(start, end + 1)); } catch { throw new Error('The translation answer was not valid JSON.'); }
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) throw new Error('The translation answer was not valid JSON.');
  const pick = (key) => (typeof obj[key] === 'string' && obj[key].trim()) ? obj[key].trim() : src[key];
  let tags = src.tags;
  if (Array.isArray(obj.tags)) {
    const cleaned = obj.tags.filter((t) => typeof t === 'string' && t.trim()).map((t) => t.trim());
    if (cleaned.length) tags = cleaned;
  }
  return {
    ...character, ...src,
    name: pick('name'), tagline: pick('tagline'), description: pick('description'), personality: pick('personality'),
    scenarioText: pick('scenarioText'), greeting: pick('greeting'), exampleDialogue: pick('exampleDialogue'),
    category: pick('category'), tags, language: targetCode,
  };
}
