// Thin React wrappers around Material Web (@material/web) custom elements.
// React 18 does not sync custom-element properties/events itself, so these set properties via refs and attach
// native listeners (input/change/click/keydown/closed/change/navigation-bar-activated).
import React, { useEffect, useRef } from 'react';

const BUTTON_TAGS = {
  filled: 'md-filled-button', outlined: 'md-outlined-button', text: 'md-text-button',
  tonal: 'md-filled-tonal-button', elevated: 'md-elevated-button',
};

export function MwButton({ variant = 'filled', danger = false, className = '', style, children, onClick, disabled = false, title, ariaLabel, type = 'button', ...rest }) {
  const ref = useRef(null);
  const cb = useRef(onClick); cb.current = onClick;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    el.disabled = !!disabled;
    const h = (e) => { if (!el.disabled) cb.current?.(e); };
    el.addEventListener('click', h);
    return () => el.removeEventListener('click', h);
  }, [disabled]);
  const Tag = BUTTON_TAGS[variant] || BUTTON_TAGS.filled;
  return (
    <Tag ref={ref} className={`mw-btn ${danger ? 'mw-danger' : ''} ${className}`.trim()} style={style} title={title} aria-label={ariaLabel} data-variant={variant} {...rest}>
      {children}
    </Tag>
  );
}

export function MwIconButton({ label, onClick, disabled = false, className = '', children, title, ...rest }) {
  const ref = useRef(null); const cb = useRef(onClick); cb.current = onClick;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    el.disabled = !!disabled;
    const h = (e) => { if (!el.disabled) cb.current?.(e); };
    el.addEventListener('click', h);
    return () => el.removeEventListener('click', h);
  }, [disabled]);
  return <md-icon-button ref={ref} aria-label={label} title={title || label} className={className} {...rest}>{children}</md-icon-button>;
}

export function MwTextField({
  label, value = '', onChange, type = 'text', multiline = false, rows = 3, placeholder, supportingText, error = false,
  errorText, disabled = false, required = false, className = '', style, onKeyDown, onFocus, onBlur, autoFocus = false,
  min, max, step, minlength, maxlength, pattern, autocomplete, name, id, prefixText, suffixText, inputMode, readOnly = false,
}) {
  const ref = useRef(null);
  const changeRef = useRef(onChange); changeRef.current = onChange;
  const keyRef = useRef(onKeyDown); keyRef.current = onKeyDown;
  const focusRef = useRef(onFocus); focusRef.current = onFocus;
  const blurRef = useRef(onBlur); blurRef.current = onBlur;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    const onInput = () => changeRef.current?.(el.value, el);
    el.addEventListener('input', onInput);
    el.addEventListener('change', onInput);
    const kd = (e) => keyRef.current?.(e, el);
    const fo = (e) => focusRef.current?.(e, el);
    const bl = (e) => blurRef.current?.(e, el);
    el.addEventListener('keydown', kd); el.addEventListener('focusin', fo); el.addEventListener('focusout', bl);
    return () => {
      el.removeEventListener('input', onInput); el.removeEventListener('change', onInput);
      el.removeEventListener('keydown', kd); el.removeEventListener('focusin', fo); el.removeEventListener('focusout', bl);
    };
  }, []);
  useEffect(() => { const el = ref.current; if (el && el.value !== String(value ?? '')) el.value = String(value ?? ''); }, [value]);
  useEffect(() => {
    const el = ref.current; if (!el) return;
    el.disabled = !!disabled; el.required = !!required; el.error = !!error; el.readOnly = !!readOnly;
    if (multiline) el.rows = rows;
  }, [disabled, required, error, readOnly, multiline, rows]);
  useEffect(() => { if (autoFocus) ref.current?.focus?.(); }, [autoFocus]);
  const attrs = {
    label, placeholder, type: multiline ? 'textarea' : type, 'supporting-text': supportingText || undefined,
    'error-text': errorText || undefined, min, max, step, minlength, maxlength, pattern, autocomplete, name, id,
    'prefix-text': prefixText || undefined, 'suffix-text': suffixText || undefined, inputmode: inputMode, rows: multiline ? rows : undefined,
  };
  return <md-outlined-text-field ref={ref} className={`mw-field ${className}`.trim()} style={style} {...attrs} />;
}

