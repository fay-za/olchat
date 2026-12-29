// AI proxy + web static serving tests: node --test test/
import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { buildApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { MemoryRepository } from '../src/db/memory.js';
import { safeBaseUrl, parseChatRequest, streamChatEvents, fetchModels } from '../src/ai.js';

function listen(handler) {
  const server = http.createServer(handler);
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({ server, base: `http://127.0.0.1:${server.address().port}` })));
}
const collect = async (events) => { const out = []; for await (const ev of events) out.push(ev); return out; };

test('safeBaseUrl allows https and local http, rejects public cleartext and odd schemes', () => {
  assert.equal(safeBaseUrl('', 'https://api.openai.com/v1'), 'https://api.openai.com/v1');
  assert.equal(safeBaseUrl('https://example.com/v1/', 'x'), 'https://example.com/v1');
  assert.equal(safeBaseUrl('http://127.0.0.1:11434', 'x'), 'http://127.0.0.1:11434');
  assert.equal(safeBaseUrl('http://localhost:1234/v1', 'x'), 'http://localhost:1234/v1');
  assert.equal(safeBaseUrl('http://192.168.1.20:11434', 'x'), 'http://192.168.1.20:11434');
  for (const bad of ['http://example.com/v1', 'ftp://example.com', 'javascript:alert(1)', 'not a url']) {
    assert.throws(() => safeBaseUrl(bad, 'x'), /error|valid|http|start/i);
  }
});

test('parseChatRequest validates provider, model and messages and clamps settings', () => {
  const ok = parseChatRequest({ provider: 'OpenAI', model: 'gpt-x', apiKey: ' sk-123 ', messages: [{ role: 'user', content: 'hi' }, { role: 'weird', content: 'x' }], maxTokens: 999999, temperature: 9 });
  assert.equal(ok.provider, 'openai'); assert.equal(ok.apiKey, 'sk-123'); assert.equal(ok.maxTokens, 32000); assert.equal(ok.temperature, 2);
  assert.equal(ok.messages[1].role, 'user');
  assert.throws(() => parseChatRequest({ provider: 'nope', model: 'm', messages: [{ role: 'user', content: 'hi' }] }), /Unknown AI provider/);
  assert.throws(() => parseChatRequest({ provider: 'openai', model: '', messages: [{ role: 'user', content: 'hi' }] }), /model/i);
  assert.throws(() => parseChatRequest({ provider: 'openai', model: 'm', messages: [] }), /empty/i);
  assert.throws(() => parseChatRequest({ provider: 'openai', model: 'm', messages: [{ role: 'user', content: '   ' }] }), /empty/i);
  assert.throws(() => parseChatRequest(null), /object/i);
});

