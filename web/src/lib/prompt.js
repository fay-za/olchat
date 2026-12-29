// Prompt builder mirroring the Android app's PromptBuilder (domain/prompt/PromptBuilder.kt) so web and phone
// produce the same style of replies. Pure functions, unit-tested.

const PRONOUNS = {
  'she/her': ['she', 'her'], she: ['she', 'her'], her: ['she', 'her'],
  'he/him': ['he', 'his'], he: ['he', 'his'], him: ['he', 'his'],
  'they/them': ['they', 'their'], they: ['they', 'their'], them: ['they', 'their'],
};

export function parsePronouns(value) {
  const hit = PRONOUNS[String(value ?? '').trim().toLowerCase()];
  return hit ? { subject: hit[0], possessive: hit[1] } : { subject: null, possessive: null };
}

const TITLES = new Set([
  'dr', 'dr.', 'mr', 'mr.', 'mrs', 'mrs.', 'ms', 'ms.', 'prof', 'prof.', 'professor',
  'sir', 'lady', 'lord', 'captain', 'capt.', 'king', 'queen', 'prince', 'princess',
]);

/** Preferred short name: first name, skipping a leading title ("Dr. Mira Vane" -> "Mira", "Professor Wren" -> "Wren"). */
export function shortName(name) {
  const clean = String(name ?? '').trim();
  const parts = clean.split(/\s+/).filter(Boolean);
  if (parts.length <= 1) return clean;
  const idx = TITLES.has(parts[0].toLowerCase()) ? 1 : 0;
  return String(parts[idx] ?? parts[0]).replace(/[,;:]+$/, '');
}

export function formatRuleText(name, pronouns, otherParticipants = []) {
  const p = parsePronouns(pronouns);
  const short = shortName(name) || String(name ?? '').trim();
  const possessive = p.possessive || 'a';
  const rawSubject = p.subject || short;
  const subject = rawSubject.replace(/^./, (c) => c.toUpperCase());
  const steps = rawSubject.toLowerCase() === 'they' ? 'step' : 'steps';
  const nameNote = short.toLowerCase() !== String(name ?? '').trim().toLowerCase()
    ? `Names: ${name} can be called just "${short}" (first name); there is no need to repeat the full name in every action — "${short}" or pronouns are fine once it is clear who is acting.`
    : `Names: using "${short}" or pronouns instead of repeating the name in every action is fine, as long as it stays clear who is acting.`;
  const pronounNote = p.subject
    ? `Pronouns for ${name} (${String(pronouns).trim()}): use them naturally (e.g. "${short} picks up ${p.possessive} pen") or use the name "${short}" — whichever reads better.`
    : `Pronouns: none are set for ${name}. Using "${short}" is always fine; you may also use pronouns that fit the character's description, as long as you keep them consistent.`;
  const groupNote = otherParticipants.length
    ? `\n- This is a group chat. Each speaking character follows this format with their own name and pronouns; in your replies it applies to ${name}, who is the one speaking.`
    : '';
  return [
    'MESSAGE FORMAT RULE — follow it silently in every reply, and never mention, quote or explain it.',
    `- Actions are wrapped in asterisks and written in the THIRD person: *${short} picks up ${possessive} pen and smiles softly.* Never write an action in first person (not *I ...*), and never use second person for ${name}'s own behaviour.`,
    `- Dialogue is wrapped in double quotes and written in the FIRST person, as ${name} speaking: "I missed you more than I expected." Every spoken sentence must be inside quotes, with no unquoted speech.`,
    '- Keep the same tense throughout; present tense by default.',
    `- Example: *${short} picks up ${possessive} pen and smiles softly.* "I missed you more than I expected." *${subject} ${steps} closer.*`,
    `- ${nameNote}`,
    `- ${pronounNote}${groupNote}`,
    '- This rule overrides any conflicting style in the character description, greeting, example dialogue or scenario text. Do not rewrite or comment on stored text; simply write your replies this way.',
  ].join('\n');
}

function characterSection({ character, others = [] }) {
  const c = character;
  const p = parsePronouns(c.pronouns);
  const lines = [];
  lines.push(`You are ${c.name}. Always stay in character as ${c.name}; never break character or speak for the user.`);
  const short = shortName(c.name) || c.name;
  lines.push(p.subject
    ? `${c.name}'s pronouns: ${String(c.pronouns).trim()}. Use them (or ${short}) when narrating ${c.name}.`
    : `${c.name}'s pronouns: none set — use ${short} (or pronouns that fit the character) when narrating ${c.name}.`);
  if ((c.description || '').trim()) lines.push(`\n${c.name}'s description:\n${c.description.trim()}`);
  if ((c.personality || '').trim()) lines.push(`\n${c.name}'s personality:\n${c.personality.trim()}`);
  if ((c.scenarioText || '').trim()) lines.push(`\nScenario / setting:\n${c.scenarioText.trim()}`);
  if ((c.exampleDialogue || '').trim()) lines.push(`\nExample dialogue (a style reference only; the message format rule below overrides any conflicting style in it):\n${c.exampleDialogue.trim()}`);
  if (others.length) {
    lines.push('\nOther participants in this group chat:');
    for (const o of others) {
      const extra = (o.description || '').trim() ? `: ${o.description.trim().slice(0, 400)}` : (o.personality || '').trim() ? `: ${o.personality.trim().slice(0, 400)}` : '';
      lines.push(`- ${o.name}${extra}`);
    }
  }
  return lines.join('\n').trimEnd();
}

