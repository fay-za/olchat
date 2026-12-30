import React from 'react';
import { charAvatar, charInitial } from '../lib/util.js';
import { MwButton, MwIconButton, MwSwitch, MwTextField, MwChip, MwTabs, MwDialog, MwProgress, MwNavigationBar } from './mw.jsx';

export { MwButton, MwIconButton, MwSwitch, MwTextField, MwChip, MwTabs, MwDialog, MwProgress, MwNavigationBar };

export function MdIcon({ name, filled = false, size = 24, className = '', style }) {
  return (
    <span
      className={`material-symbols-outlined md-icon ${className}`.trim()}
      aria-hidden="true"
      style={{ fontSize: size, fontVariationSettings: filled ? "'FILL' 1, 'wght' 500, 'GRAD' 0, 'opsz' 24" : "'FILL' 0, 'wght' 400, 'GRAD' 0, 'opsz' 24", ...style }}
    >{name}</span>
  );
}
export const Button = MwButton;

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
  return (
    <MwDialog
      open
      wide={wide}
      onClose={onClose}
      title={<div className="mw-dialog-head"><span className="mw-dialog-heading">{title}</span><MwIconButton label="Close" onClick={onClose}><MdIcon name="close" size={20} /></MwIconButton></div>}
      actions={footer || null}
    >
      {children}
    </MwDialog>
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
    <label className="row mw-toggle-row">
      <MwSwitch checked={!!checked} onChange={onChange} ariaLabel={label} />
      <span className="small">{label}</span>
    </label>
  );
}

export function SectionTitle({ children }) {
  return <div className="section-title">{children}</div>;
}

export function ChipRow({ children, className = '' }) {
  return <div className={`mw-chip-row ${className}`.trim()}>{children}</div>;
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
