// Browser-local preferences: AI provider configs (with keys — never synced/stored on the server), theme, prefs.
import { newId } from './util.js';

export const WEB_VERSION = '0.14.1';

export const PROVIDERS = [
  { id: 'openai', label: 'OpenAI', modelHint: 'gpt-4o-mini', baseHint: 'https://api.openai.com/v1 (default)', needsKey: true, needsBase: false },
  { id: 'anthropic', label: 'Anthropic (Claude)', modelHint: 'claude-3-5-haiku-latest', baseHint: 'https://api.anthropic.com (default)', needsKey: true, needsBase: false },
  { id: 'openai_compatible', label: 'OpenAI-compatible endpoint', modelHint: 'llama-3.1-8b', baseHint: 'https://your-provider.example/v1', needsKey: false, needsBase: true },
  { id: 'ollama', label: 'Ollama', modelHint: 'llama3.1', baseHint: 'http://127.0.0.1:11434 (on the server host)', needsKey: false, needsBase: false },
];
export function providerInfo(id) { return PROVIDERS.find((p) => p.id === id) || PROVIDERS[0]; }

const AI_KEY = 'olchat_web_ai';
const PREFS_KEY = 'olchat_web_prefs';

export function emptyAiState() { return { configs: [], defaultId: '' }; }

export function loadAiState() {
  try {
    const raw = JSON.parse(globalThis.localStorage?.getItem(AI_KEY) || 'null');
    if (!raw || !Array.isArray(raw.configs)) return emptyAiState();
    const configs = raw.configs.filter((c) => c && c.id && PROVIDERS.some((p) => p.id === c.provider)).map((c) => ({
      id: c.id, name: c.name || providerInfo(c.provider).label, provider: c.provider, baseUrl: c.baseUrl || '', model: c.model || '',
      apiKey: c.apiKey || '', maxTokens: Number(c.maxTokens) || 1024, temperature: Number.isFinite(Number(c.temperature)) ? Number(c.temperature) : 0.8,
      createdAt: c.createdAt || Date.now(), updatedAt: c.updatedAt || Date.now(),
    }));
    const defaultId = configs.some((c) => c.id === raw.defaultId) ? raw.defaultId : (configs[0]?.id || '');
    return { configs, defaultId };
  } catch { return emptyAiState(); }
}

export function saveAiState(state) {
  try { globalThis.localStorage?.setItem(AI_KEY, JSON.stringify({ configs: state.configs || [], defaultId: state.defaultId || '' })); } catch { /* ignore */ }
  return state;
}

export function newAiConfig(fields = {}) {
  const ts = Date.now();
  const provider = PROVIDERS.some((p) => p.id === fields.provider) ? fields.provider : 'openai';
  return {
    id: newId(), name: String(fields.name || '').trim() || providerInfo(provider).label, provider,
    baseUrl: String(fields.baseUrl || '').trim(), model: String(fields.model || '').trim() || providerInfo(provider).modelHint,
    apiKey: String(fields.apiKey || '').trim(), maxTokens: Number(fields.maxTokens) || 1024,
    temperature: Number.isFinite(Number(fields.temperature)) ? Number(fields.temperature) : 0.8,
    createdAt: ts, updatedAt: ts,
  };
}

/** Picks the provider config for a reply: chat override -> character default -> global default -> first config. */
export function resolveAiSettings(aiState, character, chat) {
  const configs = aiState?.configs || [];
  const byId = (id) => (id ? configs.find((c) => c.id === id) : null);
  const config = byId(chat?.providerConfigId) || byId(character?.card?.local?.defaultProviderConfigId) || byId(aiState?.defaultId) || configs[0] || null;
  if (!config) return null;
  const info = providerInfo(config.provider);
  const out = { ...config };
  if (!out.model) out.model = info.modelHint;
  if (chat?.model && String(chat.model).trim()) out.model = String(chat.model).trim();
  return out;
}

/** Human-readable reason a config cannot generate, or null when it looks usable. */
export function aiConfigProblem(config) {
  if (!config) return 'No AI provider configured yet. Add one in Settings → AI provider.';
  const info = providerInfo(config.provider);
  if (info.needsKey && !config.apiKey) return `${info.label} needs an API key (Settings → AI provider).`;
  if (info.needsBase && !config.baseUrl) return `${info.label} needs a base URL (Settings → AI provider).`;
  if (!config.model) return 'Set a model name in Settings → AI provider.';
  return null;
}

