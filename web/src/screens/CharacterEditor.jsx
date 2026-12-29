import React, { useState } from 'react';
import { Modal, Field, Avatar, ErrorBox } from '../components/ui.jsx';
import { compressImageFile } from '../lib/image.js';
import { charAvatar } from '../lib/util.js';

const EMPTY = {
  name: '', tagline: '', description: '', personality: '', scenarioText: '', greeting: '', exampleDialogue: '',
  pronouns: 'none', category: '', language: 'en', visibility: 'private', tags: '',
};

export default function CharacterEditor({ app, character, onClose }) {
  const { store, me, notify } = app;
  const [form, setForm] = useState(() => character ? {
    name: character.name || '', tagline: character.tagline || '', description: character.description || '',
    personality: character.personality || '', scenarioText: character.scenarioText || '', greeting: character.greeting || '',
    exampleDialogue: character.exampleDialogue || '', pronouns: character.pronouns || 'none', category: character.category || '',
    language: character.language || 'en', visibility: character.visibility || 'private', tags: (character.tags || []).join(', '),
  } : EMPTY);
  const [avatarData, setAvatarData] = useState(() => (character ? charAvatar(character) : null));
  const [avatarBusy, setAvatarBusy] = useState(false);
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);

  const set = (k) => (e) => setForm((f) => ({ ...f, [k]: e.target.value }));

  const onPickImage = async (e) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    if (!file.type.startsWith('image/')) { setError('Pick an image file (PNG, JPEG or WebP).'); return; }
    setAvatarBusy(true); setError('');
    try {
      const data = await compressImageFile(file, 16000, 384);
      if (!data) setError('Could not read that image. Try a different file.');
      else setAvatarData(data);
    } catch { setError('Could not process that image.'); }
    finally { setAvatarBusy(false); }
  };

  const save = () => {
    if (saving) return;
    if (!form.name.trim()) { setError('Give the character a name.'); return; }
    setSaving(true); setError('');
    try {
      if (character) {
        store.updateCharacter(character.id, { ...form, avatarData: avatarData || null });
        notify('Character saved.', 'ok');
      } else {
        const created = store.createCharacter({ ...form, avatarData: avatarData || null }, me);
        notify(`“${created.name}” added to your library.`, 'ok');
      }
      onClose?.();
    } catch (err) { setError(err.message || 'Could not save.'); }
    finally { setSaving(false); }
  };

  const deleteCharacter = () => {
    if (!character) return;
    if (!window.confirm(`Delete “${character.name}” from your library? Chats with this character stay in your chat list.`)) return;
    store.deleteCharacter(character.id);
    notify('Character deleted.');
    onClose?.();
  };

  const published = !!character?.card?.local?.serverId;

  return (
    <Modal title={character ? `Edit ${character.name}` : 'New character'} onClose={onClose} wide
      footer={<>
        <div className="row wrap">
          {character ? <button className="btn danger small" onClick={deleteCharacter}>Delete</button> : null}
          {published ? <span className="badge ok">Published to directory</span> : null}
        </div>
        <div className="row">
          <button className="btn ghost" onClick={onClose}>Cancel</button>
          <button className="btn primary" onClick={save} disabled={saving}>{saving ? 'Saving…' : 'Save'}</button>
        </div>
      </>}>
      <ErrorBox error={error} />
      <div className="row" style={{ alignItems: 'flex-start', gap: 14 }}>
        <div className="col" style={{ alignItems: 'center', gap: 6 }}>
          <Avatar character={{ name: form.name || '?' }} src={avatarData} size={76} square />
          <div className="row" style={{ gap: 4 }}>
            <label className="btn small" style={{ cursor: 'pointer' }}>
              {avatarBusy ? 'Compressing…' : avatarData ? 'Change' : 'Add picture'}
              <input type="file" accept="image/*" onChange={onPickImage} style={{ display: 'none' }} disabled={avatarBusy} />
            </label>
            {avatarData ? <button className="btn small ghost" onClick={() => setAvatarData(null)}>Remove</button> : null}
          </div>
          <div className="tiny muted center">Compressed to ≤16 KB</div>
        </div>
        <div className="grow">
          <Field label="Name *"><input className="input" value={form.name} onChange={set('name')} maxLength={120} placeholder="e.g. Mira, the Night Librarian" /></Field>
          <Field label="Tagline"><input className="input" value={form.tagline} onChange={set('tagline')} maxLength={200} placeholder="One line shown in the library and directory" /></Field>
          <div className="row wrap" style={{ alignItems: 'flex-start' }}>
            <div className="grow"><Field label="Pronouns">
              <select className="input" value={form.pronouns} onChange={set('pronouns')}>
                <option value="none">Not set (use name)</option><option value="she/her">she/her</option><option value="he/him">he/him</option><option value="they/them">they/them</option>
              </select></Field></div>
            <div className="grow"><Field label="Visibility">
              <select className="input" value={form.visibility} onChange={set('visibility')}>
                <option value="private">Private (library only)</option><option value="public">Public</option><option value="unlisted">Unlisted</option>
              </select>
              <div className="hint">Publishing uses the Publish button in the library.</div>
            </Field></div>
          </div>
        </div>
      </div>
      <Field label="Description"><textarea className="input" rows={3} value={form.description} onChange={set('description')} placeholder="Who they are, appearance, background…" /></Field>
      <Field label="Personality"><textarea className="input" rows={3} value={form.personality} onChange={set('personality')} placeholder="Traits, tone, quirks, how they speak…" /></Field>
      <Field label="Scenario / setting"><textarea className="input" rows={2} value={form.scenarioText} onChange={set('scenarioText')} placeholder="Where and when the chats happen…" /></Field>
      <Field label="Greeting" hint="The first message inserted when you start a new chat."><textarea className="input" rows={3} value={form.greeting} onChange={set('greeting')} placeholder="*She looks up from her book.* “You're late.”" /></Field>
      <Field label="Example dialogue" hint="Style reference for the model."><textarea className="input" rows={3} value={form.exampleDialogue} onChange={set('exampleDialogue')} placeholder="Optional example of how they reply…" /></Field>
      <div className="row wrap" style={{ alignItems: 'flex-start' }}>
        <div className="grow"><Field label="Tags" hint="Comma separated, up to 20."><input className="input" value={form.tags} onChange={set('tags')} placeholder="fantasy, romance, mystery" /></Field></div>
        <div style={{ width: 150 }}><Field label="Category"><input className="input" value={form.category} onChange={set('category')} maxLength={60} placeholder="Fantasy" /></Field></div>
        <div style={{ width: 100 }}><Field label="Language"><input className="input" value={form.language} onChange={set('language')} maxLength={16} placeholder="en" /></Field></div>
      </div>
    </Modal>
  );
}
