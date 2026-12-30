import React, { useCallback, useEffect, useRef, useState } from 'react';
import { OLChatClient } from './lib/api.js';
import { DataStore } from './lib/store.js';
import { kvGet, kvSet } from './lib/idb.js';
import { loadAiState, saveAiState as persistAiState, loadPrefs, savePrefs, THEMES } from './lib/config.js';
import { useStoreVersion } from './lib/react.js';
import { Avatar, MwNavigationBar } from './components/ui.jsx';
import AuthScreen from './screens/AuthScreen.jsx';
import HomeScreen from './screens/HomeScreen.jsx';
import CreateScreen from './screens/CreateScreen.jsx';
import ChatsScreen from './screens/ChatsScreen.jsx';
import SettingsScreen from './screens/SettingsScreen.jsx';
import ChatScreen from './screens/ChatScreen.jsx';

const TABS = [
  { id: 'home', label: 'Home', icon: 'home' },
  { id: 'create', label: 'Create', icon: 'add_circle' },
  { id: 'chats', label: 'Chats', icon: 'chat' },
  { id: 'settings', label: 'Settings', icon: 'settings' },
];

const initialTab = () => { const h = (globalThis.location?.hash || '').replace(/^#/, ''); return TABS.some((t) => t.id === h) ? h : 'home'; };

export default function App() {
  const [client] = useState(() => new OLChatClient());
  const [store] = useState(() => new DataStore());
  const [me, setMe] = useState(client.user);
  const [ready, setReady] = useState(false);
  const [tab, setTab] = useState(initialTab);
  const [activeChatId, setActiveChatId] = useState(null);
  const [toasts, setToasts] = useState([]);
  const [prefs, setPrefs] = useState(loadPrefs);
  const [aiState, setAiState] = useState(loadAiState);
  useStoreVersion(store);
  const toastSeq = useRef(0);
  const syncTimer = useRef(null);

  const notify = useCallback((text, kind = 'info') => {
    if (!text) return;
    const id = ++toastSeq.current;
    setToasts((cur) => [...cur.slice(-3), { id, text, kind }]);
    window.setTimeout(() => setToasts((cur) => cur.filter((t) => t.id !== id)), kind === 'error' ? 6000 : 3200);
  }, []);

  useEffect(() => {
    try { if (window.location.hash.replace(/^#/, '') !== tab) window.history.replaceState(null, '', `#${tab}`); } catch { /* ignore */ }
  }, [tab]);

  // Auth changes (login, logout, expired refresh token) come from the client.
  useEffect(() => {
    client.onAuthChange = (user) => {
      setMe(user);
      if (!user) { setReady(false); setActiveChatId(null); setTab('home'); }
    };
    return () => { client.onAuthChange = null; };
  }, [client]);

  // Load this account's local data, then push/pull with the server.
  useEffect(() => {
    if (!me) return undefined;
    let alive = true;
    setReady(false);
    (async () => {
      const saved = await kvGet(`state_${me.id}`);
      if (!alive) return;
      if (saved && typeof saved === 'object') {
        store.hydrate(saved);
        store.meta.ownerId = me.id;
      } else {
        store.reset(me.id);
      }
      setReady(true);
      // Refresh the stored user object so moderator/admin role flags are current without signing in again.
      client.refreshMe();
      await store.sync(client, { silent: true });
    })();
    return () => { alive = false; };
  }, [me?.id, client, store]);

  // Persist local data to IndexedDB (debounced on every change, local or sync-applied).
  useEffect(() => {
    if (!me || !ready) return undefined;
    let timer = null;
    const unsub = store.subscribe(() => {
      window.clearTimeout(timer);
      timer = window.setTimeout(() => { kvSet(`state_${me.id}`, store.serialize()); }, 250);
    });
    return () => { window.clearTimeout(timer); unsub(); };
  }, [store, me?.id, ready]);

  // Auto-sync shortly after local edits (only for real local mutations, not for sync-applied changes).
  useEffect(() => {
    if (!me || !ready) return undefined;
    let timer = null;
    const unsub = store.subscribe((reason) => {
      if (reason !== 'local' || !store.dirtyCount() || store.syncing) return;
      window.clearTimeout(timer);
      timer = window.setTimeout(() => { store.sync(client, { silent: true }); }, 1200);
    });
    return () => { window.clearTimeout(timer); unsub(); };
  }, [store, client, me?.id, ready]);

  // Periodic sync + sync when the tab becomes visible or the browser comes back online.
  useEffect(() => {
    if (!me || !ready) return undefined;
    const tick = () => { if (document.visibilityState === 'visible') store.sync(client, { silent: true }); };
    const id = window.setInterval(tick, 20000);
    const onVis = () => { if (document.visibilityState === 'visible') tick(); };
    window.addEventListener('online', tick);
    document.addEventListener('visibilitychange', onVis);
    return () => { window.clearInterval(id); window.removeEventListener('online', tick); document.removeEventListener('visibilitychange', onVis); };
  }, [store, client, me?.id, ready]);

  // Theme + appearance (matches the Android app's built-in theme presets and bubble/text options).
  useEffect(() => {
    const apply = () => {
      const mq = window.matchMedia('(prefers-color-scheme: light)');
      const key = prefs.theme === 'system' || prefs.theme === 'auto' ? (mq.matches ? 'light' : 'dark') : prefs.theme;
      const theme = THEMES[key] || THEMES.dark;
      const c = theme.colors;
      const r = document.documentElement;
      r.dataset.theme = theme.dark ? 'dark' : 'light';
      r.dataset.avatars = prefs.showAvatars === false ? 'false' : 'true';
      const set = (name, value) => r.style.setProperty(name, value);
      set('--bg', c.bg); set('--bg-elev', c.elev); set('--bg-elev2', c.elev2); set('--bg-input', c.input);
      set('--text', c.text); set('--muted', c.muted); set('--accent', c.accent); set('--accent-strong', c.accentStrong);
      set('--accent-soft', `color-mix(in srgb, ${c.accent} 18%, transparent)`);
      set('--user-bubble', c.user); set('--bubble-char', c.char);
      set('--border', c.border); set('--border-strong', c.borderStrong);
      set('--danger', c.danger); set('--ok', c.ok); set('--warn', c.warn); set('--on-accent', c.onAccent);
      set('--bubble-radius', `${prefs.bubbleRadius ?? 18}px`);
      set('--bubble-opacity', String(prefs.bubbleOpacity ?? 1));
      set('--chat-font-size', `${prefs.fontSize ?? 16}px`);
      set('--msg-spacing', `${prefs.messageSpacing ?? 8}px`);
      const meta = document.querySelector('meta[name="theme-color"]');
      if (meta) meta.setAttribute('content', c.bg);
    };
    apply();
    if (prefs.theme !== 'system' && prefs.theme !== 'auto') return undefined;
    const mq = window.matchMedia('(prefers-color-scheme: light)');
    mq.addEventListener?.('change', apply);
    return () => mq.removeEventListener?.('change', apply);
  }, [prefs]);

  const syncNow = useCallback(async ({ toast = true } = {}) => {
    const res = await store.sync(client, { silent: !toast });
    if (res?.error && toast) notify(res.error.message || 'Sync failed.', 'error');
    return res;
  }, [store, client, notify]);

  const syncSoon = useCallback(() => {
    window.clearTimeout(syncTimer.current);
    syncTimer.current = window.setTimeout(() => {
      if (!store.syncing) store.sync(client, { silent: true });
    }, 500);
  }, [store, client]);

  const openChat = useCallback((id) => { setActiveChatId(id); }, []);
  const closeChat = useCallback(() => { setActiveChatId(null); }, []);
  const goTab = useCallback((next) => { setActiveChatId(null); setTab(next === 'characters' || next === 'discover' || next === 'friends' ? 'home' : next); }, []);

  const openChatWithCharacter = useCallback((characterId) => {
    if (!store.get('characters', characterId)) { notify('That character is no longer in your library.', 'error'); return; }
    const chat = store.latestChatForCharacter(characterId) || store.createChat({ characterIds: [characterId] });
    setActiveChatId(chat.id);
    setTab('chats');
  }, [store, notify]);

  const saveAi = useCallback((next) => { persistAiState(next); setAiState(next); }, []);
  const updatePrefs = useCallback((next) => { savePrefs(next); setPrefs(next); }, []);

  const changeServer = useCallback((raw) => {
    const previous = client.baseUrl;
    const next = client.setBaseUrl(raw);
    if (next !== previous && client.isSignedIn()) {
      // Never send a session token to a different server.
      client.clearSession();
      notify('Server address saved. Sign in on the new server.', 'ok');
    } else {
      notify('Server address saved.', 'ok');
    }
    return next;
  }, [client, notify]);

  const logout = useCallback(async () => {
    await client.logout();
    setActiveChatId(null); setTab('home'); setReady(false);
  }, [client]);

  const app = {
    client, store, me, aiState, prefs, notify, openChat, closeChat, openChatWithCharacter, goTab,
    syncSoon, syncNow, saveAiState: saveAi, updatePrefs, changeServer, logout,
  };

  if (!me) return <AuthScreen client={client} onAuthed={(u) => setMe(u)} />;

  if (!ready) {
    return (
      <div className="auth-page">
        <div className="center">
          <img className="auth-logo" style={{ margin: '0 auto 12px' }} src="./icon.svg" alt="" />
          <h2>OLChat</h2>
          <div className="small muted mt">Loading your library…</div>
        </div>
      </div>
    );
  }

  const syncError = store.meta.lastSync?.error;
  const pending = store.dirtyCount();

  return (
    <div className="app-shell">
      {activeChatId ? (
        <ChatScreen app={app} chatId={activeChatId} />
      ) : (
        <>
          <header className="app-header">
            <div className="brand"><img className="brand-logo" src="./icon.svg" alt="" /><span>OLChat</span></div>
            <div className="header-spacer" />
            <button className={`sync-chip${store.syncing ? ' syncing' : syncError ? ' error' : ''}`} onClick={() => syncNow({ toast: true })} title={syncError || 'Sync now'}>
              <span className="dot" />
              {store.syncing ? 'Syncing…' : pending ? `${pending} pending` : syncError ? 'Sync error' : 'Synced'}
            </button>
            <div className="header-user"><Avatar name={me.username} size={28} /><span className="ellipsis header-username">{me.username}</span></div>
          </header>
          <main className={`content${tab === 'settings' || tab === 'create' ? ' narrow' : ''}`}>
            {tab === 'home' || tab === 'characters' || tab === 'discover' ? <HomeScreen app={app} /> : null}
            {tab === 'create' ? <CreateScreen app={app} /> : null}
            {tab === 'chats' ? <ChatsScreen app={app} /> : null}
            {tab === 'settings' ? <SettingsScreen app={app} /> : null}
          </main>
          <div className="mw-nav-wrap">
            <MwNavigationBar items={TABS} value={tab === 'characters' || tab === 'discover' || tab === 'friends' ? 'home' : tab} onChange={(id) => { if (id) setTab(id); }} />
          </div>
        </>
      )}
      <div className="toast-wrap" aria-live="polite">
        {toasts.map((t) => <div key={t.id} className={`toast ${t.kind}`}>{t.text}</div>)}
      </div>
    </div>
  );
}
