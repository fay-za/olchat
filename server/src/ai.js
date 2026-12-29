// AI proxy for the web client: the browser sends the user's own provider settings + key with every request;
// this module forwards the call to the provider and streams normalized server-sent events back. Keys are used
// transiently for that one request — never stored, logged or included in error messages.

import { HttpError, badRequest, requireObject, requireString, optString } from './lib/util.js';

const CHAT_PROVIDERS = new Set(['openai', 'anthropic', 'ollama', 'openai_compatible']);
export const OPENAI_BASE = 'https://api.openai.com/v1';
export const ANTHROPIC_BASE = 'https://api.anthropic.com';
export const OLLAMA_BASE = 'http://127.0.0.1:11434';

function clampInt(v, min, max, fallback) { const n = Number.parseInt(v, 10); return Number.isFinite(n) ? Math.min(Math.max(n, min), max) : fallback; }
function clampFloat(v, min, max, fallback) { const n = Number(v); return Number.isFinite(n) ? Math.min(Math.max(n, min), max) : fallback; }

/** Base URL validation for provider calls made by the server. Only http on loopback/private networks is allowed in cleartext. */
export function safeBaseUrl(raw, fallback) {
  const value = String(raw ?? '').trim().replace(/\/+$/, '');
  if (!value) return fallback;
  let url;
  try { url = new URL(value); } catch { throw badRequest('That provider address is not a valid URL.', 'invalid_base_url'); }
  if (url.protocol === 'https:') return value;
  if (url.protocol === 'http:') {
    const h = url.hostname;
    const local = h === 'localhost' || h === '127.0.0.1' || h === '::1' || h === '[::1]' || /^10\./.test(h) || /^192\.168\./.test(h) || /^169\.254\./.test(h) || /^172\.(1[6-9]|2\d|3[01])\./.test(h) || h.endsWith('.local');
    if (local) return value;
    throw badRequest('Plain http:// is only allowed for local network addresses. Use https:// for public providers.', 'cleartext_blocked');
  }
  throw badRequest('The provider address must start with https:// (or http:// on your local network).', 'invalid_base_url');
}

function parseProviderFields(body) {
  const b = requireObject(body);
  const provider = String(b.provider ?? '').trim().toLowerCase();
  const apiKey = typeof b.apiKey === 'string' ? b.apiKey.trim().slice(0, 500) : '';
  return { b, provider, apiKey, baseUrl: typeof b.baseUrl === 'string' ? b.baseUrl : '' };
}

function errorFromUpstream(status, text, secret = '') {
  let detail = '';
  try {
    const j = JSON.parse(text);
    detail = (j?.error?.message || (typeof j?.error === 'string' ? j.error : '') || j?.message || '');
  } catch { detail = text || ''; }
  detail = String(detail).replace(/\s+/g, ' ').trim().slice(0, 300);
  // Some providers echo (part of) the rejected key in their error; never forward it to the browser.
  if (typeof secret === 'string' && secret.length >= 4) detail = detail.split(secret).join('[redacted]');
  const kind = status === 401 || status === 403 ? 'auth' : status === 404 ? 'not_found' : status === 429 ? 'rate_limit' : status >= 500 ? 'server' : 'bad_request';
  const friendly =
    kind === 'auth' ? 'The provider rejected the API key (or it is missing).' :
    kind === 'not_found' ? 'That model or endpoint was not found.' :
    kind === 'rate_limit' ? 'The provider is rate limiting requests — wait a moment and try again.' :
    kind === 'server' ? 'The provider had a problem. Try again in a moment.' :
    'The provider rejected the request.';
  return { kind, status, message: detail ? `${friendly} (${detail})` : friendly };
}

function networkFailure() {
  return { kind: 'network', status: 0, message: "Can't reach the AI provider. Check the address and your connection." };
}

