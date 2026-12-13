import { act, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  readWikiUiPref,
  useWikiUiPref,
  WIKI_UI_PREF_DEFAULTS,
  WIKI_UI_PREF_KEYS,
  writeWikiUiPref,
} from '@/features/wiki/ui-prefs';

function blockStorage() {
  const blocked = () => {
    throw new DOMException('Storage is disabled', 'SecurityError');
  };
  vi.spyOn(Storage.prototype, 'getItem').mockImplementation(blocked);
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(blocked);
}

describe('the wiki\'s remembered folds (ui-prefs — 2026-12-13, D-138, AC-400 AC-401 AC-402)', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    // A value kept for this tab only (storage blocked) is dropped by the next stored write.
    (['treePanelFolded', 'filterShown', 'filesFolded'] as const).forEach((pref) =>
      writeWikiUiPref(pref, WIKI_UI_PREF_DEFAULTS[pref]),
    );
    window.localStorage.clear();
  });

  it('defaults with nothing stored: the panel open, the filter shown, Files open', () => {
    expect(readWikiUiPref('treePanelFolded')).toBe(false);
    expect(readWikiUiPref('filterShown')).toBe(true);
    expect(readWikiUiPref('filesFolded')).toBe(false);
    expect(Object.values(WIKI_UI_PREF_KEYS)).toEqual([
      'taskflow.wiki.treePanelFolded',
      'taskflow.wiki.filterShown',
      'taskflow.wiki.filesFolded',
    ]);
  });

  it('stores each fold under its taskflow.wiki.* key and reads it back; something else stored reads as the default', () => {
    writeWikiUiPref('treePanelFolded', true);
    writeWikiUiPref('filterShown', false);
    expect(window.localStorage.getItem('taskflow.wiki.treePanelFolded')).toBe('true');
    expect(window.localStorage.getItem('taskflow.wiki.filterShown')).toBe('false');
    expect(readWikiUiPref('treePanelFolded')).toBe(true);
    expect(readWikiUiPref('filterShown')).toBe(false);

    window.localStorage.setItem('taskflow.wiki.filesFolded', 'yes');
    expect(readWikiUiPref('filesFolded')).toBe(false);
  });

  it('every reader in this tab follows a change at once', () => {
    const first = renderHook(() => useWikiUiPref('filesFolded'));
    const second = renderHook(() => useWikiUiPref('filesFolded'));
    expect(first.result.current[0]).toBe(false);
    act(() => first.result.current[1](true));
    expect(first.result.current[0]).toBe(true);
    expect(second.result.current[0]).toBe(true);
    // Another pref is not touched.
    expect(renderHook(() => useWikiUiPref('treePanelFolded')).result.current[0]).toBe(false);
  });

  it('without storage it falls back to the defaults without throwing, and a fold still works in this tab', () => {
    blockStorage();
    expect(readWikiUiPref('treePanelFolded')).toBe(false);
    expect(readWikiUiPref('filterShown')).toBe(true);
    const { result } = renderHook(() => useWikiUiPref('treePanelFolded'));
    expect(result.current[0]).toBe(false);
    expect(() => act(() => result.current[1](true))).not.toThrow();
    expect(result.current[0]).toBe(true);
  });
});
