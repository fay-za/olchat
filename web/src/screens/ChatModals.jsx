import React, { useEffect, useState } from 'react';
import { Modal, Field, ErrorBox, Banner, Avatar, Toggle, MdIcon } from '../components/ui.jsx';
import { resolveAiSettings, providerInfo } from '../lib/config.js';
import { shareChatToServer, leaveSharedGroup } from '../lib/shared.js';
import { useStoreVersion } from '../lib/react.js';

export function ChatSettingsModal({ app, chat, onClose }) {
  useStoreVersion(app.store);
  const { store, client, aiState, notify, closeChat, goTab, syncSoon } = app;
  const [title, setTitle] = useState(chat.title || '');
  const [model, setModel] = useState(chat.model || '');
  const [summary, setSummary] = useState(chat.summaryText || '');
  const [pinText, setPinText] = useState('');
  const [modal, setModal] = useState(null); // 'persona' | 'scenario' | 'invite'
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const personas = store.list('personas');
  const scenarios = store.list('scenarios');
  const pinned = store.pinnedFor(chat.id);
  const defaultPersona = store.defaultPersona();
  const scenario = chat.scenarioId ? store.get('scenarios', chat.scenarioId) : null;
  const state = store.scenarioStateFor(chat.id);
  const activeBeat = scenario ? (scenario.milestones || []).find((m) => !(state?.progress || []).some((p) => p.milestoneId === m.id && (p.status === 'COMPLETED' || p.status === 'SKIPPED'))) : null;
  const current = store.get('chats', chat.id) || chat;

  const saveDetails = async () => {
    setError(''); setBusy(true);
    try {
      const nextTitle = title.trim();
      store.updateChat(chat.id, { title: nextTitle, model: model.trim() || null, summaryText: summary });
      if (current.sharedGroupId && nextTitle) {
        try { await client.renameGroup(current.sharedGroupId, nextTitle); } catch { /* only the group owner can rename it for everyone */ }
      }
      notify('Chat details saved.', 'ok'); syncSoon();
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  };

  const setOption = (patch) => { store.updateChat(chat.id, patch); syncSoon(); };

  const addPin = () => {
    const text = pinText.trim(); if (!text) return;
    store.addPinned(chat.id, text); setPinText(''); syncSoon();
  };

  const share = async () => {
    setError(''); setBusy(true); setNotice('');
    try {
      const group = await shareChatToServer(client, store, current);
      notify(`“${group.name}” is now a shared group. Invite friends to join it.`, 'ok');
      syncSoon();
      setModal('invite');
    } catch (e) { setError(e.message || 'Sharing failed.'); }
    finally { setBusy(false); }
  };

  const leave = async () => {
    if (!current.sharedGroupId) return;
    if (!window.confirm('Leave this shared group? The owner leaving closes the group for everyone. Your local copy of the chat stays in your list.')) return;
    setBusy(true); setError('');
    try { await leaveSharedGroup(client, store, current); notify('You left the shared group. The chat is now a local copy.'); onClose(); syncSoon(); }
    catch (e) { setError(e.message || 'Could not leave the group.'); }
    finally { setBusy(false); }
  };

  const deleteChat = () => {
    if (!window.confirm('Delete this chat and its messages from your account (on the web and the Android app)?')) return;
    store.deleteChat(chat.id);
    notify('Chat deleted.');
    onClose(); closeChat();
  };

  const applyScenario = (scenarioId) => {
    const next = store.updateChat(chat.id, { scenarioId: scenarioId || null });
    if (scenarioId) store.ensureScenarioState(next);
    syncSoon();
  };

  return (
    <Modal title="Chat settings" onClose={onClose} wide>
      <ErrorBox error={error} />
      {notice ? <Banner>{notice}</Banner> : null}

      <div className="card" style={{ padding: 12 }}>
        <div className="card-title">Chat details</div>
        <Field label="Chat title" hint="Leave empty to show the character names.">
          <input className="input" value={title} onChange={(e) => setTitle(e.target.value)} maxLength={200} placeholder="e.g. Rainy night at the library" />
        </Field>
        <div className="row wrap" style={{ alignItems: 'flex-start' }}>
          <div className="grow">
            <Field label="Persona (who you are to the characters)">
              <select className="input" value={chat.personaId || ''} onChange={(e) => setOption({ personaId: e.target.value || null })}>
                <option value="">Default persona{defaultPersona ? ` (${defaultPersona.name})` : ' (none)'}</option>
                {personas.map((p) => <option key={p.id} value={p.id}>{p.name}{p.isDefault ? ' (default)' : ''}</option>)}
              </select>
            </Field>
          </div>
          <button className="btn small" style={{ marginTop: 24 }} onClick={() => setModal('persona')}>Manage personas</button>
        </div>
        <div className="row wrap" style={{ alignItems: 'flex-start' }}>
          <div className="grow">
            <Field label="Scenario">
              <select className="input" value={chat.scenarioId || ''} onChange={(e) => applyScenario(e.target.value)}>
                <option value="">No scenario</option>
                {scenarios.map((s) => <option key={s.id} value={s.id}>{s.title}</option>)}
              </select>
            </Field>
          </div>
          <button className="btn small" style={{ marginTop: 24 }} onClick={() => setModal('scenario')}>Manage scenarios</button>
        </div>
        {scenario ? (
          <div className="prompt-note mb">
            <div className="row between wrap">
              <span><strong>{scenario.title}</strong>{scenario.description ? ` — ${scenario.description}` : ''}</span>
              {activeBeat ? <button className="btn small" onClick={() => { store.completeCurrentBeat(chat.id); notify('Story beat marked complete.'); syncSoon(); }}>Mark beat done</button> : <span className="badge ok">All beats done</span>}
            </div>
            {activeBeat ? <div className="mt small">Current beat: <strong>{activeBeat.title}</strong>{activeBeat.whatMustHappen ? ` — ${activeBeat.whatMustHappen}` : ''}</div> : null}
            <div className="tiny muted mt">{(scenario.milestones || []).map((m) => {
              const p = (state?.progress || []).find((x) => x.milestoneId === m.id);
              const mark = p?.status === 'COMPLETED' ? 'check_circle' : p?.status === 'SKIPPED' ? 'skip_next' : p?.status === 'ACTIVE' ? 'play_circle' : 'radio_button_unchecked';
              return <span key={m.id} style={{ marginRight: 10, display: 'inline-flex', alignItems: 'center', gap: 3 }}><MdIcon name={mark} size={14} /> {m.title}</span>;
            })}</div>
          </div>
        ) : null}
        <Field label="Summary of earlier conversation" hint="Used by the model as long-term memory. You can edit it or let the Android app summarize older messages.">
          <textarea className="input" rows={2} value={summary} onChange={(e) => setSummary(e.target.value)} placeholder="Optional running summary…" />
        </Field>
        <div className="row wrap">
          <div className="grow">
            <Field label="AI provider for this chat">
              <select className="input" value={chat.providerConfigId || ''} onChange={(e) => setOption({ providerConfigId: e.target.value || null })}>
                <option value="">Default from Settings{aiState.configs.length ? ` (${(aiState.configs.find((c) => c.id === aiState.defaultId) || aiState.configs[0]).name})` : ''}</option>
                {aiState.configs.map((c) => <option key={c.id} value={c.id}>{c.name} · {providerInfo(c.provider).label}</option>)}
              </select>
            </Field>
          </div>
          <div style={{ width: 160 }}>
            <Field label="Model override">
              <input className="input" value={model} onChange={(e) => setModel(e.target.value)} placeholder="default" />
            </Field>
          </div>
        </div>
        {!aiState.configs.length ? (
          <div className="small muted mb">No AI providers configured yet. <button className="link-btn" onClick={() => { onClose(); goTab('settings'); }}>Set one up in Settings</button> to get character replies.</div>
        ) : null}
        <button className="btn primary" onClick={saveDetails} disabled={busy}>{busy ? 'Saving…' : 'Save details'}</button>
      </div>

      <div className="card" style={{ padding: 12 }}>
        <div className="card-title">Pinned memories</div>
        <div className="small muted mb">Facts the characters always keep in mind in this chat.</div>
        {pinned.length ? pinned.map((p) => (
          <div className="row" key={p.id} style={{ marginBottom: 6 }}>
            <div className="grow small pre-wrap">{p.text}</div>
            <button className="btn small ghost" onClick={() => { store.deletePinned(p.id); syncSoon(); }}>Remove</button>
          </div>
        )) : <div className="small muted mb">Nothing pinned yet.</div>}
        <div className="row">
          <input className="input grow" value={pinText} onChange={(e) => setPinText(e.target.value)} placeholder="Add a fact to remember…" maxLength={2000} onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); addPin(); } }} />
          <button className="btn" onClick={addPin} disabled={!pinText.trim()}>Add</button>
        </div>
      </div>

      <div className="card" style={{ padding: 12 }}>
        <div className="card-title">Shared group chat</div>
        {current.sharedGroupId ? (
          <>
            <div className="small muted mb">This chat is shared on the server. Friends you invite get the group, its characters and history; new messages and replies sync every few seconds while the chat is open.</div>
            <div className="row wrap">
              <button className="btn primary" onClick={() => setModal('invite')}>Invite friends</button>
              <button className="btn danger" onClick={leave} disabled={busy}>Leave shared group</button>
            </div>
          </>
        ) : (chat.characterIds || []).length > 1 ? (
          <>
            <div className="small muted mb">Share this group chat so your mutual friends can join it. They receive a copy of the group, its characters and its messages; everyone's messages and character replies stay in sync while the chat is open.</div>
            <button className="btn primary" onClick={share} disabled={busy}>{busy ? 'Sharing…' : 'Share with friends…'}</button>
          </>
        ) : (
          <div className="small muted">Only group chats (two or more characters) can be shared. Create a group chat from the Chats tab to chat together with friends.</div>
        )}
      </div>

      <div className="row between mt">
        <button className="btn danger" onClick={deleteChat}>Delete chat</button>
        <button className="btn ghost" onClick={onClose}>Close</button>
      </div>

      {modal === 'persona' ? <PersonaModal app={app} onClose={() => setModal(null)} /> : null}
      {modal === 'scenario' ? <ScenarioModal app={app} onClose={() => setModal(null)} /> : null}
      {modal === 'invite' && current.sharedGroupId ? <InviteFriendsModal app={app} groupId={current.sharedGroupId} onClose={() => setModal(null)} /> : null}
    </Modal>
  );
}

