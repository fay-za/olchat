import React, { useCallback, useEffect, useRef, useState } from 'react';
import { OLChatClient } from './lib/api.js';
import { DataStore } from './lib/store.js';
import { kvGet, kvSet } from './lib/idb.js';
import { loadAiState, saveAiState as persistAiState, loadPrefs, savePrefs } from './lib/config.js';
import { useStoreVersion } from './lib/react.js';
import { Avatar } from './components/ui.jsx';
import AuthScreen from './screens/AuthScreen.jsx';
import ChatsScreen from './screens/ChatsScreen.jsx';
import CharactersScreen from './screens/CharactersScreen.jsx';
import DiscoverScreen from './screens/DiscoverScreen.jsx';
import FriendsScreen from './screens/FriendsScreen.jsx';
import SettingsScreen from './screens/SettingsScreen.jsx';
import ChatScreen from './screens/ChatScreen.jsx';

const TABS = [
  { id: 'chats', label: 'Chats', icon: '💬' },
  { id: 'characters', label: 'Characters', icon: '🎭' },
  { id: 'discover', label: 'Discover', icon: '🔍' },
  { id: 'friends', label: 'Friends', icon: '👥' },
  { id: 'settings', label: 'Settings', icon: '⚙' },
];

export default function App() {
  const [client] = useState(() => new OLChatClient());
  const [store] = useState(() => new DataStore());
  const [me, setMe] = useState(client.user);
  const [ready, setReady] = useState(false);
  const [tab, setTab] = useState('chats');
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

  // Auth changes (login, logout, expired refresh token) come from the client.
  useEffect(() => {
    client.onAuthChange = (user) => {
      setMe(user);
      if (!user) { setReady(false); setActiveChatId(null); setTab('chats'); }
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

  // Theme.
  useEffect(() => {
    const apply = () => {
      const resolved = prefs.theme === 'auto'
        ? (window.matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark')
        : prefs.theme;
      document.documentElement.dataset.theme = resolved;
    };
    apply();
    if (prefs.theme !== 'auto') return undefined;
    const mq = window.matchMedia('(prefers-color-scheme: light)');
    mq.addEventListener?.('change', apply);
    return () => mq.removeEventListener?.('change', apply);
  }, [prefs.theme]);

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
  const goTab = useCallback((next) => { setActiveChatId(null); setTab(next); }, []);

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
    setActiveChatId(null); setTab('chats'); setReady(false);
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
          <nav className="tabs" aria-label="Main sections">
            {TABS.map((t) => (
              <button key={t.id} className={`tab${tab === t.id ? ' active' : ''}`} onClick={() => setTab(t.id)}>
                <span aria-hidden="true">{t.icon}</span>{t.label}
              </button>
            ))}
          </nav>
          <main className={`content${tab === 'settings' || tab === 'characters' ? ' narrow' : ''}`}>
            {tab === 'chats' ? <ChatsScreen app={app} /> : null}
            {tab === 'characters' ? <CharactersScreen app={app} /> : null}
            {tab === 'discover' ? <DiscoverScreen app={app} /> : null}
            {tab === 'friends' ? <FriendsScreen app={app} /> : null}
            {tab === 'settings' ? <SettingsScreen app={app} /> : null}
          </main>
        </>
      )}
      <div className="toast-wrap" aria-live="polite">
        {toasts.map((t) => <div key={t.id} className={`toast ${t.kind}`}>{t.text}</div>)}
      </div>
    </div>
  );
}
