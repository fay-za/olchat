import React, { useEffect } from 'react';
import { charAvatar, charInitial } from '../lib/util.js';

export function Avatar({ character, name, src, size = 40, square = false }) {
  const url = src ?? charAvatar(character);
  const label = name ?? character?.name ?? '?';
  const style = {
    width: size, height: size, fontSize: Math.max(11, Math.round(size * 0.42)),
    background: url ? undefined : 'linear-gradient(135deg, #5b4fd6, #b85fb0)',
  };
  return (
    <div className={`avatar${square ? ' square' : ''}`} style={style}>
      {url ? <img src={url} alt="" /> : charInitial({ name: label })}
    </div>
  );
}

export function Modal({ title, onClose, children, wide = false, footer = null }) {
  useEffect(() => {
    const onKey = (e) => { if (e.key === 'Escape') onClose?.(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);
  return (
    <div className="modal-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose?.(); }}>
      <div className={`modal${wide ? ' wide' : ''}`} role="dialog" aria-modal="true" aria-label={typeof title === 'string' ? title : 'Dialog'}>
        <div className="modal-header">
          <h3>{title}</h3>
          <button className="btn ghost icon" onClick={onClose} aria-label="Close">✕</button>
        </div>
        {children}
        {footer ? <div className="row between mt" style={{ marginTop: 16 }}>{footer}</div> : null}
      </div>
    </div>
  );
}

export function Field({ label, hint, children }) {
  return (
    <div className="field">
      {label ? <label>{label}</label> : null}
      {children}
      {hint ? <div className="hint">{hint}</div> : null}
    </div>
  );
}

export function Toggle({ checked, onChange, label }) {
  return (
    <label className="row" style={{ cursor: 'pointer', gap: 8 }}>
      <input type="checkbox" checked={!!checked} onChange={(e) => onChange?.(e.target.checked)} style={{ width: 17, height: 17, accentColor: 'var(--accent)' }} />
      <span className="small">{label}</span>
    </label>
  );
}

export function Empty({ title, children }) {
  return <div className="empty"><div style={{ fontWeight: 700, color: 'var(--text)', marginBottom: 4 }}>{title}</div>{children}</div>;
}

export function Loading({ text = 'Loading…' }) {
  return <div className="empty">{text}</div>;
}

export function ErrorBox({ error }) {
  if (!error) return null;
  return <div className="error-box mb">{typeof error === 'string' ? error : error.message || 'Something went wrong.'}</div>;
}

export function Banner({ kind = 'ok', children, action = null }) {
  return (
    <div className={kind === 'ok' ? 'ok-box' : 'error-box'} style={{ marginBottom: 10 }}>
      <div className="row between wrap" style={{ gap: 8 }}>
        <div className="grow">{children}</div>
        {action}
      </div>
    </div>
  );
}