test('streamChatEvents normalizes OpenAI, Anthropic and Ollama streams and upstream errors', async () => {
  const { server, base } = await listen((req, res) => {
    let body = '';
    req.on('data', (c) => { body += c; });
    req.on('end', () => {
      if (req.url === '/v1/chat/completions') {
        if (req.headers.authorization === 'Bearer bad-key') { res.writeHead(401, { 'content-type': 'application/json' }); res.end(JSON.stringify({ error: { message: 'Incorrect API key provided: bad-key' } })); return; }
        res.writeHead(200, { 'content-type': 'text/event-stream' });
        res.write('data: {"choices":[{"delta":{"content":"Hel"}}]}\n\n');
        res.write('data: {"choices":[{"delta":{"content":"lo"}}]}\n\n');
        res.end('data: [DONE]\n\n');
      } else if (req.url === '/v1/messages') {
        res.writeHead(200, { 'content-type': 'text/event-stream' });
        res.write('event: content_block_delta\ndata: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Claude"}}\n\n');
        res.end('event: message_stop\ndata: {"type":"message_stop"}\n\n');
      } else if (req.url === '/api/chat') {
        res.writeHead(200, { 'content-type': 'application/x-ndjson' });
        res.write('{"message":{"content":"Ol"},"done":false}\n{"message":{"content":"la"},"done":false}\n{"done":true}\n');
        res.end();
      } else { res.writeHead(404); res.end('{}'); }
    });
  });
  try {
    const msgs = [{ role: 'system', content: 'sys' }, { role: 'user', content: 'hi' }];
    assert.deepEqual(await collect(streamChatEvents(parseChatRequest({ provider: 'openai', baseUrl: `${base}/v1`, apiKey: 'k', model: 'm', messages: msgs }))),
      [{ type: 'delta', text: 'Hel' }, { type: 'delta', text: 'lo' }, { type: 'done' }]);
    assert.deepEqual(await collect(streamChatEvents(parseChatRequest({ provider: 'anthropic', baseUrl: base, apiKey: 'k', model: 'm', messages: msgs }))),
      [{ type: 'delta', text: 'Claude' }, { type: 'done' }]);
    assert.deepEqual(await collect(streamChatEvents(parseChatRequest({ provider: 'ollama', baseUrl: base, model: 'm', messages: msgs }))),
      [{ type: 'delta', text: 'Ol' }, { type: 'delta', text: 'la' }, { type: 'done' }]);
    const failed = await collect(streamChatEvents(parseChatRequest({ provider: 'openai', baseUrl: `${base}/v1`, apiKey: 'bad-key', model: 'm', messages: msgs })));
    assert.equal(failed.length, 1); assert.equal(failed[0].type, 'error'); assert.equal(failed[0].kind, 'auth'); assert.equal(failed[0].status, 401);
    assert.match(failed[0].message, /rejected the API key/i);
    assert.ok(!failed[0].message.includes('bad-key'), 'upstream message must not echo keys'); assert.match(failed[0].message, /\[redacted\]/);
    const dnsFail = await collect(streamChatEvents(parseChatRequest({ provider: 'openai', baseUrl: 'http://127.0.0.1:1/v1', model: 'm', messages: msgs })));
    assert.equal(dnsFail[0].type, 'error'); assert.equal(dnsFail[0].kind, 'network');
    await assert.rejects(() => collect(streamChatEvents(parseChatRequest({ provider: 'openai_compatible', model: 'm', baseUrl: 'http://public.example/v1', messages: msgs }))), /Plain http/i);
  } finally { server.close(); }
});

test('POST /ai/chat streams SSE through the API, requires auth and forwards models', async () => {
  const seen = [];
  const upstream = await listen((req, res) => {
    let body = '';
    req.on('data', (c) => { body += c; });
    req.on('end', () => {
      seen.push({ url: req.url, auth: req.headers.authorization, body: body ? JSON.parse(body) : null });
      if (req.url === '/v1/chat/completions') {
        res.writeHead(200, { 'content-type': 'text/event-stream' });
        res.write('data: {"choices":[{"delta":{"content":"Hi "}}]}\n\n');
        res.end('data: {"choices":[{"delta":{"content":"there"}}]}\n\ndata: [DONE]\n\n');
      } else if (req.url === '/v1/models') {
        res.writeHead(200, { 'content-type': 'application/json' });
        res.end(JSON.stringify({ data: [{ id: 'gpt-b' }, { id: 'gpt-a' }] }));
      } else { res.writeHead(404); res.end('{}'); }
    });
  });
  const config = loadConfig({ REPO_MODE: 'mock', OLCHAT_BASE_PATH: '/olchat-api', JWT_ACCESS_SECRET: 'a', JWT_REFRESH_SECRET: 'b', BCRYPT_ROUNDS: '4' });
  const app = await buildApp({ config, repository: new MemoryRepository() });
  const address = await app.listen({ port: 0, host: '127.0.0.1' });
  const api = `${address}/olchat-api`;
  try {
    const reg = await fetch(`${api}/auth/register`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ username: 'webuser', password: 'Password123' }) }).then((r) => r.json());
    const auth = { authorization: `Bearer ${reg.accessToken}`, 'content-type': 'application/json' };
    const payload = { provider: 'openai', baseUrl: `${upstream.base}/v1`, apiKey: 'sk-test', model: 'gpt-x', messages: [{ role: 'user', content: 'hello' }], temperature: 0.5, maxTokens: 100 };

    const noAuth = await fetch(`${api}/ai/chat`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(payload) });
    assert.equal(noAuth.status, 401);

    const res = await fetch(`${api}/ai/chat`, { method: 'POST', headers: auth, body: JSON.stringify(payload) });
    assert.equal(res.status, 200);
    assert.match(res.headers.get('content-type'), /text\/event-stream/);
    const text = await res.text();
    const events = text.split('\n\n').filter(Boolean).map((chunk) => JSON.parse(chunk.replace(/^data: /, '')));
    assert.deepEqual(events, [{ type: 'delta', text: 'Hi ' }, { type: 'delta', text: 'there' }, { type: 'done' }]);
    assert.equal(seen[0].url, '/v1/chat/completions'); assert.equal(seen[0].auth, 'Bearer sk-test');
    assert.equal(seen[0].body.model, 'gpt-x'); assert.equal(seen[0].body.stream, true); assert.equal(seen[0].body.messages[0].content, 'hello');

    const models = await fetch(`${api}/ai/models`, { method: 'POST', headers: auth, body: JSON.stringify({ provider: 'openai', baseUrl: `${upstream.base}/v1`, apiKey: 'sk-test' }) }).then((r) => r.json());
    assert.deepEqual(models.items, ['gpt-a', 'gpt-b']);

    const bad = await fetch(`${api}/ai/models`, { method: 'POST', headers: auth, body: JSON.stringify({ provider: 'openai_compatible', baseUrl: '', apiKey: 'k' }) });
    assert.equal(bad.status, 400);
    assert.equal((await bad.json()).error.code, 'missing_base_url');

    // An invalid provider on /ai/chat is a normal JSON 400 (before the stream starts).
    const badChat = await fetch(`${api}/ai/chat`, { method: 'POST', headers: auth, body: JSON.stringify({ ...payload, provider: 'nope' }) });
    assert.equal(badChat.status, 400);
    assert.equal((await badChat.json()).error.code, 'invalid_provider');

    // The key is never echoed back by the server.
    assert.ok(!JSON.stringify(models).includes('sk-test'));
  } finally {
    await app.close();
    upstream.server.close();
  }
});

