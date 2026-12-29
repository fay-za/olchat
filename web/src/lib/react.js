import { useSyncExternalStore } from 'react';

/** Re-renders the component whenever the DataStore changes (local edit or sync merge). */
export function useStoreVersion(store) {
  return useSyncExternalStore(store.subscribe, store.getSnapshot);
}