export function InviteFriendsModal({ app, groupId, onClose }) {
  const { client, notify } = app;
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [friends, setFriends] = useState([]);
  const [members, setMembers] = useState([]);
  const [invited, setInvited] = useState({});
  const [busyId, setBusyId] = useState(null);

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const [ov, group] = await Promise.all([
          client.friendsOverview(),
          client.getGroup(groupId).catch(() => null),
        ]);
        if (!alive) return;
        setFriends(ov?.friends || []);
        setMembers(group?.members || []);
      } catch (e) { if (alive) setError(e.message || 'Could not load friends.'); }
      finally { if (alive) setLoading(false); }
    })();
    return () => { alive = false; };
  }, [client, groupId]);

  const invite = async (f) => {
    setBusyId(f.id); setError('');
    try { await client.inviteToGroup(groupId, f.id); setInvited((s) => ({ ...s, [f.id]: true })); notify(`Invited ${f.username}.`, 'ok'); }
    catch (e) { setError(e.message || 'Invite failed.'); }
    finally { setBusyId(null); }
  };

  const memberIds = new Set(members.map((m) => m.id));
  return (
    <Modal title="Invite friends to this group" onClose={onClose}>
      <ErrorBox error={error} />
      {loading ? <div className="muted small">Loading your friends…</div> : (
        <>
          {members.length ? (
            <div className="mb">
              <div className="small muted mb">In this group: {members.map((m) => `${m.username}${m.role === 'owner' ? ' (owner)' : ''}`).join(', ')}</div>
            </div>
          ) : null}
          <div className="small muted mb">Only mutual friends can be invited. They accept under Friends → Group invitations.</div>
          {!friends.length ? <div className="empty">No friends yet. Add friends in the Friends tab first.</div> : friends.map((f) => {
            const isMember = memberIds.has(f.id);
            const isInvited = !!invited[f.id];
            return (
              <div className="user-row" key={f.id}>
                <Avatar name={f.username} size={36} />
                <div className="grow"><strong>{f.username}</strong></div>
                {isMember ? <span className="badge ok">Member</span> : isInvited ? <span className="badge accent">Invited</span> : (
                  <button className="btn small primary" onClick={() => invite(f)} disabled={busyId === f.id}>{busyId === f.id ? 'Inviting…' : 'Invite'}</button>
                )}
              </div>
            );
          })}
        </>
      )}
    </Modal>
  );
}

