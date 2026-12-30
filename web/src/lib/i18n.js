// Web UI localization: translates rendered DOM text/attributes using generated English -> language maps.
// React keeps ownership of the DOM; a MutationObserver re-applies translations after re-renders.
const LANG_KEY = 'olchat_web_lang';

export const WEB_LANGUAGES = [
  { id: 'system', label: 'Follow system' },
  { id: 'en', label: 'English' },
  { id: 'ru', label: 'Русский' },
  { id: 'uk', label: 'Українська' },
  { id: 'es', label: 'Español' },
  { id: 'fr', label: 'Français' },
];
const SUPPORTED = new Set(['en', 'ru', 'uk', 'es', 'fr']);

const DICTS = {
  ru: () => import('../i18n/ru.json'),
  uk: () => import('../i18n/uk.json'),
  es: () => import('../i18n/es.json'),
  fr: () => import('../i18n/fr.json'),
};

export function loadLanguageSetting() {
  try { return globalThis.localStorage?.getItem(LANG_KEY) || 'system'; } catch { return 'system'; }
}

export function resolveWebLanguage(setting = loadLanguageSetting(), navLang = globalThis.navigator?.language || 'en') {
  const raw = setting === 'system' ? String(navLang).toLowerCase().split('-')[0] : String(setting).toLowerCase();
  return SUPPORTED.has(raw) ? raw : 'en';
}

let currentSetting = loadLanguageSetting();
let dict = {};
let observer = null;
let scheduled = false;
const textSrc = new WeakMap(); // Text -> { src, applied }
const attrSrc = new WeakMap(); // Element -> { [attr]: { src, applied } }
let applying = false;

function translateText(src) {
  if (!src) return src;
  const m = /^(\s*)([\s\S]*?)(\s*)$/.exec(src);
  const core = m[2];
  const hit = dict[core];
  return hit ? m[1] + hit + m[3] : src;
}

function translateNode(node) {
  if (!node) return;
  if (node.nodeType === Node.TEXT_NODE) {
    const parent = node.parentElement;
    if (parent && /^(SCRIPT|STYLE|TEXTAREA)$/.test(parent.tagName)) return;
    let rec = textSrc.get(node);
    if (!rec || node.nodeValue !== rec.applied) { rec = { src: node.nodeValue, applied: node.nodeValue }; textSrc.set(node, rec); }
    const next = translateText(rec.src);
    if (next !== node.nodeValue) node.nodeValue = next;
    rec.applied = next;
    return;
  }
  if (node.nodeType !== Node.ELEMENT_NODE) return;
  if (/^(SCRIPT|STYLE|TEXTAREA)$/.test(node.tagName)) return;
  let attrs = attrSrc.get(node);
  for (const attr of ['placeholder', 'title', 'aria-label', 'alt', 'label']) {
    if (!node.hasAttribute?.(attr)) continue;
    if (!attrs) { attrs = {}; attrSrc.set(node, attrs); }
    const cur = node.getAttribute(attr);
    let rec = attrs[attr];
    if (!rec || cur !== rec.applied) { rec = { src: cur, applied: cur }; attrs[attr] = rec; }
    const next = translateText(rec.src);
    if (next !== cur) node.setAttribute(attr, next);
    rec.applied = next;
  }
  for (const child of node.childNodes) translateNode(child);
}

function applyAll(root = document.body) {
  if (applying || !root) return;
  applying = true;
  try { translateNode(root); } finally { applying = false; }
}

function scheduleApply(root) {
  if (scheduled) return;
  scheduled = true;
  const run = () => {
    scheduled = false;
    if (root) applyAll(root); else applyAll();
  };
  if (typeof requestAnimationFrame === 'function') requestAnimationFrame(run); else setTimeout(run, 16);
}

function startObserver() {
  if (observer || typeof MutationObserver === 'undefined' || !document.body) return;
  observer = new MutationObserver((mutations) => {
    for (const m of mutations) {
      if (m.type === 'characterData') { applyAll(m.target.parentElement || m.target); }
      else if (m.type === 'attributes') { applyAll(m.target); }
      else { for (const n of m.addedNodes) { if (n.nodeType === Node.TEXT_NODE) applyAll(n.parentElement || n); else applyAll(n); } }
    }
  });
  observer.observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['placeholder', 'title', 'aria-label', 'alt', 'label'] });
}

async function loadDict(setting) {
  const code = resolveWebLanguage(setting);
  if (code === 'en') { dict = {}; return code; }
  try { dict = (await DICTS[code]()).default || {}; } catch { dict = {}; }
  return code;
}

export async function setWebLanguage(setting, { persist = true } = {}) {
  currentSetting = setting || 'system';
  if (persist) { try { globalThis.localStorage?.setItem(LANG_KEY, currentSetting); } catch { /* ignore */ } }
  await loadDict(currentSetting);
  applyAll();
  return currentSetting;
}

export function initI18n() {
  const begin = async () => {
    await loadDict(currentSetting);
    startObserver();
    applyAll();
  };
  if (document.body) begin(); else document.addEventListener('DOMContentLoaded', begin, { once: true });
  globalThis.addEventListener?.('languagechange', () => { if (currentSetting === 'system') { loadDict(currentSetting).then(() => applyAll()); } });
  return currentSetting;
}

export function currentLanguageCode() { return resolveWebLanguage(currentSetting); }

/** Translate a string in JS (toasts/messages created outside render). */
export function t(text) { return translateText(String(text ?? '')); }
