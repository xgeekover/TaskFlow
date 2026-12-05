import type { Editor, JSONContent } from '@tiptap/core';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { PERSONAL_WORKSPACE, TEAM_WORKSPACE_ID, teamWorkspace } from '../../support/fixtures';
import { installWiki, wikiPage, wikiPageId } from '../../support/fake-wiki';
import { cursorAtEnd, installProseMirrorDomStubs, typeInto } from '../../support/prosemirror-dom';
import { renderRoute } from '../../test-utils';

/**
 * The wiki editor on an Apple platform, where TipTap's `Mod` is ⌘ (W10 review N1): ⇧⌘S strikes through and does not
 * save; ⌘S saves. ProseMirror's keymap decides what `Mod` is when its module loads, so the platform is set before any
 * import of this file (jsdom's `navigator.platform` is empty — the other editor tests run as a non-Apple platform).
 */
const ownPlatform = vi.hoisted(() => {
  const own = Object.getOwnPropertyDescriptor(window.navigator, 'platform');
  Object.defineProperty(window.navigator, 'platform', { configurable: true, value: 'MacIntel' });
  return own;
});

// Put the platform back (W10 review R-C3-2): Vitest gives each test file its own environment today, but a run that
// shares one (`isolate: false`, a pool change) must not leave every later editor test on a Mac. Deleting the own
// property brings back jsdom's getter (an empty platform).
afterAll(() => {
  if (ownPlatform) {
    Object.defineProperty(window.navigator, 'platform', ownPlatform);
  } else {
    Reflect.deleteProperty(window.navigator, 'platform');
  }
});

const DESIGN = wikiPage({ id: wikiPageId(1), title: '설계', version: 3 });

function setup() {
  const workspace = teamWorkspace({ myRole: 'MEMBER' });
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspace] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  installWiki(api, workspace.id, [DESIGN]);
  return { api };
}

function saves(api: ReturnType<typeof setup>['api']) {
  return api.callsTo('PUT', `/wiki/pages/${DESIGN.id}/content`).map((call) => call.body as { version: number; doc: JSONContent });
}

beforeAll(() => {
  installProseMirrorDomStubs();
});

beforeEach(async () => {
  await changeLanguage('ko');
});

describe('wiki editor on an Apple platform (W10 N1)', () => {
  it('⇧⌘S strikes the selection through without saving; ⌘S saves', async () => {
    const { api } = setup();
    renderRoute(`/workspaces/${TEAM_WORKSPACE_ID}/wiki/pages/${DESIGN.id}`);
    await userEvent.click(await screen.findByRole('button', { name: '편집' }));
    const textbox = await screen.findByRole('textbox', { name: '페이지 본문' });
    const editor = (textbox as HTMLElement & { editor: Editor }).editor;
    act(() => {
      editor.commands.setContent('<p></p>', { emitUpdate: false });
      cursorAtEnd(editor);
      typeInto(editor, '지울 글');
      editor.commands.selectAll();
    });
    expect(screen.getByRole('button', { name: 'S 취소선' })).toHaveAttribute('aria-keyshortcuts', 'Meta+Shift+S');

    // A macOS browser may report the letter of ⇧⌘S unshifted ("s"); ProseMirror then goes by keyCode 83.
    expect(fireEvent.keyDown(textbox, { key: 's', code: 'KeyS', keyCode: 83, metaKey: true, shiftKey: true })).toBe(false);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', marks: [{ type: 'strike' }], text: '지울 글' }]);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 20)); // room for a save request that should not come
    });
    expect(saves(api)).toEqual([]);
    expect(screen.getByText('저장하지 않은 변경이 있습니다. 저장 단추나 ⌘S 로 저장하세요.')).toBeInTheDocument();

    fireEvent.keyDown(textbox, { key: 's', code: 'KeyS', keyCode: 83, metaKey: true });
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    expect(saves(api)[0]?.doc.content?.[0]?.content?.[0]?.marks).toEqual([{ type: 'strike' }]);

    // From the toolbar ⇧⌘S strikes too (R-C3-1) — ⌘ is the Mod here, so ⇧⌃S does nothing there.
    const strike = screen.getByRole('button', { name: 'S 취소선' });
    expect(fireEvent.keyDown(strike, { key: 's', code: 'KeyS', keyCode: 83, ctrlKey: true, shiftKey: true })).toBe(true);
    expect(editor.getJSON().content?.[0]?.content?.[0]?.marks).toEqual([{ type: 'strike' }]);
    expect(fireEvent.keyDown(strike, { key: 'S', code: 'KeyS', keyCode: 83, metaKey: true, shiftKey: true })).toBe(false);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', text: '지울 글' }]);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 20));
    });
    expect(saves(api)).toHaveLength(1);
  });

  it('the platform is a Mac only while this file runs (R-C3-2)', () => {
    expect(window.navigator.platform).toBe('MacIntel');
  });
});
