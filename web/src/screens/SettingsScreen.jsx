import React, { useEffect, useState } from 'react';
import { Field, ErrorBox, Banner, Toggle, Avatar, MwButton, MwTextField, MwSwitch, MwChip, ChipRow, SectionTitle, Modal } from '../components/ui.jsx';
import { THEMES, THEME_IDS } from '../lib/config.js';
import { speechSupported, speechVoices, speakText, stopSpeaking } from '../lib/speech.js';
import { PersonaModal, ScenarioModal } from './ChatModals.jsx';
import FriendsScreen from './FriendsScreen.jsx';
import { WEB_VERSION, PROVIDERS, providerInfo, newAiConfig } from '../lib/config.js';
import { normalizeServerUrl } from '../lib/api.js';
import { formatRelative, formatDay } from '../lib/util.js';
import { useStoreVersion } from '../lib/react.js';
import { WEB_LANGUAGES, loadLanguageSetting, setWebLanguage } from '../lib/i18n.js';

export default function SettingsScreen({ app }) {
  const version = useStoreVersion(app.store);
  const { client, store, me, aiState, prefs, notify, logout, syncNow, saveAiState, updatePrefs, changeServer, syncSoon } = app;
  const [serverInput, setServerInput] = useState(client.baseUrl);
  const [testing, setTesting] = useState(false);
  const [syncing, setSyncing] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [pwOpen, setPwOpen] = useState(false);
  const [curPw, setCurPw] = useState('');
  const [newPw, setNewPw] = useState('');
  const [pwBusy, setPwBusy] = useState(false);
  const [editing, setEditing] = useState(null); // null | 'new' | config id
  const [form, setForm] = useState(null);
  const [modelList, setModelList] = useState(null);
  const [fetchingModels, setFetchingModels] = useState(false);
  const [formError, setFormError] = useState('');
  const [formBusy, setFormBusy] = useState(false);
  const [lang, setLang] = useState(loadLanguageSetting);
  const [personaOpen, setPersonaOpen] = useState(false);
  const [scenarioOpen, setScenarioOpen] = useState(false);
  const [friendsOpen, setFriendsOpen] = useState(false);
  const [voices, setVoices] = useState(() => speechVoices());
  const [speaking, setSpeaking] = useState(false);
  useEffect(() => {
    if (!speechSupported()) return undefined;
    const refresh = () => setVoices(speechVoices());
    refresh();
    window.speechSynthesis.addEventListener?.('voiceschanged', refresh);
    return () => window.speechSynthesis.removeEventListener?.('voiceschanged', refresh);
  }, []);
  const patchPrefs = (patch) => updatePrefs({ ...prefs, ...patch });

  void version;
  const pending = store.dirtyCount();
  const lastSync = store.meta.lastSync;

  const testServer = async () => {
    setTesting(true); setError(''); setNotice('');
    try {
      const base = normalizeServerUrl(serverInput, client.origin);
      const res = await client.fetchImpl(`${base}/health`, { headers: { Accept: 'application/json' } });
      if (!res.ok) throw new Error(`The server answered ${res.status}. Check the address and the /olchat-api prefix.`);
      const data = await res.json().catch(() => ({}));
      setNotice(`Connected to ${base} (${data.service || 'olchat-api'}).`);
    } catch (e) { setError(e.message || 'Connection failed.'); }
    finally { setTesting(false); }
  };

  const saveServer = () => {
    setError(''); setNotice('');
    try {
      const next = changeServer(serverInput);
      setServerInput(next);
    } catch (e) { setError(e.message || 'Invalid server address.'); }
  };

  const doSync = async () => {
    setSyncing(true); setError(''); setNotice('');
    const res = await syncNow({ toast: false });
    setSyncing(false);
    if (res?.error) setError(res.error.message || 'Sync failed.'); else if (!res?.skipped) setNotice(`Sync complete: pushed ${res?.pushed || 0}, applied ${res?.applied || 0}.`);
  };

  const changePassword = async () => {
    setError(''); setNotice('');
    if (newPw.length < 8) { setError('The new password needs at least 8 characters.'); return; }
    setPwBusy(true);
    try {
      await client.changePassword(curPw, newPw);
      // The server revoked all sessions; sign in again with the new password to get fresh tokens for this browser.
      try { await client.login(me.username, newPw); } catch { notify('Password changed. Please sign in again.', 'ok'); }
      setCurPw(''); setNewPw(''); setPwOpen(false); notify('Password changed.', 'ok');
    } catch (e) { setError(e.message || 'Could not change the password.'); }
    finally { setPwBusy(false); }
  };

  const openEditor = (cfg) => {
    setModelList(null); setFormError('');
    if (cfg === 'new') { setForm(newAiConfig()); setEditing('new'); }
    else {
      const existing = aiState.configs.find((c) => c.id === cfg);
      if (existing) { setForm({ ...existing }); setEditing(cfg); }
    }
  };
  const setField = (k) => (e) => setForm((f) => ({ ...f, [k]: e.target.value }));

  const fetchModels = async () => {
    if (!form) return;
    setFetchingModels(true); setFormError(''); setModelList(null);
    try {
      const items = await client.listModels({ provider: form.provider, apiKey: form.apiKey, baseUrl: form.baseUrl });
      const models = (items || []).map((m) => (typeof m === 'string' ? m : m.id || m.name)).filter(Boolean);
      setModelList(models);
      if (!models.length) setFormError('The provider returned no models. Enter the model name manually.');
    } catch (e) { setFormError(e.message || 'Could not fetch models.'); }
    finally { setFetchingModels(false); }
  };

  const saveProvider = () => {
    if (!form) return;
    const info = providerInfo(form.provider);
    if (info.needsKey && !String(form.apiKey || '').trim()) { setFormError(`${info.label} needs an API key.`); return; }
    if (info.needsBase && !String(form.baseUrl || '').trim()) { setFormError(`${info.label} needs a base URL (usually ending in /v1).`); return; }
    if (!String(form.model || '').trim()) { setFormError('Enter a model name (or fetch the list).'); return; }
    const ts = Date.now();
    const nextConfig = {
      ...form, id: editing === 'new' ? form.id : editing, name: String(form.name || '').trim() || info.label,
      baseUrl: String(form.baseUrl || '').trim(), model: String(form.model || '').trim(), apiKey: String(form.apiKey || '').trim(),
      maxTokens: Math.min(Math.max(Number(form.maxTokens) || 1024, 64), 32000),
      temperature: Math.min(Math.max(Number.isFinite(Number(form.temperature)) ? Number(form.temperature) : 0.8, 0), 2),
      updatedAt: ts,
    };
    const others = aiState.configs.filter((c) => c.id !== nextConfig.id);
    const configs = [...others, nextConfig];
    const defaultId = editing === 'new' && !aiState.defaultId ? nextConfig.id : aiState.defaultId;
    saveAiState({ configs, defaultId: configs.some((c) => c.id === defaultId) ? defaultId : (configs[0]?.id || '') });
    setEditing(null); setForm(null); setModelList(null);
    notify(editing === 'new' ? 'AI provider added.' : 'AI provider updated.', 'ok');
  };

  const removeProvider = (id) => {
    if (!window.confirm('Delete this AI provider from this browser? Its API key will be forgotten.')) return;
    const configs = aiState.configs.filter((c) => c.id !== id);
    saveAiState({ configs, defaultId: aiState.defaultId === id ? (configs[0]?.id || '') : aiState.defaultId });
    notify('AI provider removed.');
  };

  const makeDefault = (id) => saveAiState({ ...aiState, defaultId: id });

  return (
    <div className="settings-grid">
      <div>
        <h2>Settings</h2>
        <div className="small muted">Account, server, AI providers and preferences for the web client</div>
      </div>
      <ErrorBox error={error} />
      {notice ? <Banner>{notice}</Banner> : null}

      {/* Account */}
      <div className="card">
        <div className="card-title">Account</div>
        <div className="row mb">
          <Avatar name={me?.username} size={44} />
          <div className="grow">
            <div className="row wrap" style={{ gap: 6 }}>
              <strong>{me?.username}</strong>
              {(me?.role === 'admin' || me?.isAdmin) ? <span className="badge accent">Administrator</span> : (me?.role === 'moderator' || me?.isModerator) ? <span className="badge accent">Moderator</span> : null}
            </div>
            <div className="tiny muted">{me?.email || 'no email set'}{me?.createdAt ? ` · joined ${formatDay(me.createdAt)}` : ''}</div>
          </div>
          <button className="btn small" onClick={logout}>Sign out</button>
        </div>
        <button className="btn small" onClick={() => setPwOpen((v) => !v)}>{pwOpen ? 'Close password form' : 'Change password'}</button>
        {pwOpen ? (
          <div className="mt">
            <Field label="Current password"><input className="input" type="password" value={curPw} onChange={(e) => setCurPw(e.target.value)} autoComplete="current-password" /></Field>
            <Field label="New password" hint="At least 8 characters. Other sessions are signed out."><input className="input" type="password" value={newPw} onChange={(e) => setNewPw(e.target.value)} autoComplete="new-password" /></Field>
            <button className="btn primary small" onClick={changePassword} disabled={pwBusy || !curPw || !newPw}>{pwBusy ? 'Changing…' : 'Change password'}</button>
          </div>
        ) : null}
      </div>

      {/* Server & sync */}
      <div className="card">
        <div className="card-title">Server &amp; sync</div>
        <Field label="Server address" hint="Include the API prefix, e.g. https://spacegd.online/olchat-api. Changing servers signs you out of this one.">
          <div className="row wrap">
            <input className="input grow" value={serverInput} onChange={(e) => setServerInput(e.target.value)} autoCapitalize="none" spellCheck={false} />
            <button className="btn" onClick={saveServer}>Save</button>
          </div>
        </Field>
        <div className="row wrap mb">
          <button className="btn small" onClick={testServer} disabled={testing}>{testing ? 'Testing…' : 'Test connection'}</button>
          <button className="btn small primary" onClick={doSync} disabled={syncing || store.syncing}>{syncing || store.syncing ? 'Syncing…' : 'Sync now'}</button>
        </div>
        <div className="kv"><span className="k">Last sync</span><span>{lastSync ? `${formatRelative(lastSync.at)}${lastSync.error ? ' (failed)' : ''}` : 'not synced yet'}</span></div>
        <div className="kv"><span className="k">Last result</span><span>{lastSync ? (lastSync.error ? lastSync.error : `pushed ${lastSync.pushed}, applied ${lastSync.applied}`) : '—'}</span></div>
        <div className="kv"><span className="k">Waiting to upload</span><span>{pending} change{pending === 1 ? '' : 's'}</span></div>
        <div className="small muted mt">Changes sync automatically with your account (the same data as the Android app) shortly after you make them and every 20 seconds while this tab is open. AI provider keys and your server session are never synced.</div>
      </div>

      {/* AI providers */}
      <div className="card">
        <div className="row between wrap mb">
          <div className="card-title" style={{ marginBottom: 0 }}>AI providers</div>
          <button className="btn small primary" onClick={() => openEditor('new')}>+ Add provider</button>
        </div>
        <div className="small muted mb">
          Replies are generated through your server's AI proxy using <strong>your own</strong> provider key. The key is kept only in this browser
          and sent with each request; it is never saved in the OLChat database or synced to your phone. Ollama requests go out from the server host,
          so leave its address empty when Ollama runs there (or enter a reachable http:// LAN address).
        </div>
        {!aiState.configs.length ? <div className="prompt-note">No AI provider yet. Add one (for example OpenAI or Anthropic with your API key) so characters can reply.</div> : null}
        {aiState.configs.map((c) => {
          const info = providerInfo(c.provider);
          const isDefault = c.id === aiState.defaultId;
          return (
            <div className={`provider-box${isDefault ? ' default' : ''}`} key={c.id}>
              <div className="row wrap" style={{ gap: 6 }}>
                <strong>{c.name}</strong>
                <span className="badge">{info.label}</span>
                {isDefault ? <span className="badge accent">Default</span> : null}
                <span className="badge">{c.model || info.modelHint}</span>
              </div>
              <div className="tiny muted" style={{ marginTop: 4 }}>
                {c.baseUrl || info.baseHint} · key: {c.apiKey ? `••••${c.apiKey.slice(-4)}` : 'none'} · max {c.maxTokens} tokens · temp {c.temperature}
              </div>
              <div className="row wrap" style={{ marginTop: 8, gap: 6 }}>
                {!isDefault ? <button className="btn small" onClick={() => makeDefault(c.id)}>Make default</button> : null}
                <button className="btn small" onClick={() => openEditor(c.id)}>Edit</button>
                <button className="btn small ghost" onClick={() => removeProvider(c.id)}>Delete</button>
              </div>
            </div>
          );
        })}

        {editing && form ? (
          <div className="provider-box default" style={{ marginTop: 10 }}>
            <div className="card-title">{editing === 'new' ? 'Add AI provider' : 'Edit AI provider'}</div>
            <ErrorBox error={formError} />
            <Field label="Display name"><input className="input" value={form.name} onChange={setField('name')} placeholder="e.g. My OpenAI" /></Field>
            <Field label="Provider">
              <select className="input" value={form.provider} onChange={(e) => {
                const provider = e.target.value; const info = providerInfo(provider);
                setForm((f) => ({ ...f, provider, name: f.name && f.name !== providerInfo(f.provider).label ? f.name : info.label, model: f.model && f.model !== providerInfo(f.provider).modelHint ? f.model : info.modelHint }));
                setModelList(null);
              }}>
                {PROVIDERS.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
              </select>
            </Field>
            <Field label="Base URL" hint={providerInfo(form.provider).baseHint}>
              <input className="input" value={form.baseUrl} onChange={setField('baseUrl')} placeholder={providerInfo(form.provider).baseHint} autoCapitalize="none" spellCheck={false} />
            </Field>
            <Field label="Model" hint="Type it manually or fetch the list from the provider.">
              <div className="row wrap">
                <input className="input grow" value={form.model} onChange={setField('model')} placeholder={providerInfo(form.provider).modelHint} autoCapitalize="none" spellCheck={false} />
                <button className="btn small" onClick={fetchModels} disabled={fetchingModels}>{fetchingModels ? 'Fetching…' : 'Fetch models'}</button>
              </div>
              {modelList && modelList.length ? (
                <select className="input mt" value={modelList.includes(form.model) ? form.model : ''} onChange={(e) => setForm((f) => ({ ...f, model: e.target.value }))}>
                  <option value="">Pick from {modelList.length} models…</option>
                  {modelList.map((m) => <option key={m} value={m}>{m}</option>)}
                </select>
              ) : null}
            </Field>
            <Field label="API key" hint={providerInfo(form.provider).needsKey ? 'Required for this provider. Stored only in this browser.' : 'Optional for this provider.'}>
              <input className="input" type="password" value={form.apiKey} onChange={setField('apiKey')} placeholder={providerInfo(form.provider).needsKey ? 'sk-…' : 'usually not needed'} autoComplete="off" spellCheck={false} />
            </Field>
            <div className="row wrap" style={{ alignItems: 'flex-start' }}>
              <div className="grow"><Field label="Max reply tokens"><input className="input" type="number" min={64} max={32000} value={form.maxTokens} onChange={setField('maxTokens')} /></Field></div>
              <div className="grow"><Field label="Temperature (0–2)"><input className="input" type="number" min={0} max={2} step={0.1} value={form.temperature} onChange={setField('temperature')} /></Field></div>
            </div>
            <div className="row between wrap">
              <button className="btn ghost" onClick={() => { setEditing(null); setForm(null); setModelList(null); setFormError(''); }}>Cancel</button>
              <button className="btn primary" onClick={saveProvider}>{editing === 'new' ? 'Add provider' : 'Save changes'}</button>
            </div>
          </div>
        ) : null}
      </div>

      {/* Appearance */}
      <div className="card">
        <div className="card-title">Appearance</div>
        <div className="small muted mb">Theme presets, bubbles and text match the Android app's appearance settings.</div>
        <Field label="Theme">
          <ChipRow>
            {THEME_IDS.map((id) => <MwChip key={id} label={THEMES[id].label} selected={prefs.theme === id} onClick={() => patchPrefs({ theme: id })} />)}
          </ChipRow>
        </Field>
        <div className="mw-slider-grid">
          <label className="mw-slider"><span>Bubble corner radius <b>{prefs.bubbleRadius ?? 18} dp</b></span><input type="range" min="0" max="28" step="1" value={prefs.bubbleRadius ?? 18} onChange={(e) => patchPrefs({ bubbleRadius: Number(e.target.value) })} /></label>
          <label className="mw-slider"><span>Bubble opacity <b>{Math.round((prefs.bubbleOpacity ?? 1) * 100)}%</b></span><input type="range" min="0.3" max="1" step="0.05" value={prefs.bubbleOpacity ?? 1} onChange={(e) => patchPrefs({ bubbleOpacity: Number(e.target.value) })} /></label>
          <label className="mw-slider"><span>Font size <b>{prefs.fontSize ?? 16} sp</b></span><input type="range" min="12" max="24" step="1" value={prefs.fontSize ?? 16} onChange={(e) => patchPrefs({ fontSize: Number(e.target.value) })} /></label>
          <label className="mw-slider"><span>Message spacing <b>{prefs.messageSpacing ?? 8} dp</b></span><input type="range" min="0" max="24" step="1" value={prefs.messageSpacing ?? 8} onChange={(e) => patchPrefs({ messageSpacing: Number(e.target.value) })} /></label>
        </div>
        <label className="row mw-toggle-row"><MwSwitch checked={prefs.showAvatars !== false} onChange={(v) => patchPrefs({ showAvatars: v })} ariaLabel="Show avatars in chat" /><span className="small">Show avatars in chat</span></label>
        <div className="tiny muted mt">Every change is saved in this browser and applied immediately.</div>
      </div>

      {/* Voice / read aloud */}
      <div className="card">
        <div className="card-title">Voice (read aloud)</div>
        <div className="small muted mb">Uses your browser's built-in speech synthesis (free, no API key) like the app's Android built-in TTS. Playback pauses when you close the chat.</div>
        {!speechSupported() ? <div className="small muted">This browser does not support speech synthesis.</div> : (
          <>
            <label className="row mw-toggle-row"><MwSwitch checked={!!prefs.autoSpeak} onChange={(v) => patchPrefs({ autoSpeak: v })} ariaLabel="Auto-speak new replies" /><span className="small">Auto-speak new replies</span></label>
            <label className="row mw-toggle-row"><MwSwitch checked={!!prefs.speechReadActions} onChange={(v) => patchPrefs({ speechReadActions: v })} ariaLabel="Also read actions" /><span className="small">Also read actions (otherwise only quoted dialogue is spoken)</span></label>
            <Field label="Voice" hint={voices.length ? 'Voices come from your browser and operating system.' : 'No voices reported yet — the browser uses its default voice.'}>
              <select className="input" value={prefs.speechVoice || ''} onChange={(e) => patchPrefs({ speechVoice: e.target.value })}>
                <option value="">Browser default voice</option>
                {voices.map((v) => <option key={v.voiceURI || v.name} value={v.voiceURI || v.name}>{v.name} ({v.lang})</option>)}
              </select>
            </Field>
            <div className="mw-slider-grid">
              <label className="mw-slider"><span>Speaking rate <b>{(prefs.speechRate ?? 1).toFixed(2)}</b></span><input type="range" min="0.5" max="2" step="0.05" value={prefs.speechRate ?? 1} onChange={(e) => patchPrefs({ speechRate: Number(e.target.value) })} /></label>
              <label className="mw-slider"><span>Pitch <b>{(prefs.speechPitch ?? 1).toFixed(2)}</b></span><input type="range" min="0.5" max="2" step="0.05" value={prefs.speechPitch ?? 1} onChange={(e) => patchPrefs({ speechPitch: Number(e.target.value) })} /></label>
            </div>
            <div className="row wrap mt">
              <MwButton variant="tonal" onClick={() => { stopSpeaking(); const ok = speakText('"Hello! This is how I sound in this chat."', prefs, { readActions: true, onStart: () => setSpeaking(true), onEnd: () => setSpeaking(false), onError: (e) => { setSpeaking(false); setError(e); } }); if (!ok) setSpeaking(false); }}>Test voice</MwButton>
              <MwButton variant="outlined" onClick={() => { stopSpeaking(); setSpeaking(false); }} disabled={!speaking}>Stop</MwButton>
            </div>
          </>
        )}
      </div>

      {/* Characters (personas & scenarios) */}
      <div className="card">
        <div className="card-title">Characters</div>
        <div className="small muted mb">Personas describe you in chats; scenarios are ordered story beats a character can follow.</div>
        <div className="row wrap">
          <MwButton variant="tonal" onClick={() => setPersonaOpen(true)}>Manage personas</MwButton>
          <MwButton variant="tonal" onClick={() => setScenarioOpen(true)}>Manage scenarios</MwButton>
        </div>
      </div>

      {/* Friends */}
      <div className="card">
        <div className="card-title">Friends</div>
        <div className="small muted mb">Mutual friends, requests, shared group invites and shared groups.</div>
        <MwButton variant="tonal" onClick={() => setFriendsOpen(true)}>Open friends</MwButton>
      </div>

      {/* Preferences */}
      <div className="card">
        <div className="card-title">Preferences</div>
        <Field label="Language" hint="Changes the web client language immediately. Names, chat messages and character content are not translated.">
          <select className="input" value={lang} onChange={(e) => { setLang(e.target.value); setWebLanguage(e.target.value); }}>
            {WEB_LANGUAGES.map((l) => <option key={l.id} value={l.id}>{l.label}</option>)}
          </select>
        </Field>
        <label className="row mw-toggle-row"><MwSwitch checked={prefs.formatRule !== false} onChange={(v) => patchPrefs({ formatRule: v })} ariaLabel="Message format rule" /><span className="small">Message format rule (actions in *asterisks*, speech in “quotes”)</span></label>
        <div className="tiny muted mt">Same meaning as the Android setting; a character can override it on its card.</div>
      </div>

      {/* About */}
      <div className="card">
        <div className="card-title">About OLChat Web</div>
        <div className="kv"><span className="k">Web client version</span><span>{WEB_VERSION}</span></div>
        <div className="kv"><span className="k">Server</span><span className="code">{client.baseUrl}</span></div>
        <div className="small muted mt">
          The web client is served by your OLChat server, so it is always up to date once the server is updated. The Android app
          checks GitHub for new releases and shows an update notice. Releases: <a href="https://github.com/fay-za/olchat/releases" target="_blank" rel="noreferrer">github.com/fay-za/olchat/releases</a>.
        </div>
        <div className="small muted mt">Install as an app: use your browser's “Add to Home screen” / “Install app” option. The app shell opens offline; data syncs when you are back online.</div>
      </div>
      {personaOpen ? <PersonaModal app={app} onClose={() => setPersonaOpen(false)} /> : null}
      {scenarioOpen ? <ScenarioModal app={app} onClose={() => setScenarioOpen(false)} /> : null}
      {friendsOpen ? <Modal title="Friends" onClose={() => setFriendsOpen(false)} wide><FriendsScreen app={app} /></Modal> : null}
    </div>
  );
}