export const THEMES = {
  system: { label: 'Follow system', dark: null },
  light: {
    label: 'Light', dark: false,
    colors: { bg: '#F6F6FB', elev: '#FFFFFF', elev2: '#EAEAF3', input: '#FFFFFF', text: '#1A1B22', muted: '#5C5F6E', accent: '#5B5BD6', accentStrong: '#4A4AC4', user: '#5B5BD6', char: '#EAEAF3', border: 'rgba(20,26,50,0.10)', borderStrong: 'rgba(20,26,50,0.20)', danger: '#C62838', ok: '#1B7F4D', warn: '#A15C00', onAccent: '#FFFFFF' },
  },
  dark: {
    label: 'Dark', dark: true,
    colors: { bg: '#101216', elev: '#1A1D24', elev2: '#232733', input: '#14161C', text: '#F2F3F7', muted: '#A4A8B8', accent: '#8C8CFF', accentStrong: '#6F6FE8', user: '#4F4FBF', char: '#232733', border: 'rgba(255,255,255,0.09)', borderStrong: 'rgba(255,255,255,0.18)', danger: '#FF8A9B', ok: '#54D69A', warn: '#FFC46B', onAccent: '#FFFFFF' },
  },
  amoled: {
    label: 'AMOLED black', dark: true,
    colors: { bg: '#000000', elev: '#0C0D10', elev2: '#14161C', input: '#08090B', text: '#F5F5F8', muted: '#9DA0AE', accent: '#9C9CFF', accentStrong: '#7B7BF0', user: '#3E3E9E', char: '#14161C', border: 'rgba(255,255,255,0.10)', borderStrong: 'rgba(255,255,255,0.20)', danger: '#FF8A9B', ok: '#54D69A', warn: '#FFC46B', onAccent: '#FFFFFF' },
  },
  ocean: {
    label: 'Ocean', dark: true,
    colors: { bg: '#0B1B2B', elev: '#122A40', elev2: '#16324D', input: '#0D2134', text: '#EAF6FF', muted: '#9FC3DE', accent: '#38BDF8', accentStrong: '#0EA5E9', user: '#0369A1', char: '#16324D', border: 'rgba(159,195,222,0.16)', borderStrong: 'rgba(159,195,222,0.30)', danger: '#FF8A9B', ok: '#5EEAD4', warn: '#FCD34D', onAccent: '#03202F' },
  },
  forest: {
    label: 'Forest', dark: true,
    colors: { bg: '#0E1A12', elev: '#16281C', elev2: '#1B3324', input: '#102116', text: '#EAF7EE', muted: '#A3C4AE', accent: '#4ADE80', accentStrong: '#22C55E', user: '#166534', char: '#1B3324', border: 'rgba(163,196,174,0.16)', borderStrong: 'rgba(163,196,174,0.30)', danger: '#FF8A9B', ok: '#86EFAC', warn: '#FDE68A', onAccent: '#04200F' },
  },
  sunset: {
    label: 'Sunset', dark: true,
    colors: { bg: '#1F1218', elev: '#2C1A24', elev2: '#38212C', input: '#24151C', text: '#FFF1E8', muted: '#D9B8A6', accent: '#FB923C', accentStrong: '#F97316', user: '#9A3412', char: '#38212C', border: 'rgba(217,184,166,0.16)', borderStrong: 'rgba(217,184,166,0.30)', danger: '#FCA5A5', ok: '#86EFAC', warn: '#FDE68A', onAccent: '#2A1204' },
  },
  lavender: {
    label: 'Lavender', dark: false,
    colors: { bg: '#F6F3FC', elev: '#FFFFFF', elev2: '#ECE6FA', input: '#FFFFFF', text: '#221A33', muted: '#645A7A', accent: '#7C5CDB', accentStrong: '#6947C9', user: '#7C5CDB', char: '#ECE6FA', border: 'rgba(34,26,51,0.10)', borderStrong: 'rgba(34,26,51,0.20)', danger: '#B4233A', ok: '#1B7F4D', warn: '#9A5B00', onAccent: '#FFFFFF' },
  },
};
export const THEME_IDS = Object.keys(THEMES);
export const APPEARANCE_DEFAULTS = {
  bubbleRadius: 18, bubbleOpacity: 1, fontSize: 16, messageSpacing: 8, showAvatars: true,
  autoSpeak: false, speechReadActions: false, speechVoice: '', speechRate: 1, speechPitch: 1,
};
export function loadPrefs() {
  try {
    const raw = JSON.parse(globalThis.localStorage?.getItem(PREFS_KEY) || 'null') || {};
    const legacyTheme = raw.theme === 'auto' ? 'system' : raw.theme;
    const num = (v, def, min, max) => { const n = Number(v); return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : def; };
    return {
      theme: THEME_IDS.includes(legacyTheme) ? legacyTheme : 'dark',
      formatRule: raw.formatRule !== false,
      bubbleRadius: num(raw.bubbleRadius, APPEARANCE_DEFAULTS.bubbleRadius, 0, 28),
      bubbleOpacity: num(raw.bubbleOpacity, APPEARANCE_DEFAULTS.bubbleOpacity, 0.3, 1),
      fontSize: num(raw.fontSize, APPEARANCE_DEFAULTS.fontSize, 12, 24),
      messageSpacing: num(raw.messageSpacing, APPEARANCE_DEFAULTS.messageSpacing, 0, 24),
      showAvatars: raw.showAvatars !== false,
      autoSpeak: !!raw.autoSpeak,
      speechReadActions: !!raw.speechReadActions,
      speechVoice: typeof raw.speechVoice === 'string' ? raw.speechVoice : '',
      speechRate: num(raw.speechRate, 1, 0.5, 2),
      speechPitch: num(raw.speechPitch, 1, 0.5, 2),
    };
  } catch {
    return { theme: 'dark', formatRule: true, ...APPEARANCE_DEFAULTS };
  }
}

export function savePrefs(prefs) {
  try { globalThis.localStorage?.setItem(PREFS_KEY, JSON.stringify(prefs)); } catch { /* ignore */ }
  return prefs;
}
