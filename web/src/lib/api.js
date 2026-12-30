// HTTP client for the OLChat server (auth, owned data, discovery, friends, shared groups, sync, AI proxy).
// Tokens and the server URL live in localStorage; AI provider keys live in a separate local store (see config.js)
// and are sent with each AI request only — never stored on the server by this client.

import { parseSseBuffer } from './util.js';

export class ApiError extends Error {
  constructor(message, status = 0, code = 'error') {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

/** Normalizes a user-entered server address. Relative paths ("/olchat-api") resolve against the current origin. */
export function normalizeServerUrl(raw, origin = globalThis.location?.origin || 'https://spacegd.online') {
  let v = String(raw ?? '').trim();
  if (!v) v = '/olchat-api';
  if (v.startsWith('/')) return String(origin).replace(/\/+$/, '') + v.replace(/\/+$/, '');
  if (/^[a-z][a-z0-9+.-]*:/i.test(v) && !/^https?:\/\//i.test(v)) {
    throw new ApiError('The server address must start with https:// (or http:// on your local network).', 0, 'bad_server_url');
  }
  if (!/^https?:\/\//i.test(v)) v = `https://${v}`;
  let u;
  try { u = new URL(v); } catch { throw new ApiError('Enter a valid server address, e.g. https://spacegd.online/olchat-api', 0, 'bad_server_url'); }
  if (u.protocol !== 'https:' && u.protocol !== 'http:') throw new ApiError('The server address must start with https:// (or http:// on your local network).', 0, 'bad_server_url');
  return v.replace(/\/+$/, '');
}

export class OLChatClient {
  constructor({ storage = globalThis.localStorage, origin = globalThis.location?.origin || 'https://spacegd.online', fetchImpl = globalThis.fetch?.bind(globalThis) } = {}) {
    this.storage = storage;
    this.origin = origin;
    this.fetchImpl = fetchImpl;
    this.onAuthChange = null;
    const savedUrl = storage?.getItem?.('olchat_web_server');
    try { this.baseUrl = normalizeServerUrl(savedUrl || '/olchat-api', origin); } catch { this.baseUrl = normalizeServerUrl('/olchat-api', origin); }
    let session = null;
    try { session = JSON.parse(storage?.getItem?.('olchat_web_session') || 'null'); } catch { session = null; }
    this.session = session && session.accessToken ? session : null;
    this._refreshPromise = null;
  }

  get user() { return this.session?.user ?? null; }
  get isSignedIn() { return !!this.session?.accessToken; }

  setBaseUrl(raw) {
    const next = normalizeServerUrl(raw, this.origin);
    this.baseUrl = next;
    try { this.storage?.setItem?.('olchat_web_server', next); } catch { /* storage full/blocked */ }
    return next;
  }

  _saveSession(session) {
    this.session = session;
    try {
      if (session) this.storage?.setItem?.('olchat_web_session', JSON.stringify(session));
      else this.storage?.removeItem?.('olchat_web_session');
    } catch { /* ignore */ }
    try { this.onAuthChange?.(this.user); } catch { /* ignore */ }
  }

  clearSession() { this._saveSession(null); }

  _url(path) {
    if (/^https?:\/\//i.test(path)) return path;
    return `${this.baseUrl}${path.startsWith('/') ? path : `/${path}`}`;
  }

  _headers(auth, extra = {}, hasBody = false) {
    const h = { Accept: 'application/json', ...extra };
    if (hasBody && !h['Content-Type']) h['Content-Type'] = 'application/json';
    if (auth && this.session?.accessToken) h.Authorization = `Bearer ${this.session.accessToken}`;
    return h;
  }

  async refresh() {
    if (!this.session?.refreshToken) { this.clearSession(); return false; }
    if (this._refreshPromise) return this._refreshPromise;
    this._refreshPromise = (async () => {
      try {
        const res = await this.fetchImpl(this._url('/auth/refresh'), {
          method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
          body: JSON.stringify({ refreshToken: this.session.refreshToken }),
        });
        if (!res.ok) { this.clearSession(); return false; }
        const data = await res.json();
        if (!data?.accessToken) { this.clearSession(); return false; }
        this._saveSession({ ...this.session, user: data.user ?? this.session.user, accessToken: data.accessToken, refreshToken: data.refreshToken ?? this.session.refreshToken, expiresIn: data.expiresIn });
        return true;
      } catch { return false; }
      finally { this._refreshPromise = null; }
    })();
    return this._refreshPromise;
  }

  async _rawFetch(path, { method = 'GET', body, auth = true, extraHeaders = {}, signal, retry = true } = {}) {
    const hasBody = body !== undefined;
    const doFetch = () => this.fetchImpl(this._url(path), {
      method, headers: this._headers(auth, extraHeaders, hasBody), body: hasBody ? JSON.stringify(body) : undefined, signal,
    });
    let res;
    try { res = await doFetch(); } catch (e) {
      if (e?.name === 'AbortError') throw e;
      throw new ApiError("Can't reach the server. Check your connection and the server address in Settings.", 0, 'network');
    }
    if (res.status === 401 && auth && retry && this.session?.refreshToken) {
      const ok = await this.refresh();
      if (ok) { try { res = await doFetch(); } catch (e) { if (e?.name === 'AbortError') throw e; throw new ApiError("Can't reach the server. Check your connection.", 0, 'network'); } }
    }
    return res;
  }

  async _parseError(res) {
    let message = `Request failed (${res.status}).`;
    let code = 'error';
    try { const j = await res.json(); if (j?.error?.message) { message = j.error.message; code = j.error.code || code; } } catch { /* not JSON */ }
    if (res.status === 401 && code === 'invalid_refresh_token') { this.clearSession(); }
    return new ApiError(message, res.status, code);
  }

  async request(method, path, body, opts = {}) {
    const res = await this._rawFetch(path, { method, body, ...opts });
    if (!res.ok) throw await this._parseError(res);
    if (res.status === 204) return null;
    const text = await res.text();
    if (!text) return null;
    try { return JSON.parse(text); } catch { return text; }
  }

  get(path, opts) { return this.request('GET', path, undefined, opts); }
  post(path, body, opts) { return this.request('POST', path, body ?? {}, opts); }
  put(path, body, opts) { return this.request('PUT', path, body ?? {}, opts); }
  patch(path, body, opts) { return this.request('PATCH', path, body ?? {}, opts); }
  del(path, body, opts) { return this.request('DELETE', path, body, opts); }

  // ---------- auth ----------
  async _applyAuth(data) {
    if (!data?.accessToken) throw new ApiError('The server did not return a session.', 0, 'bad_response');
    this._saveSession({ user: data.user, accessToken: data.accessToken, refreshToken: data.refreshToken, expiresIn: data.expiresIn });
    return data.user;
  }
  async login(username, password) {
    return this._applyAuth(await this.post('/auth/login', { username: String(username || '').trim(), password }, { auth: false }));
  }
  async register({ username, password, email = '', inviteCode = '' }) {
    const body = { username: String(username || '').trim(), password };
    if (String(email || '').trim()) body.email = String(email).trim();
    if (String(inviteCode || '').trim()) body.inviteCode = String(inviteCode).trim();
    return this._applyAuth(await this.post('/auth/register', body, { auth: false }));
  }
  async logout() {
    const rt = this.session?.refreshToken;
    try { if (rt) await this.post('/auth/logout', { refreshToken: rt }, { auth: false }); } catch { /* best effort */ }
    this.clearSession();
  }
  async testConnection() {
    return this.get('/health', { auth: false });
  }
  updateProfile(patch) { return this.patch('/me', patch); }
  changePassword(currentPassword, newPassword) { return this.post('/me/password', { currentPassword, newPassword }); }
  /** Re-reads GET /me so role flags (moderator/admin) are current without re-login. */
  async refreshMe() {
    if (!this.isSignedIn) return null;
    try {
      const user = await this.get('/me');
      if (user?.id) this._saveSession({ ...this.session, user });
      return user;
    } catch { return null; }
  }

  // ---------- AI proxy ----------
  async chatStream(payload, { onDelta, onEvent, signal } = {}) {
    const res = await this._rawFetch('/ai/chat', { method: 'POST', body: payload, signal, extraHeaders: { Accept: 'text/event-stream' } });
    if (!res.ok) throw await this._parseError(res);
    if (!res.body) throw new ApiError('The server returned an empty response.', 0, 'empty_stream');
    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buf = '';
    let text = '';
    try {
      while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        buf += decoder.decode(value, { stream: true });
        const parsed = parseSseBuffer(buf);
        buf = parsed.rest;
        for (const ev of parsed.events) {
          onEvent?.(ev);
          if (ev.type === 'delta') {
            const d = String(ev.text ?? '');
            text += d;
            onDelta?.(d, text);
          } else if (ev.type === 'error') {
            const err = new ApiError(ev.message || 'The AI provider returned an error.', ev.status || 0, ev.kind || 'provider');
            err.partial = text;
            throw err;
          } else if (ev.type === 'done') {
            try { await reader.cancel(); } catch { /* ignore */ }
            return { text };
          }
        }
      }
    } finally {
      try { reader.releaseLock(); } catch { /* ignore */ }
    }
    return { text };
  }
  listModels({ provider, apiKey = '', baseUrl = '' }) {
    const body = { provider };
    if (apiKey) body.apiKey = apiKey;
    if (baseUrl) body.baseUrl = baseUrl;
    return this.post('/ai/models', body).then((r) => r?.items || []);
  }

  // ---------- domain helpers ----------
  feed(limit = 10) { return this.get(`/feed?limit=${limit}`); }
  searchCharacters({ q = '', sort = 'new', category = '', tag = '', page = 1, pageSize = 24, mine = false } = {}) {
    const p = new URLSearchParams();
    if (q.trim()) p.set('q', q.trim());
    if (sort) p.set('sort', sort);
    if (category) p.set('category', category);
    if (tag) p.set('tag', tag);
    if (mine) p.set('mine', '1'); else { p.set('page', String(page)); p.set('pageSize', String(pageSize)); }
    return this.get(`/characters?${p.toString()}`);
  }
  myPublishedCharacters() { return this.get('/characters?mine=1&pageSize=1000'); }
  likeCharacter(id) { return this.post(`/characters/${id}/like`, {}); }
  unlikeCharacter(id) { return this.del(`/characters/${id}/like`); }
  listComments(id) { return this.get(`/characters/${id}/comments?limit=50`); }
  addComment(id, body) { return this.post(`/characters/${id}/comments`, { body }); }
  deleteComment(commentId) { return this.del(`/comments/${commentId}`); }
  /** Moderator/admin: removes any public character from the server directory. */
  adminDeleteCharacter(characterId) { return this.del(`/admin/characters/${characterId}`); }
  creator(id) { return this.get(`/users/${id}`); }
  creatorCharacters(id) { return this.get(`/users/${id}/characters?pageSize=50`); }
  follow(id) { return this.post(`/users/${id}/follow`, {}); }
  unfollow(id) { return this.del(`/users/${id}/follow`); }

  friendsOverview() { return this.get('/friends'); }
  searchUsers(q) { return this.get(`/users/search?q=${encodeURIComponent(q)}`); }
  sendFriendRequest(username) { return this.post('/friends/requests', { username }); }
  acceptFriendRequest(id) { return this.post(`/friends/requests/${id}/accept`, {}); }
  declineFriendRequest(id) { return this.post(`/friends/requests/${id}/decline`, {}); }
  removeFriend(userId) { return this.del(`/friends/${userId}`); }

  groups() { return this.get('/groups'); }
  groupInvites() { return this.get('/groups/invites'); }
  createGroup(body) { return this.post('/groups', body); }
  getGroup(id) { return this.get(`/groups/${id}`); }
  renameGroup(id, name) { return this.patch(`/groups/${id}`, { name }); }
  inviteToGroup(groupId, userId) { return this.post(`/groups/${groupId}/invites`, { userId }); }
  acceptGroupInvite(id) { return this.post(`/groups/invites/${id}/accept`, {}); }
  declineGroupInvite(id) { return this.post(`/groups/invites/${id}/decline`, {}); }
  leaveGroup(id) { return this.del(`/groups/${id}/members/me`); }
  groupMessages(id, since = 0) { return this.get(`/groups/${id}/messages?since=${encodeURIComponent(since)}`); }
  postGroupMessage(id, body) { return this.post(`/groups/${id}/messages`, body); }
}