function personaSection(persona) {
  const lines = ['THE USER'];
  if ((persona.name || '').trim()) lines.push(`The user's name / persona: ${persona.name.trim()}`);
  if ((persona.description || '').trim()) lines.push(`About the user: ${persona.description.trim()}`);
  return lines.join('\n').trimEnd();
}

/**
 * Builds the system prompt + message list. Section order matches Android: character, persona, pinned memories,
 * rolling summary, format rule, group-chat note, scenario instruction, then history + optional user message.
 */
export function buildPrompt({
  character, others = [], persona = null, pinned = [], summary = '',
  globalFormatRuleEnabled = true, scenarioInstruction = null, history = [], userMessage = null,
}) {
  const sections = [characterSection({ character, others })];
  if (persona && ((persona.name || '').trim() || (persona.description || '').trim())) sections.push(personaSection(persona));
  const pins = (pinned || []).map((p) => String(p).trim()).filter(Boolean);
  if (pins.length) sections.push(`PINNED MEMORIES (facts to always keep in mind):\n${pins.map((p) => `- ${p}`).join('\n')}`);
  if ((summary || '').trim()) sections.push(`SUMMARY OF EARLIER CONVERSATION (older messages that are no longer shown to you):\n${summary.trim()}`);
  const localRule = character?.card?.local?.formatRuleEnabled;
  const ruleEnabled = typeof localRule === 'boolean' ? localRule : globalFormatRuleEnabled;
  if (ruleEnabled) sections.push(formatRuleText(character.name, character.pronouns, others.map((o) => o.name)));
  if (others.length) {
    sections.push([
      'GROUP CHAT',
      "Several characters share this conversation. Earlier character messages in the history are prefixed with the speaker's name, like \"Name: ...\". " +
        `Write ONLY ${character.name}'s next message — never write another character's lines or the user's lines. ` +
        'You may mention the other characters by name in your actions or dialogue. Do not prefix your own reply with your name.',
    ].join('\n'));
  }
  if (scenarioInstruction && scenarioInstruction.trim()) sections.push(scenarioInstruction.trim());
  const systemPrompt = sections.join('\n\n');
  const messages = [{ role: 'system', content: systemPrompt }];
  for (const m of history) {
    if (!m || !m.role || m.role === 'system') continue;
    if (String(m.content || '').trim() === '') continue;
    messages.push({ role: m.role, content: m.content });
  }
  if (userMessage !== null && String(userMessage).trim() !== '') messages.push({ role: 'user', content: userMessage });
  return { systemPrompt, messages };
}

/**
 * Turns stored chat messages into prompt history for `targetCharacter`. Selected alternates are used; for group
 * chats (more than one character) character turns are prefixed with the speaker's name.
 */
export function buildChatHistory({ chat, messages, charactersById, targetCharacter, currentUser }) {
  const group = (chat.characterIds || []).length > 1;
  const out = [];
  for (const m of messages) {
    if (!m || m.deleted) continue;
    const alts = Array.isArray(m.alternates) ? m.alternates : [];
    const idx = Math.min(Math.max(Number(m.selectedAlternateIndex) || 0, 0), Math.max(alts.length - 1, 0));
    const text = (alts[idx] ?? '').trim();
    if (!text) continue;
    if (m.role === 'SYSTEM_NOTE') continue;
    if (m.role === 'USER') {
      // In shared groups, other members' messages are just part of the user-side conversation, prefixed with their name.
      const otherSender = m.senderName && m.senderName !== currentUser && (chat.sharedGroupId || m.sharedSeq);
      out.push({ role: 'user', content: otherSender ? `${m.senderName}: ${text}` : text });
    } else if (m.role === 'CHARACTER') {
      const speaker = charactersById?.[m.characterId] || (m.characterId === targetCharacter.id ? targetCharacter : null) ||
        { name: m.senderName || 'Character' };
      out.push({ role: 'assistant', content: group || speaker.id !== targetCharacter.id ? `${speaker.name}: ${text}` : text });
    }
  }
  return out;
}

/** Payload for POST /ai/chat from a saved provider config. */
export function aiPayload(config, messages, { temperature, maxTokens } = {}) {
  const body = {
    provider: config.provider, model: config.model, messages,
    maxTokens: maxTokens ?? config.maxTokens ?? 1024,
    temperature: temperature ?? config.temperature ?? 0.8,
  };
  if (config.apiKey) body.apiKey = config.apiKey;
  if (config.baseUrl) body.baseUrl = config.baseUrl;
  return body;
}
