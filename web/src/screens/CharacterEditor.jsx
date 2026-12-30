import React, { useRef, useState } from 'react';
import { Modal, Field, Avatar, ErrorBox, MwButton, MwTextField, MwSwitch, ChipRow } from '../components/ui.jsx';
import { compressImageFile } from '../lib/image.js';
import { charAvatar } from '../lib/util.js';
import { parseCardJson, extractCardFromPng, exportCardObject, embedCardInPng } from '../lib/cardCodec.js';

const EMPTY = {
  name: '', tagline: '', description: '', personality: '', scenarioText: '', greeting: '', exampleDialogue: '',
  pronouns: 'none', category: '', language: 'en', visibility: 'private', tags: '',
};

function downloadBlob(blob, fileName) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = fileName; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1500);
}

function safeFileName(name) {
  return (String(name || 'character').trim().replace(/[^\p{L}\p{N}._-]+/gu, '_').slice(0, 60) || 'character');
}

async function avatarPngBytes(avatarData, name) {
  const img = avatarData ? await new Promise((resolve) => { const i = new Image(); i.onload = () => resolve(i); i.onerror = () => resolve(null); i.src = avatarData; }) : null;
  const canvas = document.createElement('canvas'); canvas.width = 512; canvas.height = 512;
  const ctx = canvas.getContext('2d');
  const grad = ctx.createLinearGradient(0, 0, 512, 512);
  grad.addColorStop(0, '#5b4fd6'); grad.addColorStop(1, '#b85fb0');
  ctx.fillStyle = grad; ctx.fillRect(0, 0, 512, 512);
  if (img) ctx.drawImage(img, 0, 0, 512, 512);
  else {
    ctx.fillStyle = 'rgba(255,255,255,0.92)'; ctx.font = '700 220px system-ui, sans-serif'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
    ctx.fillText((name || '?').trim().charAt(0).toUpperCase() || '?', 256, 276);
  }
  const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/png'));
  if (!blob) throw new Error('Could not create PNG.');
  return new Uint8Array(await blob.arrayBuffer());
}

