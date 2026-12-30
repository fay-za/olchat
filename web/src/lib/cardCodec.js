// Character Card V2 JSON / PNG (tEXt "chara") codec for the web client — matches the Android import/export format.
import { splitTags } from './util.js';

const PNG_SIG = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];

export function bytesToBase64(bytes) {
  if (typeof Buffer !== 'undefined') return Buffer.from(bytes).toString('base64');
  let bin = '';
  for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(bin);
}
export function base64ToBytes(b64) {
  const clean = String(b64 || '').replace(/\s+/g, '');
  if (typeof Buffer !== 'undefined') return new Uint8Array(Buffer.from(clean, 'base64'));
  const bin = atob(clean);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}
const utf8Encode = (text) => new TextEncoder().encode(String(text));
const utf8Decode = (bytes) => new TextDecoder('utf-8').decode(bytes);

export function cardFromObject(obj) {
  if (!obj || typeof obj !== 'object') throw new Error('Not a character card.');
  const data = (obj.spec === 'chara_card_v2' || obj.spec === 'chara_card_v3') && obj.data && typeof obj.data === 'object' ? obj.data : obj;
  const ext = (data.extensions && typeof data.extensions === 'object' ? data.extensions.olchat : null) || (obj.extensions?.olchat) || {};
  const name = String(data.name || obj.name || '').trim();
  if (!name) throw new Error('The card has no character name.');
  const tagsRaw = Array.isArray(data.tags) ? data.tags.join(', ') : (data.tags || ext.tags || '');
  const pronounsRaw = String(ext.pronouns || data.pronouns || 'none').trim().toLowerCase();
  const pronouns = ['she/her', 'he/him', 'they/them'].includes(pronounsRaw) ? pronounsRaw : 'none';
  return {
    name,
    tagline: String(ext.tagline || data.tagline || ''),
    description: String(data.description || ''),
    personality: String(data.personality || ''),
    scenarioText: String(data.scenario || ''),
    greeting: String(data.first_mes || data.greeting || ''),
    exampleDialogue: String(data.mes_example || data.exampleDialogue || ''),
    pronouns,
    category: String(ext.category || data.category || ''),
    language: String(ext.language || data.language || 'en').slice(0, 16) || 'en',
    tags: splitTags(tagsRaw).slice(0, 20),
    creator: String(data.creator || obj.creator || ''),
  };
}

export function parseCardJson(text) {
  let obj;
  try { obj = JSON.parse(String(text || '')); } catch { throw new Error('That file is not valid character card JSON.'); }
  return cardFromObject(obj);
}

/** Extracts a character card embedded in a PNG tEXt/iTXt chunk (keywords "chara" or "ccv3"). */
export function extractCardFromPng(bytes) {
  const u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  if (u8.length < 8 || !PNG_SIG.every((b, i) => u8[i] === b)) throw new Error('That file is not a PNG image.');
  const dv = new DataView(u8.buffer, u8.byteOffset, u8.byteLength);
  const td = new TextDecoder('latin1');
  let off = 8;
  while (off + 12 <= u8.length) {
    const len = dv.getUint32(off);
    const type = td.decode(u8.subarray(off + 4, off + 8));
    const start = off + 8; const end = start + len;
    if (end + 4 > u8.length) break;
    if (type === 'tEXt' || type === 'iTXt') {
      const data = u8.subarray(start, end);
      let keyword; let payload;
      if (type === 'tEXt') {
        const nul = data.indexOf(0);
        if (nul > 0) { keyword = td.decode(data.subarray(0, nul)); payload = td.decode(data.subarray(nul + 1)); }
      } else {
        // iTXt: keyword\0 compressionFlag(1) compressionMethod(1) languageTag\0 translatedKeyword\0 text(UTF-8)
        const nul = data.indexOf(0);
        if (nul > 0 && nul + 3 < data.length) {
          keyword = td.decode(data.subarray(0, nul));
          const flag = data[nul + 1];
          if (flag === 0) {
            let p = nul + 3;
            const langEnd = data.indexOf(0, p); p = langEnd < 0 ? p : langEnd + 1;
            const transEnd = data.indexOf(0, p); p = transEnd < 0 ? p : transEnd + 1;
            payload = utf8Decode(data.subarray(p));
          }
        }
      }
      if ((keyword === 'chara' || keyword === 'ccv3') && payload) {
        try {
          const json = utf8Decode(base64ToBytes(payload));
          return parseCardJson(json);
        } catch { /* try next chunk */ }
      }
    }
    if (type === 'IEND') break;
    off = end + 4;
  }
  throw new Error('No character card was found in that PNG.');
}

