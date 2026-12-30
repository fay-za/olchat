import React, { useMemo, useState } from 'react';
import { Avatar, Empty, Modal, Field, MdIcon } from '../components/ui.jsx';
import { chatDisplayTitle, chatPreviewText, formatRelative } from '../lib/util.js';
import { useStoreVersion } from '../lib/react.js';

export default function ChatsScreen({ app }) {
  const version = useStoreVersion(app.store);
  const { store, openChat, goTab } = app;
  const [pickerOpen, setPickerOpen] = useState(false);
  const [query, setQuery] = useState('');

  const charsById = useMemo(() => store.charsById(), [store, version]);
  const chats = useMemo(() => store.chats(), [store, version]);
  const shown = chats.filter((c) => {
    const q = query.trim().toLowerCase();
    if (!q) return true;
    const title = chatDisplayTitle(c, charsById).toLowerCase();
    const preview = chatPreviewText(c, store.messagesFor(c.id)).toLowerCase();
    return title.includes(q) || preview.includes(q);
  });

  return (
    <div>
      <div className="row between wrap mb">
        <div>
          <h2>Chats</h2>
          <div className="small muted">Your conversations, synced with the Android app</div>
        </div>
        <button className="btn primary" onClick={() => setPickerOpen(true)}>+ New chat</button>
      </div>
      <div className="search-bar">
        <input className="input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search chats…" />
      </div>
      {!chats.length ? (
        <Empty title="No chats yet">
          {store.list('characters').length
            ? 'Start a new chat with one of your characters.'
            : <>Create a character or import one from Discover to start chatting. <button className="link-btn" onClick={() => setPickerOpen(true)}>Start a chat</button></>}
        </Empty>
      ) : !shown.length ? (
        <Empty title="No matching chats">Try a different search.</Empty>
      ) : (
        <div className="col" style={{ gap: 4 }}>
          {shown.map((chat) => {
            const chars = (chat.characterIds || []).map((id) => charsById[id]).filter(Boolean);
            const title = chatDisplayTitle(chat, charsById);
            const msgs = store.messagesFor(chat.id);
            const preview = chatPreviewText(chat, msgs);
            const last = msgs[msgs.length - 1];
            const unsynced = msgs.some((m) => m.synced === false);
            return (
              <div className="chat-row" key={chat.id} onClick={() => openChat(chat.id)}>
                {chars.length > 1 ? (
                  <div className="avatar-stack">
                    {chars.slice(0, 3).map((c) => <Avatar key={c.id} character={c} size={40} />)}
                  </div>
                ) : (
                  <Avatar character={chars[0] || { name: title }} size={46} />
                )}
                <div className="grow">
                  <div className="row" style={{ gap: 6 }}>
                    <strong className="ellipsis grow">{title}</strong>
                    {chat.sharedGroupId ? <span className="badge accent">Shared{unsynced ? ' · sending…' : ''}</span> : null}
                    {chars.length > 1 && !chat.sharedGroupId ? <span className="badge">Group</span> : null}
                    <span className="tiny muted">{formatRelative(last?.updatedAt || chat.updatedAt)}</span>
                  </div>
                  <div className="small muted ellipsis" style={{ marginTop: 2 }}>{preview}</div>
                </div>
              </div>
            );
          })}
        </div>
      )}
      {pickerOpen ? <NewChatModal app={app} onClose={() => setPickerOpen(false)} onNoCharacters={() => { setPickerOpen(false); goTab('characters'); }} /> : null}
    </div>
  );
}

export function NewChatModal({ app, onClose, onNoCharacters }) {
  const { store, openChat, notify } = app;
  const chars = useMemo(() => store.list('characters').sort((a, b) => (a.name || '').localeCompare(b.name || '')), [store]);
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState([]);
  const [groupTitle, setGroupTitle] = useState('');
  const filtered = chars.filter((c) => !query.trim() || `${c.name} ${c.tagline || ''}`.toLowerCase().includes(query.trim().toLowerCase()));

  const toggle = (id) => setSelected((cur) => (cur.includes(id) ? cur.filter((x) => x !== id) : [...cur, id]));
  const start = () => {
    if (!selected.length) return;
    if (selected.length === 1) {
      const existing = store.latestChatForCharacter(selected[0]);
      if (existing) { openChat(existing.id); onClose(); return; }
    }
    const picked = chars.filter((c) => selected.includes(c.id));
    const title = selected.length > 1 ? (groupTitle.trim() || picked.map((c) => c.name).join(' & ')) : '';
    const chat = store.createChat({ characterIds: selected, title });
    notify(selected.length > 1 ? 'Group chat created.' : 'Chat created.', 'ok');
    openChat(chat.id); onClose();
  };

  return (
    <Modal title="Start a chat" onClose={onClose}
      footer={<>
        <span className="small muted">{selected.length ? `${selected.length} selected${selected.length > 1 ? ' · group chat' : ''}` : 'Pick a character'}</span>
        <div className="row">
          <button className="btn ghost" onClick={onClose}>Cancel</button>
          <button className="btn primary" onClick={start} disabled={!selected.length}>{selected.length > 1 ? 'Start group chat' : 'Start chat'}</button>
        </div>
      </>}>
      {!chars.length ? (
        <Empty title="No characters yet">
          Add one to your library first.
          <div className="mt"><button className="btn primary" onClick={onNoCharacters}>Go to Characters</button></div>
        </Empty>
      ) : (
        <>
          <div className="search-bar"><input className="input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search your characters…" /></div>
          <div className="small muted mb">Pick one character for a one-on-one chat, or several for a group chat (each can reply in turn).</div>
          <div style={{ maxHeight: '44vh', overflowY: 'auto' }}>
            {filtered.map((c) => {
              const on = selected.includes(c.id);
              return (
                <div className={`list-row${on ? ' active' : ''}`} key={c.id} onClick={() => toggle(c.id)}>
                  <Avatar character={c} size={40} />
                  <div className="grow"><strong>{c.name}</strong>{c.tagline ? <div className="tiny muted ellipsis">{c.tagline}</div> : null}</div>
                  <span className="badge accent" style={{ opacity: on ? 1 : 0.35 }}><MdIcon name={on ? 'check' : 'add'} size={15} /></span>
                </div>
              );
            })}
          </div>
          {selected.length > 1 ? (
            <div className="mt"><Field label="Group name (optional)"><input className="input" value={groupTitle} onChange={(e) => setGroupTitle(e.target.value)} placeholder="Leave empty to use the character names" /></Field></div>
          ) : null}
        </>
      )}
    </Modal>
  );
}