function providerRequest(r, stream) {
  if (r.provider === 'anthropic') {
    const base = safeBaseUrl(r.baseUrl, ANTHROPIC_BASE);
    const system = r.messages.filter((m) => m.role === 'system').map((m) => m.content).join('\n\n');
    const messages = r.messages.filter((m) => m.role !== 'system').map((m) => ({ role: m.role === 'assistant' ? 'assistant' : 'user', content: m.content }));
    return {
      url: `${base}/v1/messages`,
      headers: { 'content-type': 'application/json', 'x-api-key': r.apiKey, 'anthropic-version': '2023-06-01' },
      body: { model: r.model, max_tokens: r.maxTokens, temperature: Math.min(r.temperature, 1), messages, stream, ...(system ? { system } : {}) },
    };
  }
  if (r.provider === 'ollama') {
    const base = safeBaseUrl(r.baseUrl, OLLAMA_BASE);
    return {
      url: `${base}/api/chat`,
      headers: { 'content-type': 'application/json' },
      body: { model: r.model, messages: r.messages, stream, options: { temperature: r.temperature, num_predict: r.maxTokens } },
    };
  }
  const base = safeBaseUrl(r.baseUrl, r.provider === 'openai' ? OPENAI_BASE : '');
  if (!base) throw badRequest('Enter the base URL of this OpenAI-compatible endpoint (usually ending in /v1).', 'missing_base_url');
  const headers = { 'content-type': 'application/json' };
  if (r.apiKey) headers.authorization = `Bearer ${r.apiKey}`;
  const body = { model: r.model, messages: r.messages, stream, max_tokens: r.maxTokens, temperature: r.temperature };
  if (r.topP !== undefined) body.top_p = r.topP;
  return { url: `${base}/chat/completions`, headers, body };
}

async function* readLines(body) {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buf = '';
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buf += decoder.decode(value, { stream: true });
      let idx;
      while ((idx = buf.indexOf('\n')) >= 0) {
        yield buf.slice(0, idx).replace(/\r$/, '');
        buf = buf.slice(idx + 1);
      }
    }
    if (buf.trim()) yield buf.trim();
  } finally {
    try { reader.releaseLock(); } catch { /* already released */ }
  }
}

async function* sseData(body) {
  for await (const line of readLines(body)) {
    if (line.startsWith('data:')) yield line.slice(5).trim();
  }
}

/**
 * Streams a chat completion as normalized events: {type:'delta', text} / {type:'done'} / {type:'error', kind, status, message}.
 */
export async function* streamChatEvents(r, signal) {
  let res;
  try {
    const spec = providerRequest(r, true);
    res = await fetch(spec.url, { method: 'POST', headers: spec.headers, body: JSON.stringify(spec.body), signal });
  } catch (e) {
    if (e instanceof HttpError) throw e;
    if (e?.name === 'AbortError') return;
    yield { type: 'error', ...networkFailure() };
    return;
  }
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    yield { type: 'error', ...errorFromUpstream(res.status, text, r.apiKey) };
    return;
  }
  if (!res.body) { yield { type: 'error', kind: 'server', status: 502, message: 'The provider returned an empty response.' }; return; }
  try {
    if (r.provider === 'ollama') {
      for await (const line of readLines(res.body)) {
        if (!line.trim()) continue;
        let j; try { j = JSON.parse(line); } catch { continue; }
        if (j.error) { yield { type: 'error', kind: 'server', status: 500, message: `The provider reported an error: ${String(j.error).slice(0, 200)}` }; return; }
        const text = j.message?.content;
        if (text) yield { type: 'delta', text };
        if (j.done) break;
      }
    } else if (r.provider === 'anthropic') {
      for await (const data of sseData(res.body)) {
        if (!data || data === '[DONE]') continue;
        let j; try { j = JSON.parse(data); } catch { continue; }
        if (j.type === 'content_block_delta' && j.delta?.type === 'text_delta' && j.delta.text) yield { type: 'delta', text: j.delta.text };
        else if (j.type === 'message_stop') break;
        else if (j.type === 'error') { yield { type: 'error', kind: 'server', status: 500, message: `The provider reported an error: ${String(j.error?.message ?? 'unknown').slice(0, 200)}` }; return; }
      }
    } else {
      for await (const data of sseData(res.body)) {
        if (!data) continue;
        if (data === '[DONE]') break;
        let j; try { j = JSON.parse(data); } catch { continue; }
        if (j.error) { yield { type: 'error', kind: 'server', status: 500, message: `The provider reported an error: ${String(j.error?.message ?? j.error).slice(0, 200)}` }; return; }
        const text = j.choices?.[0]?.delta?.content ?? j.choices?.[0]?.message?.content ?? '';
        if (text) yield { type: 'delta', text };
      }
    }
    yield { type: 'done' };
  } catch (e) {
    if (e?.name === 'AbortError' || signal?.aborted) return;
    yield { type: 'error', kind: 'network', status: 0, message: 'The connection to the AI provider was interrupted.' };
  }
}