export function PersonaModal({ app, onClose }) {
  useStoreVersion(app.store);
  const { store, notify, syncSoon } = app;
  const personas = store.list('personas');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [isDefault, setIsDefault] = useState(false);

  const add = () => {
    if (!name.trim()) return;
    const p = store.createPersona({ name, description });
    if (isDefault) store.updatePersona(p.id, { isDefault: true });
    setName(''); setDescription(''); setIsDefault(false);
    notify('Persona added.', 'ok'); syncSoon();
  };

  return (
    <Modal title="Personas" onClose={onClose}>
      <div className="small muted mb">Personas tell the characters who you are — synced with your account.</div>
      {personas.length ? personas.map((p) => (
        <div className="user-row" key={p.id}>
          <Avatar name={p.name} size={36} />
          <div className="grow">
            <div className="row" style={{ gap: 6 }}><strong>{p.name}</strong>{p.isDefault ? <span className="badge accent">Default</span> : null}</div>
            {p.description ? <div className="tiny muted clamp2">{p.description}</div> : null}
          </div>
          {!p.isDefault ? <button className="btn small" onClick={() => { store.updatePersona(p.id, { isDefault: true }); syncSoon(); }}>Make default</button> : null}
          <button className="btn small ghost" onClick={() => { if (window.confirm(`Delete persona “${p.name}”?`)) { store.deletePersona(p.id); syncSoon(); } }}>Delete</button>
        </div>
      )) : <div className="small muted mb">No personas yet.</div>}
      <div className="section-title">Add persona</div>
      <Field label="Name"><input className="input" value={name} onChange={(e) => setName(e.target.value)} placeholder="e.g. Alex" maxLength={80} /></Field>
      <Field label="Description"><textarea className="input" rows={2} value={description} onChange={(e) => setDescription(e.target.value)} placeholder="A few details about you…" maxLength={5000} /></Field>
      <Toggle checked={isDefault} onChange={setIsDefault} label="Use as default persona for chats" />
      <div className="row between mt">
        <button className="btn primary" onClick={add} disabled={!name.trim()}>Add persona</button>
        <button className="btn ghost" onClick={onClose}>Close</button>
      </div>
    </Modal>
  );
}

