// Tiny IndexedDB key-value store for the local OLChat data (falls back to localStorage if IndexedDB fails).
const DB_NAME = 'olchat-web';
const STORE = 'kv';
const LS_PREFIX = 'olchat_web_kv_';

function openDb() {
  return new Promise((resolve, reject) => {
    if (!globalThis.indexedDB) { reject(new Error('no-indexeddb')); return; }
    const req = globalThis.indexedDB.open(DB_NAME, 1);
    req.onupgradeneeded = () => { if (!req.result.objectStoreNames.contains(STORE)) req.result.createObjectStore(STORE); };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

export async function kvGet(key) {
  try {
    const db = await openDb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(STORE, 'readonly');
      const r = tx.objectStore(STORE).get(key);
      r.onsuccess = () => resolve(r.result ?? null);
      r.onerror = () => reject(r.error);
    });
  } catch {
    try { return JSON.parse(globalThis.localStorage?.getItem(LS_PREFIX + key) || 'null'); } catch { return null; }
  }
}

export async function kvSet(key, value) {
  try {
    const db = await openDb();
    await new Promise((resolve, reject) => {
      const tx = db.transaction(STORE, 'readwrite');
      tx.objectStore(STORE).put(value, key);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
      tx.onabort = () => reject(tx.error);
    });
    return true;
  } catch {
    try { globalThis.localStorage?.setItem(LS_PREFIX + key, JSON.stringify(value)); return true; } catch { return false; }
  }
}