export function parseChatRequest(body) {
  const b = requireObject(body);
  const provider = String(b.provider ?? '').trim().toLowerCase();
  if (!CHAT_PROVIDERS.has(provider)) throw badRequest('Unknown AI provider.', 'invalid_provider');
  const model = requireString(b.model ?? '', 'model', { max: 200, min: 1 }).trim();
  const messages = Array.isArray(b.messages) ? b.messages.slice(0, 200).map((m) => ({
    role: ['system', 'user', 'assistant'].includes(m?.role) ? m.role : 'user',
    content: String(m?.content ?? '').slice(0, 200000),
  })) : [];
  if (!messages.length || !messages.some((m) => m.content.trim())) throw badRequest('The conversation is empty.', 'invalid_messages');
  const apiKey = typeof b.apiKey === 'string' ? b.apiKey.trim().slice(0, 500) : '';
  return {
    provider, model, apiKey,
    baseUrl: typeof b.baseUrl === 'string' ? b.baseUrl : '',
    messages,
    maxTokens: clampInt(b.maxTokens, 64, 32000, 1024),
    temperature: clampFloat(b.temperature, 0, 2, 0.8),
    topP: b.topP === undefined || b.topP === null ? undefined : clampFloat(b.topP, 0.01, 1, 1),
  };
}

async function fetchWithTimeout(url, init, ms = 20000) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), ms);
  try { return await fetch(url, { ...init, signal: controller.signal }); } finally { clearTimeout(timer); }
}

export async function fetchModels(body) {
  const { b, provider, apiKey, baseUrl } = parseProviderFields(body);
  if (!['openai', 'anthropic', 'ollama', 'openai_compatible'].includes(provider)) throw badRequest('Unknown AI provider.', 'invalid_provider');
  let url; let headers = {};
  if (provider === 'anthropic') {
    const base = safeBaseUrl(baseUrl, ANTHROPIC_BASE);
    url = `${base}/v1/models?limit=100`; headers = { 'x-api-key': apiKey, 'anthropic-version': '2023-06-01' };
  } else if (provider === 'ollama') {
    url = `${safeBaseUrl(baseUrl, OLLAMA_BASE)}/api/tags`;
  } else {
    const base = safeBaseUrl(baseUrl, provider === 'openai' ? OPENAI_BASE : '');
    if (!base) throw badRequest('Enter the base URL of this OpenAI-compatible endpoint.', 'missing_base_url');
    url = `${base}/models`; if (apiKey) headers.authorization = `Bearer ${apiKey}`;
  }
  let res;
  try { res = await fetchWithTimeout(url, { method: 'GET', headers }); }
  catch (e) { throw new HttpError(502, 'provider_network', networkFailure().message); }
  if (!res.ok) { const text = await res.text().catch(() => ''); const err = errorFromUpstream(res.status, text, apiKey); throw new HttpError(502, `provider_${err.kind}`, err.message); }
  const data = await res.json().catch(() => ({}));
  let models = [];
  if (provider === 'ollama') models = (data.models ?? []).map((m) => m.name ?? m.model).filter(Boolean);
  else models = (data.data ?? []).map((m) => m.id).filter(Boolean);
  void b;
  return [...new Set(models)].sort((a, c) => String(a).localeCompare(String(c))).slice(0, 300);
}
