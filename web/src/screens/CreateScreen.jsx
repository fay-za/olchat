import React, { useRef, useState } from 'react';
import { MwButton, SectionTitle, ErrorBox, MdIcon } from '../components/ui.jsx';
import { parseCardJson, extractCardFromPng } from '../lib/cardCodec.js';
import CharacterEditor from './CharacterEditor.jsx';
import { NewChatModal } from './ChatsScreen.jsx';
import { PersonaModal, ScenarioModal } from './ChatModals.jsx';

/** App-style Create tab: new character/persona/scenario/group plus Character Card import. */
export default function CreateScreen({ app }) {
  const { store, me, notify, syncSoon } = app;
  const [editor, setEditor] = useState(false);
  const [personaOpen, setPersonaOpen] = useState(false);
  const [scenarioOpen, setScenarioOpen] = useState(false);
  const [groupOpen, setGroupOpen] = useState(false);
  const [error, setError] = useState('');
  const fileRef = useRef(null);

  const importCard = async (e) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setError('');
    try {
      const buf = await file.arrayBuffer();
      const bytes = new Uint8Array(buf);
      const isPng = bytes.length > 8 && bytes[0] === 0x89 && bytes[1] === 0x50;
      const card = isPng ? extractCardFromPng(bytes) : parseCardJson(new TextDecoder().decode(bytes));
      const created = store.createCharacter(card, me);
      syncSoon();
      notify(`Imported “${created.name}” into your library.`, 'ok');
    } catch (err) { setError(err.message || 'Could not import that card.'); }
  };

  const actions = [
    { id: 'character', icon: 'face', title: 'New character', text: 'Write a character from scratch with greeting, personality and example dialogue.', onClick: () => setEditor(true) },
    { id: 'import', icon: 'upload_file', title: 'Import character card', text: 'Import a Character Card V2 JSON or PNG file into your library.', onClick: () => fileRef.current?.click() },
    { id: 'persona', icon: 'account_circle', title: 'New persona', text: 'Create a persona for how you appear in chats.', onClick: () => setPersonaOpen(true) },
    { id: 'scenario', icon: 'auto_stories', title: 'New scenario', text: 'Create ordered story beats a character can follow.', onClick: () => setScenarioOpen(true) },
    { id: 'group', icon: 'group', title: 'New group chat', text: 'Chat with several characters in one conversation.', onClick: () => setGroupOpen(true) },
  ];

  return (
    <div className="create-screen">
      <h2>Create</h2>
      <div className="small muted mb">Characters, personas, scenarios, group chats and cards</div>
      <ErrorBox error={error} />
      <input ref={fileRef} type="file" accept=".json,.png,application/json,image/png" style={{ display: 'none' }} onChange={importCard} />
      <div className="create-grid">
        {actions.map((a) => (
          <button key={a.id} className="create-card" onClick={a.onClick}>
            <span className="create-card-icon"><MdIcon name={a.icon} size={24} /></span>
            <span className="grow">
              <strong>{a.title}</strong>
              <span className="small muted create-card-text">{a.text}</span>
            </span>
            <MdIcon name="chevron_right" size={22} className="create-card-arrow" />
          </button>
        ))}
      </div>
      <SectionTitle>Tips</SectionTitle>
      <div className="card small muted">
        Character Card V2 files exported from OLChat or other apps can be imported as JSON or PNG (the card is stored in the PNG's <code>chara</code> chunk). Everything stays in your library and syncs with your account.
      </div>
      {editor ? <CharacterEditor app={app} character={null} onClose={() => setEditor(false)} /> : null}
      {personaOpen ? <PersonaModal app={app} onClose={() => setPersonaOpen(false)} /> : null}
      {scenarioOpen ? <ScenarioModal app={app} onClose={() => setScenarioOpen(false)} /> : null}
      {groupOpen ? <NewChatModal app={app} onClose={() => setGroupOpen(false)} onNoCharacters={() => setGroupOpen(false)} /> : null}
    </div>
  );
}