export function exportCardObject(character) {
  const c = character || {};
  const local = c.card?.local || {};
  const ext = {
    olichat: undefined,
    olchat: {
      tagline: c.tagline || '', pronouns: c.pronouns || 'none', category: c.category || '',
      language: c.language || 'en', format_rule_enabled: local.formatRuleEnabled !== false,
      source: local.sourceType || 'LOCAL', attribution: local.attribution || '',
    },
  };
  return {
    spec: 'chara_card_v2', spec_version: '2.0',
    data: {
      name: c.name || 'Character', description: c.description || '', personality: c.personality || '',
      scenario: c.scenarioText || '', first_mes: c.greeting || '', mes_example: c.exampleDialogue || '',
      creator_notes: local.attribution || '', system_prompt: '', post_history_instructions: '',
      alternate_greetings: [], tags: Array.isArray(c.tags) ? c.tags : splitTags(c.tags || ''),
      creator: c.creatorName || '', character_version: '1.0', extensions: ext,
    },
  };
}

let crcTable = null;
function crc32(bytes) {
  if (!crcTable) {
    crcTable = new Uint32Array(256);
    for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1); crcTable[n] = c >>> 0; }
  }
  let c = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) c = crcTable[(c ^ bytes[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
  const typeBytes = utf8Encode(type);
  const out = new Uint8Array(12 + data.length);
  const dv = new DataView(out.buffer);
  dv.setUint32(0, data.length);
  out.set(typeBytes, 4); out.set(data, 8);
  const crcInput = new Uint8Array(typeBytes.length + data.length);
  crcInput.set(typeBytes, 0); crcInput.set(data, typeBytes.length);
  dv.setUint32(8 + data.length, crc32(crcInput));
  return out;
}

/** Inserts/replaces the "chara" tEXt chunk in a PNG and returns the new PNG bytes. */
export function embedCardInPng(pngBytes, cardObject) {
  const u8 = pngBytes instanceof Uint8Array ? pngBytes : new Uint8Array(pngBytes);
  if (u8.length < 8 || !PNG_SIG.every((b, i) => u8[i] === b)) throw new Error('Not a PNG image.');
  const dv = new DataView(u8.buffer, u8.byteOffset, u8.byteLength);
  const td = new TextDecoder('latin1');
  const chunks = [];
  let off = 8; let inserted = false;
  const payload = 'chara\0' + bytesToBase64(utf8Encode(JSON.stringify(cardObject)));
  const textChunk = chunk('tEXt', utf8Encode(payload)); // keyword + null + base64 are ASCII
  while (off + 12 <= u8.length) {
    const len = dv.getUint32(off);
    const type = td.decode(u8.subarray(off + 4, off + 8));
    const end = off + 12 + len;
    if (end > u8.length) break;
    const data = u8.subarray(off + 8, off + 8 + len);
    let skip = false;
    if (type === 'tEXt') {
      const nul = data.indexOf(0);
      const kw = nul > 0 ? td.decode(data.subarray(0, nul)) : '';
      if (kw === 'chara' || kw === 'ccv3') skip = true;
    }
    if (!skip) {
      if (type === 'IEND' && !inserted) { chunks.push(textChunk); inserted = true; }
      chunks.push(u8.subarray(off, end));
    }
    off = end;
  }
  if (!inserted) throw new Error('Invalid PNG (no IEND chunk).');
  const total = 8 + chunks.reduce((n, c) => n + c.length, 0);
  const out = new Uint8Array(total); out.set(PNG_SIG, 0);
  let p = 8; for (const c of chunks) { out.set(c, p); p += c.length; }
  return out;
}