export function ScenarioModal({ app, onClose }) {
  useStoreVersion(app.store);
  const { store, notify, syncSoon } = app;
  const scenarios = store.list('scenarios');
  const characters = store.list('characters');
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [characterId, setCharacterId] = useState('');
  const [beats, setBeats] = useState('');

  const add = () => {
    if (!title.trim()) return;
    const milestones = beats.split('\n').map((line) => line.trim()).filter(Boolean).slice(0, 50).map((line) => {
      const [t, what, notes] = line.split('|').map((s) => (s || '').trim());
      return { title: t || 'Story beat', whatMustHappen: what || '', notes: notes || '' };
    });
    store.createScenario({ title, description, characterId: characterId || null, milestones });
    setTitle(''); setDescription(''); setCharacterId(''); setBeats('');
    notify('Scenario created. Attach it to a chat in the chat settings.', 'ok'); syncSoon();
  };

  return (
    <Modal title="Scenarios" onClose={onClose}>
      <div className="small muted mb">A scenario guides the story through ordered beats. Attach one to a chat in chat settings; mark beats done as the story progresses.</div>
      {scenarios.length ? scenarios.map((s) => (
        <div className="row-card" key={s.id} style={{ alignItems: 'flex-start' }}>
          <div className="grow">
            <strong>{s.title}</strong>
            <div className="tiny muted">{s.description || 'No description'}{(s.milestones || []).length ? ` · ${s.milestones.length} beat${s.milestones.length === 1 ? '' : 's'}` : ''}</div>
            {(s.milestones || []).length ? <div className="tiny muted mt">{(s.milestones || []).map((m) => m.title).join(' → ')}</div> : null}
          </div>
          <button className="btn small ghost" onClick={() => { if (window.confirm(`Delete scenario “${s.title}”?`)) { store.deleteScenario(s.id); syncSoon(); } }}>Delete</button>
        </div>
      )) : <div className="small muted mb">No scenarios yet.</div>}
      <div className="section-title">New scenario</div>
      <Field label="Title"><input className="input" value={title} onChange={(e) => setTitle(e.target.value)} placeholder="e.g. The Stolen Map" maxLength={160} /></Field>
      <Field label="Description"><textarea className="input" rows={2} value={description} onChange={(e) => setDescription(e.target.value)} placeholder="The premise and goal of the story…" maxLength={5000} /></Field>
      <Field label="Character (optional)">
        <select className="input" value={characterId} onChange={(e) => setCharacterId(e.target.value)}>
          <option value="">Any character</option>
          {characters.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </select>
      </Field>
      <Field label="Story beats (one per line)" hint="Format: Title | What must happen | Notes (optional). They are played in order.">
        <textarea className="input" rows={3} value={beats} onChange={(e) => setBeats(e.target.value)} placeholder="Find the map | The user discovers the torn map in the library | Keep it mysterious" />
      </Field>
      <div className="row between mt">
        <button className="btn primary" onClick={add} disabled={!title.trim()}>Add scenario</button>
        <button className="btn ghost" onClick={onClose}>Close</button>
      </div>
    </Modal>
  );
}