export function MwSwitch({ checked = false, onChange, disabled = false, className = '', ariaLabel }) {
  const ref = useRef(null); const cb = useRef(onChange); cb.current = onChange;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    el.selected = !!checked; el.disabled = !!disabled;
    const h = () => cb.current?.(!!el.selected);
    el.addEventListener('change', h);
    return () => el.removeEventListener('change', h);
  }, [checked, disabled]);
  return <md-switch ref={ref} className={className} aria-label={ariaLabel} />;
}

export function MwChip({ selected = false, onClick, label, disabled = false, className = '', icon }) {
  const ref = useRef(null); const cb = useRef(onClick); cb.current = onClick;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    el.selected = !!selected; el.disabled = !!disabled;
    const h = (e) => cb.current?.(e);
    el.addEventListener('click', h);
    return () => el.removeEventListener('click', h);
  }, [selected, disabled]);
  return (
    <md-filter-chip ref={ref} label={label} className={className}>
      {icon ? <span slot="icon">{icon}</span> : null}
    </md-filter-chip>
  );
}

export function MwTabs({ tabs, value, onChange, className = '' }) {
  const ref = useRef(null); const cb = useRef(onChange); cb.current = onChange;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    const h = () => cb.current?.(tabs[el.activeTabIndex]?.id);
    el.addEventListener('change', h);
    return () => el.removeEventListener('change', h);
  }, [tabs]);
  useEffect(() => {
    const el = ref.current; if (!el) return;
    const idx = Math.max(0, tabs.findIndex((t) => t.id === value));
    if (el.activeTabIndex !== idx) el.activeTabIndex = idx;
  }, [tabs, value]);
  return (
    <md-tabs ref={ref} className={`mw-tabs ${className}`.trim()}>
      {tabs.map((t) => <md-primary-tab key={t.id}>{t.label}</md-primary-tab>)}
    </md-tabs>
  );
}

export function MwNavigationBar({ items, value, onChange }) {
  const ref = useRef(null); const cb = useRef(onChange); cb.current = onChange;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    const h = (e) => { const idx = e.detail?.activeIndex; if (typeof idx === 'number') cb.current?.(items[idx]?.id); };
    el.addEventListener('navigation-bar-activated', h);
    return () => el.removeEventListener('navigation-bar-activated', h);
  }, [items]);
  useEffect(() => {
    const el = ref.current; if (!el) return;
    const idx = Math.max(0, items.findIndex((t) => t.id === value));
    if (el.activeIndex !== idx) el.activeIndex = idx;
  }, [items, value]);
  return (
    <md-navigation-bar ref={ref} className="mw-nav-bar">
      {items.map((item) => (
        <md-navigation-tab key={item.id} label={item.label}>
          <span slot="active-icon" className="material-symbols-outlined nav-icon" style={{ fontVariationSettings: "'FILL' 1, 'wght' 500" }} aria-hidden="true">{item.icon}</span>
          <span slot="inactive-icon" className="material-symbols-outlined nav-icon" aria-hidden="true">{item.icon}</span>
        </md-navigation-tab>
      ))}
    </md-navigation-bar>
  );
}

export function MwProgress({ indeterminate = false, value = 0, className = '' }) {
  const ref = useRef(null);
  useEffect(() => { const el = ref.current; if (!el) return; el.indeterminate = !!indeterminate; if (!indeterminate) el.value = Number(value) || 0; }, [indeterminate, value]);
  return <md-linear-progress ref={ref} className={className} />;
}

export function MwDialog({ open, title, onClose, children, actions, wide = false, className = '' }) {
  const ref = useRef(null); const closeRef = useRef(onClose); closeRef.current = onClose;
  useEffect(() => {
    const el = ref.current; if (!el) return undefined;
    const h = () => closeRef.current?.();
    el.addEventListener('closed', h);
    return () => el.removeEventListener('closed', h);
  }, []);
  useEffect(() => {
    const el = ref.current; if (!el) return;
    el.open = !!open;
  }, [open]);
  return (
    <md-dialog ref={ref} className={`mw-dialog ${wide ? 'wide' : ''} ${className}`.trim()}>
      <div slot="headline" className="mw-dialog-title">{title}</div>
      <div slot="content" className="mw-dialog-content">{children}</div>
      {actions ? <div slot="actions" className="mw-dialog-actions">{actions}</div> : null}
    </md-dialog>
  );
}
