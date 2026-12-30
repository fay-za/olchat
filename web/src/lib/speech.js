// Browser speech synthesis ("read aloud") — the web counterpart of the app's built-in Android TTS.
export function speechSupported() {
  return typeof globalThis.speechSynthesis !== 'undefined' && typeof globalThis.SpeechSynthesisUtterance !== 'undefined';
}

export function speechVoices() {
  if (!speechSupported()) return [];
  try { return globalThis.speechSynthesis.getVoices() || []; } catch { return []; }
}

/** Text to speak: only quoted dialogue unless readActions is on (mirrors the app's speechText option). */
export function speechTextFrom(raw, readActions = false) {
  let text = String(raw || '');
  // Drop scenario markers like [SCENARIO: ...] / [[...]] if present.
  text = text.replace(/\[\[?[^\]]*\]\]?/g, ' ').replace(/\s+/g, ' ').trim();
  if (!text) return '';
  const quoted = [];
  const re = /["“«]([^"”»]+)["”»]/g;
  let m;
  while ((m = re.exec(text))) quoted.push(m[1].trim());
  if (!readActions && quoted.length) text = quoted.join(' ');
  if (readActions) text = text.replace(/\*/g, ' ');
  return text.replace(/\s+/g, ' ').trim();
}

let currentUtterance = null;

export function stopSpeaking() {
  if (!speechSupported()) return;
  try { globalThis.speechSynthesis.cancel(); } catch { /* ignore */ }
  currentUtterance = null;
}

export function speakText(raw, prefs = {}, { readActions = false, onStart, onEnd, onError } = {}) {
  if (!speechSupported()) { onError?.('This browser does not support speech synthesis.'); return false; }
  const text = speechTextFrom(raw, readActions);
  if (!text) return false;
  try {
    const synth = globalThis.speechSynthesis;
    synth.cancel();
    const u = new globalThis.SpeechSynthesisUtterance(text);
    u.rate = Number(prefs.speechRate) || 1;
    u.pitch = Number(prefs.speechPitch) || 1;
    const voices = synth.getVoices() || [];
    const chosen = prefs.speechVoice ? voices.find((v) => v.voiceURI === prefs.speechVoice || v.name === prefs.speechVoice) : null;
    if (chosen) u.voice = chosen;
    u.onstart = () => onStart?.();
    u.onend = () => { if (currentUtterance === u) currentUtterance = null; onEnd?.(); };
    u.onerror = (e) => { if (currentUtterance === u) currentUtterance = null; if (e?.error !== 'interrupted' && e?.error !== 'canceled') onError?.(e?.error || 'Speech failed.'); };
    currentUtterance = u;
    synth.speak(u);
    return true;
  } catch (e) { onError?.(e.message || 'Speech failed.'); return false; }
}
