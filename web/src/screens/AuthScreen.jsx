import React, { useState } from 'react';
import { Field, ErrorBox, Banner } from '../components/ui.jsx';

export default function AuthScreen({ client, onAuthed }) {
  const [mode, setMode] = useState('login');
  const [serverUrl, setServerUrl] = useState(client.baseUrl);
  const [showServer, setShowServer] = useState(false);
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [email, setEmail] = useState('');
  const [inviteCode, setInviteCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [checking, setChecking] = useState(false);
  const [error, setError] = useState('');
  const [info, setInfo] = useState('');

  const applyServer = () => client.setBaseUrl(serverUrl);

  const testServer = async () => {
    setChecking(true); setError(''); setInfo('');
    try {
      applyServer();
      const res = await client.testConnection();
      setInfo(`Connected to ${client.baseUrl} (${res.service || 'olchat-api'}${res.mode ? `, ${res.mode} mode` : ''}).`);
    } catch (e) { setError(e.message); } finally { setChecking(false); }
  };

  const submit = async (e) => {
    e?.preventDefault?.();
    if (busy) return;
    setError(''); setInfo('');
    if (!username.trim() || !password) { setError('Enter your username and password.'); return; }
    if (mode === 'register' && password.length < 8) { setError('Passwords need at least 8 characters.'); return; }
    setBusy(true);
    try {
      applyServer();
      if (mode === 'login') await client.login(username, password);
      else await client.register({ username, password, email, inviteCode });
      onAuthed?.(client.user);
    } catch (err) { setError(err.message || 'Sign in failed.'); }
    finally { setBusy(false); }
  };

  return (
    <div className="auth-page">
      <form className="auth-card" onSubmit={submit}>
        <div className="auth-brand">
          <img className="auth-logo" src="./icon.svg" alt="" />
          <div>
            <h1>OLChat</h1>
            <div className="small muted">AI character chat — web edition</div>
          </div>
        </div>
        <p className="small muted mb" style={{ marginTop: 8 }}>
          Sign in with the same account you use in the OLChat Android app. Characters, chats, scenarios, friends and shared
          group chats stay in sync through your server.
        </p>

        <ErrorBox error={error} />
        {info ? <Banner>{info}</Banner> : null}

        <div className="row" style={{ marginBottom: 12 }}>
          <button type="button" className={`chip${mode === 'login' ? ' active' : ''}`} onClick={() => setMode('login')}>Sign in</button>
          <button type="button" className={`chip${mode === 'register' ? ' active' : ''}`} onClick={() => setMode('register')}>Create account</button>
        </div>

        <Field label="Username">
          <input className="input" value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" autoCapitalize="none" placeholder="your username" />
        </Field>
        <Field label="Password">
          <input className="input" type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete={mode === 'login' ? 'current-password' : 'new-password'} placeholder={mode === 'register' ? 'at least 8 characters' : 'your password'} />
        </Field>
        {mode === 'register' ? (
          <>
            <Field label="Email (optional)">
              <input className="input" type="email" value={email} onChange={(e) => setEmail(e.target.value)} autoComplete="email" placeholder="you@example.com" />
            </Field>
            <Field label="Invite code (only if your server requires one)">
              <input className="input" value={inviteCode} onChange={(e) => setInviteCode(e.target.value)} placeholder="optional" />
            </Field>
          </>
        ) : null}

        <button className="btn primary block" type="submit" disabled={busy} style={{ marginTop: 4 }}>
          {busy ? (mode === 'login' ? 'Signing in…' : 'Creating account…') : (mode === 'login' ? 'Sign in' : 'Create account')}
        </button>

        <div className="auth-switch">
          {mode === 'login' ? (
            <>New to OLChat? <button type="button" className="link-btn" onClick={() => { setMode('register'); setError(''); }}>Create an account</button></>
          ) : (
            <>Already have an account? <button type="button" className="link-btn" onClick={() => { setMode('login'); setError(''); }}>Sign in</button></>
          )}
        </div>

        <div style={{ marginTop: 16, paddingTop: 12, borderTop: '1px solid var(--border)' }}>
          <button type="button" className="link-btn small" onClick={() => setShowServer((v) => !v)}>
            {showServer ? 'Hide server settings' : `Server: ${client.baseUrl} · change`}
          </button>
          {showServer ? (
            <div style={{ marginTop: 10 }}>
              <Field label="OLChat server address" hint="Include the API prefix, e.g. https://spacegd.online/olchat-api">
                <input className="input" value={serverUrl} onChange={(e) => setServerUrl(e.target.value)} autoCapitalize="none" spellCheck={false} />
              </Field>
              <div className="row wrap">
                <button type="button" className="btn small" onClick={testServer} disabled={checking}>{checking ? 'Testing…' : 'Test connection'}</button>
                <button type="button" className="btn small ghost" onClick={() => { setServerUrl(client.baseUrl); applyServer(); }}>Save address</button>
              </div>
            </div>
          ) : null}
        </div>
      </form>
    </div>
  );
}