export default function CharacterEditor({ app, character, onClose, importedCard = null }) {
  const { store, me, notify, syncSoon } = app;
  const initial = importedCard || character;
  const [form, setForm] = useState(() => initial ? {
    name: initial.name || '', tagline: initial.tagline || '', description: initial.description || '',
    personality: initial.personality || '', scenarioText: initial.scenarioText || '', greeting: initial.greeting || '',
    exampleDialogue: initial.exampleDialogue || '', pronouns: initial.pronouns || 'none', category: initial.category || '',
    language: initial.language || 'en', visibility: initial.visibility || 'private', tags: Array.isArray(initial.tags) ? initial.tags.join(', ') : (initial.tags || ''),
  } : EMPTY);
  const [avatarData, setAvatarData] = useState(() => (character ? charAvatar(character) : null));
  const [favorite, setFavorite] = useState(() => !!character?.card?.local?.isFavorite);
  const [avatarBusy, setAvatarBusy] = useState(false);
  const [error, setError] = useState('');
  const [info, setInfo] = useState('');
  const [saving, setSaving] = useState(false);
  const cardInputRef = useRef(null);

  const set = (k) => (v) => setForm((f) => ({ ...f, [k]: v }));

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

  const importCardFile = async (e) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setError(''); setInfo('');
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const isPng = bytes.length > 8 && bytes[0] === 0x89 && bytes[1] === 0x50;
      const card = isPng ? extractCardFromPng(bytes) : parseCardJson(new TextDecoder().decode(bytes));
      setForm({
        name: card.name, tagline: card.tagline, description: card.description, personality: card.personality,
        scenarioText: card.scenarioText, greeting: card.greeting, exampleDialogue: card.exampleDialogue,
        pronouns: card.pronouns, category: card.category, language: card.language, visibility: form.visibility,
        tags: (card.tags || []).join(', '),
      });
      if (isPng) {
        const img = await compressImageFile(file, 16000, 384);
        if (img) setAvatarData(img);
      }
      setInfo(`Imported card “${card.name}”. Review the fields and tap Save.`);
    } catch (err) { setError(err.message || 'Could not import that card.'); }
  };

  const exportJson = () => {
    const card = exportCardObject({
      ...form, tags: form.tags, creatorName: character?.creatorName || me?.username || '',
      card: { local: { attribution: character?.card?.local?.attribution || '', formatRuleEnabled: character?.card?.local?.formatRuleEnabled, sourceType: character?.card?.local?.sourceType || 'LOCAL' } },
    });
    downloadBlob(new Blob([JSON.stringify(card, null, 2)], { type: 'application/json' }), `${safeFileName(form.name)}.json`);
    notify('Character card JSON exported.', 'ok');
  };

  const exportPng = async () => {
    try {
      const bytes = await avatarPngBytes(avatarData, form.name);
      const card = exportCardObject({
        ...form, tags: form.tags, creatorName: character?.creatorName || me?.username || '',
        card: { local: { attribution: character?.card?.local?.attribution || '', formatRuleEnabled: character?.card?.local?.formatRuleEnabled, sourceType: character?.card?.local?.sourceType || 'LOCAL' } },
      });
      const png = embedCardInPng(bytes, card);
      downloadBlob(new Blob([png], { type: 'image/png' }), `${safeFileName(form.name)}.png`);
      notify('Character card PNG exported.', 'ok');
    } catch (err) { setError(err.message || 'Could not export the PNG card.'); }
  };

  const save = () => {
    if (saving) return;
    if (!form.name.trim()) { setError('Give the character a name.'); return; }
    setSaving(true); setError('');
    try {
      if (character) {
        store.updateCharacter(character.id, { ...form, avatarData: avatarData || null, isFavorite: favorite });
        notify('Character saved.', 'ok');
      } else {
        const created = store.createCharacter({ ...form, avatarData: avatarData || null, isFavorite: favorite }, me);
        notify(`“${created.name}” added to your library.`, 'ok');
      }
      syncSoon();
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
          {character ? <MwButton variant="text" danger onClick={deleteCharacter}>Delete</MwButton> : null}
          {published ? <span className="badge ok">Published to directory</span> : null}
        </div>
        <div className="row">
          <MwButton variant="text" onClick={onClose}>Cancel</MwButton>
          <MwButton variant="filled" onClick={save} disabled={saving}>{saving ? 'Saving…' : 'Save'}</MwButton>
        </div>
      </>}>
      <ErrorBox error={error} />
      {info ? <div className="ok-box mb">{info}</div> : null}
      <input ref={cardInputRef} type="file" accept=".json,.png,application/json,image/png" style={{ display: 'none' }} onChange={importCardFile} />
      <div className="row wrap mb" style={{ gap: 6 }}>
        <MwButton variant="tonal" onClick={() => cardInputRef.current?.click()}>Import card (JSON/PNG)</MwButton>
        <MwButton variant="outlined" onClick={exportJson}>Export JSON</MwButton>
        <MwButton variant="outlined" onClick={exportPng}>Export PNG card</MwButton>
        <span className="grow" />
        <label className="row mw-toggle-row"><MwSwitch checked={favorite} onChange={setFavorite} ariaLabel="Favorite" /><span className="small">Favorite</span></label>
      </div>
      <div className="row" style={{ alignItems: 'flex-start', gap: 14 }}>
        <div className="col" style={{ alignItems: 'center', gap: 6 }}>
          <Avatar character={{ name: form.name || '?' }} src={avatarData} size={76} square />
          <div className="row" style={{ gap: 4 }}>
            <label className="btn small" style={{ cursor: 'pointer' }}>
              {avatarBusy ? 'Compressing…' : avatarData ? 'Change' : 'Add picture'}
              <input type="file" accept="image/*" onChange={onPickImage} style={{ display: 'none' }} disabled={avatarBusy} />
            </label>
            {avatarData ? <MwButton variant="text" onClick={() => setAvatarData(null)}>Remove</MwButton> : null}
          </div>
          <div className="tiny muted center">Compressed to ≤16 KB</div>
        </div>
        <div className="grow">
          <MwTextField label="Name *" value={form.name} onChange={set('name')} maxlength={120} placeholder="e.g. Mira, the Night Librarian" supportingText="Shown in your library and in Discover." />
          <MwTextField label="Tagline" value={form.tagline} onChange={set('tagline')} maxlength={200} placeholder="One line shown in the library and directory" />
          <div className="row wrap" style={{ alignItems: 'flex-start' }}>
            <div className="grow"><Field label="Pronouns">
              <select className="input" value={form.pronouns} onChange={(e) => setForm((f) => ({ ...f, pronouns: e.target.value }))}>
                <option value="none">Not set (use name)</option><option value="she/her">she/her</option><option value="he/him">he/him</option><option value="they/them">they/them</option>
              </select></Field></div>
            <div className="grow"><Field label="Visibility">
              <select className="input" value={form.visibility} onChange={(e) => setForm((f) => ({ ...f, visibility: e.target.value }))}>
                <option value="private">Private (library only)</option><option value="public">Public</option><option value="unlisted">Unlisted</option>
              </select>
              <div className="hint">Publishing uses the Publish button in the library.</div>
            </Field></div>
          </div>
        </div>
      </div>
      <MwTextField label="Description" value={form.description} onChange={set('description')} multiline rows={3} placeholder="Who they are, appearance, background…" />
      <MwTextField label="Personality" value={form.personality} onChange={set('personality')} multiline rows={3} placeholder="Traits, tone, quirks, how they speak…" />
      <MwTextField label="Scenario / setting" value={form.scenarioText} onChange={set('scenarioText')} multiline rows={2} placeholder="Where and when the chats happen…" />
      <MwTextField label="Greeting" value={form.greeting} onChange={set('greeting')} multiline rows={3} supportingText="The first message inserted when you start a new chat." placeholder="*She looks up from her book.* “You're late.”" />
      <MwTextField label="Example dialogue" value={form.exampleDialogue} onChange={set('exampleDialogue')} multiline rows={3} supportingText="Style reference for the model." placeholder="Optional example of how they speak." />
      <MwTextField label="Tags" value={form.tags} onChange={set('tags')} supportingText="Comma separated, up to 20." placeholder="fantasy, romance, mystery" />
      <div className="row wrap" style={{ alignItems: 'flex-start' }}>
        <div className="grow"><MwTextField label="Category" value={form.category} onChange={set('category')} maxlength={60} placeholder="Fantasy" /></div>
        <div style={{ width: 120 }}><MwTextField label="Language" value={form.language} onChange={set('language')} maxlength={16} placeholder="en" /></div>
      </div>
      <ChipRow>
        {['she/her', 'he/him', 'they/them'].map((p) => (
          <button key={p} type="button" className={`chip${form.pronouns === p ? ' active' : ''}`} onClick={() => setForm((f) => ({ ...f, pronouns: form.pronouns === p ? 'none' : p }))}>{p}</button>
        ))}
      </ChipRow>
    </Modal>
  );
}
