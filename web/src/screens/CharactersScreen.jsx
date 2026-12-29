import React, { useMemo, useState } from 'react';
import { Avatar, Empty, ErrorBox, Loading } from '../components/ui.jsx';
import { charAvatar, formatRelative } from '../lib/util.js';
import { publishCharacter, unpublishCharacter } from '../lib/publishing.js';
import CharacterEditor from './CharacterEditor.jsx';
import { useStoreVersion } from '../lib/react.js';

export default function CharactersScreen({ app }) {
  const version = useStoreVersion(app.store);
  const { store, client, notify, openChatWithCharacter, syncSoon } = app;
  const [query, setQuery] = useState('');
  const [editing, setEditing] = useState(null); // null | 'new' | character
  const [busyId, setBusyId] = useState(null);
  const [error, setError] = useState('');

  const list = useMemo(() => {
    const q = query.trim().toLowerCase();
    return store.list('characters')
      .filter((c) => !q || [c.name, c.tagline, (c.tags || []).join(' ')].some((f) => String(f || '').toLowerCase().includes(q)))
      .sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
  }, [store, query, version]);

  const publish = async (c) => {
    setBusyId(c.id); setError('');
    try {
      const had = !!c.card?.local?.serverId;
      await publishCharacter(client, store, c);
      notify(had ? `Public copy of “${c.name}” updated.` : `“${c.name}” is now published in the directory.`, 'ok');
      syncSoon();
    } catch (e) { setError(e.message || 'Publishing failed.'); }
    finally { setBusyId(null); }
  };

  const unpublish = async (c) => {
    if (!window.confirm(`Remove the public copy of “${c.name}” from the server? Your local character stays in your library.`)) return;
    setBusyId(c.id); setError('');
    try { await unpublishCharacter(client, store, c); notify('Public copy removed. Your library copy is unchanged.', 'ok'); syncSoon(); }
    catch (e) { setError(e.message || 'Unpublishing failed.'); }
    finally { setBusyId(null); }
  };

  const remove = (c) => {
    if (!window.confirm(`Delete “${c.name}” from your library?`)) return;
    store.deleteCharacter(c.id); notify('Character deleted.');
  };

  return (
    <div>
      <div className="row between wrap mb">
        <div>
          <h2>Your characters</h2>
          <div className="small muted">{store.list('characters').length} in your library · synced with your account</div>
        </div>
        <button className="btn primary" onClick={() => setEditing('new')}>+ New character</button>
      </div>
      <ErrorBox error={error} />
      <div className="search-bar">
        <input className="input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search your library…" />
      </div>
      {!list.length ? (
        <Empty title={query ? 'No matching characters' : 'Your library is empty'}>
          {query ? 'Try a different search.' : 'Create a character, or import one from Discover.'}
        </Empty>
      ) : list.map((c) => {
        const serverId = c.card?.local?.serverId;
        const busy = busyId === c.id;
        return (
          <div className="row-card" key={c.id} style={{ alignItems: 'flex-start' }}>
            <Avatar character={c} size={52} square />
            <div className="grow">
              <div className="row wrap" style={{ gap: 6 }}>
                <strong>{c.name}</strong>
                {serverId ? <span className="badge ok">Published</span> : <span className="badge">Local</span>}
                {(c.tags || []).slice(0, 4).map((t) => <span className="badge accent" key={t}>{t}</span>)}
              </div>
              <div className="small muted clamp2" style={{ marginTop: 2 }}>{c.tagline || c.description || 'No description yet.'}</div>
              <div className="tiny muted" style={{ marginTop: 4 }}>Edited {formatRelative(c.updatedAt)}</div>
              <div className="row wrap" style={{ marginTop: 8, gap: 6 }}>
                <button className="btn small primary" onClick={() => openChatWithCharacter(c.id)}>Chat</button>
                <button className="btn small" onClick={() => setEditing(c)}>Edit</button>
                <button className="btn small" onClick={() => publish(c)} disabled={busy}>
                  {busy ? 'Working…' : serverId ? 'Update public copy' : 'Publish…'}
                </button>
                {serverId ? <button className="btn small danger" onClick={() => unpublish(c)} disabled={busy}>Unpublish</button> : null}
                <button className="btn small ghost" onClick={() => remove(c)}>Delete</button>
              </div>
            </div>
          </div>
        );
      })}
      {editing ? (
        <CharacterEditor app={app} character={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />
      ) : null}
    </div>
  );
}