test('web client is served at /olchat/ and /olchat-api/web/ with SPA fallback, API 404s stay JSON', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'olchat-web-'));
  fs.writeFileSync(path.join(dir, 'index.html'), '<!doctype html><title>OLChat</title><div id="root"></div>');
  fs.mkdirSync(path.join(dir, 'assets'));
  fs.writeFileSync(path.join(dir, 'assets', 'app.js'), 'console.log("olchat")');
  fs.writeFileSync(path.join(dir, 'manifest.webmanifest'), '{"name":"OLChat"}');
  const config = loadConfig({ REPO_MODE: 'mock', OLCHAT_BASE_PATH: '/olchat-api', JWT_ACCESS_SECRET: 'a', JWT_REFRESH_SECRET: 'b', BCRYPT_ROUNDS: '4', OLCHAT_WEB_DIR: dir });
  const app = await buildApp({ config, repository: new MemoryRepository() });
  try {
    for (const url of ['/olchat/', '/olchat-api/web/']) {
      const res = await app.inject({ method: 'GET', url });
      assert.equal(res.statusCode, 200, `${url}: ${res.body}`);
      assert.match(res.headers['content-type'], /text\/html/);
      assert.match(res.body, /<div id="root">/);
    }
    for (const base of ['/olchat', '/olchat-api/web']) {
      const asset = await app.inject({ method: 'GET', url: `${base}/assets/app.js` });
      assert.equal(asset.statusCode, 200, base);
      assert.match(asset.body, /olchat/);
      const manifest = await app.inject({ method: 'GET', url: `${base}/manifest.webmanifest` });
      assert.equal(manifest.statusCode, 200, base);
      assert.match(manifest.headers['content-type'], /manifest\+json|application\/json/);
      const spa = await app.inject({ method: 'GET', url: `${base}/some/client/route` });
      assert.equal(spa.statusCode, 200, base);
      assert.match(spa.body, /<div id="root">/);
    }
    const redirect = await app.inject({ method: 'GET', url: '/olchat' });
    assert.equal(redirect.statusCode, 302);
    assert.equal(redirect.headers.location, '/olchat/');
    const redirectFallback = await app.inject({ method: 'GET', url: '/olchat-api/web' });
    assert.equal(redirectFallback.statusCode, 302);
    const missingApi = await app.inject({ method: 'GET', url: '/olchat-api/nope' });
    assert.equal(missingApi.statusCode, 404);
    assert.equal(missingApi.json().error.code, 'not_found');
    const missingAsset = await app.inject({ method: 'GET', url: '/olchat/assets/missing.js' });
    assert.equal(missingAsset.statusCode, 404);
  } finally { await app.close(); fs.rmSync(dir, { recursive: true, force: true }); }
});
