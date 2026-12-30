// Browser-local preferences: AI provider configs (with keys — never synced/stored on the server), theme, prefs.
import { newId } from './util.js';

export const WEB_VERSION = '0.13.4';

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

export function loadPrefs() {
  try {
    const raw = JSON.parse(globalThis.localStorage?.getItem(PREFS_KEY) || 'null') || {};
    return {
      theme: ['dark', 'light', 'auto'].includes(raw.theme) ? raw.theme : 'dark',
      formatRule: raw.formatRule !== false,
    };
  } catch { return { theme: 'dark', formatRule: true }; }
}

export function savePrefs(prefs) {
  try { globalThis.localStorage?.setItem(PREFS_KEY, JSON.stringify(prefs)); } catch { /* ignore */ }
  return prefs;
}
