import { useCallback, useSyncExternalStore } from 'react';

/**
 * The wiki's remembered folds (FR-366 amendment, 2026-12-13): three area folds kept in this browser — not per workspace,
 * not per page. With nothing stored (a fresh browser) every area shows, so the wiki looks as it did before the folds.
 */
export type WikiUiPref = 'treePanelFolded' | 'filterShown' | 'filesFolded';

/** The localStorage keys (the app's `taskflow.` prefix — as `taskflow.lastWorkspaceId`). */
export const WIKI_UI_PREF_KEYS: Readonly<Record<WikiUiPref, string>> = {
  treePanelFolded: 'taskflow.wiki.treePanelFolded',
  filterShown: 'taskflow.wiki.filterShown',
  filesFolded: 'taskflow.wiki.filesFolded',
};

/** What each pref is with nothing stored, or without storage: the tree panel open, the title filter shown, Files open. */
export const WIKI_UI_PREF_DEFAULTS: Readonly<Record<WikiUiPref, boolean>> = {
  treePanelFolded: false,
  filterShown: true,
  filesFolded: false,
};

/** Every mounted `useWikiUiPref` of this tab (as `subscribeRememberedWorkspaceId` — D-136). */
const listeners = new Set<() => void>();

/** Values this tab could not store (storage unavailable or full): they hold for this tab only. */
const fallback = new Map<WikiUiPref, boolean>();

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** The stored value, or the default when nothing (or something else) is stored or storage is unavailable. */
export function readWikiUiPref(pref: WikiUiPref): boolean {
  try {
    const stored = window.localStorage.getItem(WIKI_UI_PREF_KEYS[pref]);
    return stored === 'true' ? true : stored === 'false' ? false : WIKI_UI_PREF_DEFAULTS[pref];
  } catch {
    return WIKI_UI_PREF_DEFAULTS[pref];
  }
}

/**
 * Stores a pref and tells every reader in this tab. Without storage the value still changes for this tab's readers until
 * the next read of the storage (it is simply not remembered) — so a fold works in a private window too.
 */
export function writeWikiUiPref(pref: WikiUiPref, value: boolean): void {
  try {
    window.localStorage.setItem(WIKI_UI_PREF_KEYS[pref], String(value));
    fallback.delete(pref);
  } catch {
    fallback.set(pref, value);
  }
  listeners.forEach((listener) => listener());
}

function snapshot(pref: WikiUiPref): boolean {
  return fallback.get(pref) ?? readWikiUiPref(pref);
}

/** A remembered fold and its setter; every reader of the same pref in this tab follows a change at once. */
export function useWikiUiPref(pref: WikiUiPref): [boolean, (value: boolean) => void] {
  const value = useSyncExternalStore(subscribe, () => snapshot(pref));
  const set = useCallback((next: boolean) => writeWikiUiPref(pref, next), [pref]);
  return [value, set];
}
