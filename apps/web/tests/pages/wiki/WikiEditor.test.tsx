import type { Editor, JSONContent } from '@tiptap/core';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { ApiFieldError } from '@/api/errors';
import { SIZE_METER_DELAY_MS } from '@/features/wiki/editor/WikiEditor';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { PERSONAL_WORKSPACE, TEAM_WORKSPACE_ID, teamWorkspace } from '../../support/fixtures';
import { installWiki, wikiPage, wikiPageId } from '../../support/fake-wiki';
import { cursorAtEnd, installProseMirrorDomStubs, typeInto } from '../../support/prosemirror-dom';
import { paste, tsv } from '../../support/wiki-paste';
import { renderRoute } from '../../test-utils';

/**
 * The wiki page's read view and editor (FR-357, FR-358, AC-370; links AC-371): Markdown input rules, an explicit save
 * with the page `version`, the conflict dialog that keeps the draft, the unsaved-change guard, the size meter that
 * blocks a document over 1 MiB, and the notice for a page that went to the trash meanwhile. Cycle 2 (W10 review): edits
 * typed during a save stay unsaved (R1), "load latest" closes its confirmation (R2), stored link/image attributes
 * cannot weaken the rendering (R3, R4), the debounced meter (R5), table limits and the document-limit message (R6),
 * names and shortcuts (R7), the page refresh after a 409 (R10) and shortcuts only from the editor (R12). Cycle 3:
 * Mod+Shift+S strikes through without saving (N1), the limit message only for the real limit errors (N2), Mod+S from
 * the Save/Close row (N4) and the meter test on fake timers (N5). The Apple-platform ⇧⌘S case is in
 * WikiEditor.apple.test.tsx (ProseMirror's keymap decides what `Mod` is when its module loads). W11 (AC-372): a paste
 * over the table limits is refused with a notice in the editor; the paste paths themselves are unit-tested in
 * tests/features/wiki/editor/paste/.
 */
const BASE = `/workspaces/${TEAM_WORKSPACE_ID}/wiki`;
const DESIGN = wikiPage({ id: wikiPageId(1), title: '설계', version: 3 });
const LINKED: JSONContent = {
  type: 'doc',
  content: [
    {
      type: 'paragraph',
      content: [
        { type: 'text', text: '바깥 ' },
        {
          type: 'text',
          marks: [{ type: 'link', attrs: { href: 'https://example.com/a', target: '_blank', rel: 'noopener noreferrer nofollow', class: null } }],
          text: '예시',
        },
      ],
    },
  ],
};

function setup() {
  const workspace = teamWorkspace({ myRole: 'MEMBER' });
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspace] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  const wiki = installWiki(api, workspace.id, [DESIGN]);
  return { api, wiki };
}

async function openEditor(): Promise<{ editor: Editor; textbox: HTMLElement }> {
  renderRoute(`${BASE}/pages/${DESIGN.id}`);
  await userEvent.click(await screen.findByRole('button', { name: '편집' }));
  const textbox = await screen.findByRole('textbox', { name: '페이지 본문' });
  // TipTap keeps its editor on the editable element (`view.dom.editor`) — jsdom cannot type into contenteditable.
  const editor = (textbox as HTMLElement & { editor: Editor }).editor;
  return { editor, textbox };
}

function typed(editor: Editor, text: string, content = '<p></p>'): JSONContent {
  act(() => {
    editor.commands.setContent(content, { emitUpdate: false });
    cursorAtEnd(editor);
    typeInto(editor, text);
  });
  return editor.getJSON();
}

function saves(api: ReturnType<typeof setup>['api']) {
  return api.callsTo('PUT', `/wiki/pages/${DESIGN.id}/content`).map((call) => call.body as { version: number; doc: JSONContent });
}

/** A document with one table of `rows` × `columns` one-paragraph cells (`text` in the first cell). */
function tableDoc(rows: number, columns: number): JSONContent {
  const cell = (index: number): JSONContent => ({
    type: 'tableCell',
    attrs: { colspan: 1, rowspan: 1, colwidth: null },
    content: [index === 0 ? { type: 'paragraph', content: [{ type: 'text', text: '첫 칸' }] } : { type: 'paragraph' }],
  });
  return {
    type: 'doc',
    content: [
      {
        type: 'table',
        content: Array.from({ length: rows }, (_row, r) => ({
          type: 'tableRow',
          content: Array.from({ length: columns }, (_column, c) => cell(r * columns + c)),
        })),
      },
    ],
  };
}

/** Puts the cursor into the first table cell. */
function cursorInFirstCell(editor: Editor): void {
  act(() => {
    let inside = 0;
    editor.state.doc.descendants((node, pos) => {
      if (inside === 0 && node.type.name === 'paragraph') {
        inside = pos + 1;
      }
    });
    editor.commands.setTextSelection(inside);
  });
}

beforeAll(() => {
  installProseMirrorDomStubs();
});

beforeEach(async () => {
  await changeLanguage('ko');
});

describe('wiki editor (W10, AC-370)', () => {
  it('Markdown input rules make a heading, lists, a quote, bold and inline code', async () => {
    setup();
    const { editor } = await openEditor();
    expect(typed(editor, '# 제목').content?.[0]).toMatchObject({ type: 'heading', attrs: { level: 1 } });
    expect(typed(editor, '- 항목').content?.[0]).toMatchObject({ type: 'bulletList' });
    expect(typed(editor, '1. 첫째').content?.[0]).toMatchObject({ type: 'orderedList', attrs: { start: 1, type: null } });
    expect(typed(editor, '> 인용').content?.[0]).toMatchObject({ type: 'blockquote' });
    expect(typed(editor, '**b** ').content?.[0]?.content?.[0]).toEqual({ type: 'text', marks: [{ type: 'bold' }], text: 'b' });
    expect(typed(editor, '`c` ').content?.[0]?.content?.[0]).toEqual({ type: 'text', marks: [{ type: 'code' }], text: 'c' });
  });

  it('saves with the button and with Mod+S, each time with the version it started from', async () => {
    const { api, wiki } = setup();
    const { editor, textbox } = await openEditor();
    typed(editor, '첫 저장');
    await waitFor(() => expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument());
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    expect(saves(api)[0]).toEqual({ version: 3, doc: editor.getJSON() });
    await waitFor(() => expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument());
    expect(wiki.docs.get(DESIGN.id)).toEqual(editor.getJSON());

    typed(editor, ' 둘째', editor.getHTML());
    fireEvent.keyDown(textbox, { key: 's', ctrlKey: true });
    await waitFor(() => expect(saves(api)).toHaveLength(2));
    expect(saves(api)[1]?.version).toBe(4);
  });

  it('a 409 opens the conflict dialog and keeps the draft; "load latest" asks first and then replaces it', async () => {
    const { api, wiki } = setup();
    const { editor } = await openEditor();
    typed(editor, '내 초안');
    wiki.docs.set(DESIGN.id, { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: '남의 판' }] }] });
    wiki.bump('설계');
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    const dialog = await screen.findByRole('dialog', { name: '다른 사람이 먼저 이 페이지를 저장했습니다' });
    expect(editor.getText()).toBe('내 초안');
    expect(within(dialog).getByRole('button', { name: '내 초안 복사' })).toBeInTheDocument();

    await userEvent.click(within(dialog).getByRole('button', { name: '초안 유지' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(editor.getText()).toBe('내 초안');

    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    const again = await screen.findByRole('dialog', { name: '다른 사람이 먼저 이 페이지를 저장했습니다' });
    await userEvent.click(within(again).getByRole('button', { name: '최신 불러오기' }));
    const confirm = await screen.findByRole('dialog', { name: '최신 판을 불러올까요?' });
    await userEvent.click(within(confirm).getByRole('button', { name: '최신 불러오기' }));
    await waitFor(() => expect(editor.getText()).toBe('남의 판'));
    // The confirmation closes with the load (R2) — no dialog is left to trap the focus.
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();
    expect(saves(api)).toHaveLength(2);
    expect(saves(api).map((body) => body.version)).toEqual([3, 3]);

    typed(editor, ' 내 것', editor.getHTML());
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(saves(api)).toHaveLength(3));
    expect(saves(api)[2]?.version).toBe(4);
    await waitFor(() => expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument());

    // A later conflict opens the conflict dialog again.
    wiki.bump('설계');
    typed(editor, ' 또', editor.getHTML());
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    expect(await screen.findByRole('dialog', { name: '다른 사람이 먼저 이 페이지를 저장했습니다' })).toBeInTheDocument();
    expect(saves(api)[3]?.version).toBe(5);
  });

  it('leaving with unsaved changes asks first (in the app and on tab close)', async () => {
    setup();
    const { editor } = await openEditor();
    typed(editor, '저장 안 함');
    const unload = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(unload);
    expect(unload.defaultPrevented).toBe(true);

    const crumbs = screen.getByRole('navigation', { name: '위치' });
    await userEvent.click(within(crumbs).getByRole('link', { name: '위키' }));
    const dialog = await screen.findByRole('dialog', { name: '저장하지 않고 나갈까요?' });
    await userEvent.click(within(dialog).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByRole('textbox', { name: '페이지 본문' })).toBeInTheDocument();

    await userEvent.click(within(screen.getByRole('navigation', { name: '위치' })).getByRole('link', { name: '위키' }));
    const second = await screen.findByRole('dialog', { name: '저장하지 않고 나갈까요?' });
    await userEvent.click(within(second).getByRole('button', { name: '저장하지 않고 나가기' }));
    await waitFor(() => expect(screen.queryByRole('textbox', { name: '페이지 본문' })).not.toBeInTheDocument());
  });

  it('measures the request size: a warning from 90%, and above 1 MiB the save is blocked with a notice', async () => {
    const { api } = setup();
    const { editor, textbox } = await openEditor();
    const big = (chars: number): JSONContent => ({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: 'a'.repeat(chars) }] }],
    });
    act(() => {
      editor.commands.setContent(big(960_000));
    });
    expect(await screen.findByText('페이지가 거의 찼습니다')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '저장' })).toBeEnabled();

    act(() => {
      editor.commands.setContent(big(1_048_600));
    });
    expect(await screen.findByText('페이지가 너무 커서 저장할 수 없습니다')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '저장' })).toBeDisabled();
    fireEvent.keyDown(textbox, { key: 's', metaKey: true });
    await act(async () => {
      await Promise.resolve();
    });
    expect(saves(api)).toEqual([]);
  });

  it('a save after the page went to the trash shows the notice with "copy my draft" and keeps the editor', async () => {
    const { wiki } = setup();
    const user = userEvent.setup();
    const { editor } = await openEditor();
    typed(editor, '사라진 페이지의 초안');
    wiki.pages.splice(0, wiki.pages.length);
    await user.click(screen.getByRole('button', { name: '저장' }));
    const notice = await screen.findByText('이 페이지는 더 이상 저장할 수 없습니다');
    expect(screen.getByRole('textbox', { name: '페이지 본문' })).toBeInTheDocument();
    await user.click(within(notice.closest('[role="alert"]') as HTMLElement).getByRole('button', { name: '내 초안 복사' }));
    expect(await navigator.clipboard.readText()).toBe('사라진 페이지의 초안');
  });

  it('the toolbar is one tab stop with named buttons and arrow-key roving', async () => {
    setup();
    await openEditor();
    const toolbar = screen.getByRole('toolbar', { name: '서식' });
    const buttons = within(toolbar).getAllByRole('button');
    expect(buttons.length).toBeGreaterThan(20);
    expect(buttons.filter((button) => button.tabIndex === 0)).toHaveLength(1);
    expect(within(toolbar).getByRole('button', { name: 'B 굵게' })).toHaveAttribute('aria-pressed', 'false');
    expect(within(toolbar).getByRole('button', { name: '표 넣기' })).toBeInTheDocument();
    buttons[0]?.focus();
    await userEvent.keyboard('{ArrowRight}');
    expect(buttons[1]).toHaveFocus();
    await userEvent.keyboard('{End}');
    expect(buttons.at(-1)).toHaveFocus();
    await userEvent.keyboard('{ArrowRight}');
    expect(buttons[0]).toHaveFocus();
  });

  it('names contain the visible text, shortcuts are aria-keyshortcuts in Ctrl/⌘ words, unavailable buttons look disabled (R7)', async () => {
    setup();
    const { editor } = await openEditor();
    const toolbar = screen.getByRole('toolbar', { name: '서식' });
    for (const button of within(toolbar).getAllByRole('button')) {
      const name = button.getAttribute('aria-label') ?? '';
      const visible = button.textContent ?? '';
      if (/[\p{L}\p{N}]/u.test(visible)) {
        expect(name.startsWith(visible), `${name} starts with ${visible}`).toBe(true); // WCAG 2.5.3 label in name
      } else {
        expect(button.querySelector('[aria-hidden="true"]')?.textContent, name).toBe(visible); // an icon
      }
      expect(`${name} ${button.title} ${button.getAttribute('aria-keyshortcuts') ?? ''}`).not.toMatch(/Mod/);
    }
    expect(screen.getByRole('button', { name: 'H1 제목 1' })).toHaveAttribute('aria-keyshortcuts', 'Control+Alt+1');
    const bold = screen.getByRole('button', { name: 'B 굵게' });
    expect(bold).toHaveAttribute('aria-keyshortcuts', 'Control+B');
    expect(bold).toHaveAttribute('title', '굵게 (Ctrl+B)');
    expect(screen.getByRole('button', { name: '되돌리기' })).toHaveAttribute('aria-keyshortcuts', 'Control+Z');
    expect(screen.getByRole('button', { name: '링크' })).toHaveAttribute('aria-keyshortcuts', 'Control+K');

    // Outside a table the table actions are unavailable: still focusable, marked and drawn as disabled, inert.
    const addRow = screen.getByRole('button', { name: '+R 아래에 행 추가' });
    expect(addRow).toHaveAttribute('aria-disabled', 'true');
    expect(addRow).toHaveAttribute('data-disabled');
    expect(addRow).toBeEnabled();
    expect(bold).not.toHaveAttribute('data-disabled');
    const before = editor.getJSON();
    await userEvent.click(addRow);
    expect(editor.getJSON()).toEqual(before);

    typed(editor, '글');
    await waitFor(() => expect(screen.getByText('저장하지 않은 변경이 있습니다. 저장 단추나 Ctrl+S 로 저장하세요.')).toBeInTheDocument());
  });

  it('add column / add row stop at the FR-355 grid limits — 50 columns, 500 rows (R6)', async () => {
    setup();
    const { editor } = await openEditor();
    const addRow = () => screen.getByRole('button', { name: '+R 아래에 행 추가' });
    const addColumn = () => screen.getByRole('button', { name: '+C 오른쪽에 열 추가' });

    act(() => {
      editor.commands.setContent(tableDoc(1, 49));
    });
    cursorInFirstCell(editor);
    await waitFor(() => expect(addColumn()).toHaveAttribute('aria-disabled', 'false'));
    await userEvent.click(addColumn());
    const firstRow = (): JSONContent[] => {
      const doc: JSONContent = editor.getJSON();
      return doc.content?.[0]?.content?.[0]?.content ?? [];
    };
    expect(firstRow()).toHaveLength(50);
    await waitFor(() => expect(addColumn()).toHaveAttribute('aria-disabled', 'true'));
    await userEvent.click(addColumn());
    expect(firstRow()).toHaveLength(50);
    expect(addRow()).toHaveAttribute('aria-disabled', 'false');

    act(() => {
      editor.commands.setContent(tableDoc(500, 1));
    });
    cursorInFirstCell(editor);
    await waitFor(() => expect(addRow()).toHaveAttribute('aria-disabled', 'true'));
    await userEvent.click(addRow());
    expect(editor.getJSON().content?.[0]?.content).toHaveLength(500);
    expect(addColumn()).toHaveAttribute('aria-disabled', 'false');
  });

  it('split cell is aria-disabled when the split would take the table over 10,000 cells (W10 review R-C3-3)', async () => {
    setup();
    const { editor } = await openEditor();
    const splitCell = () => screen.getByRole('button', { name: '셀 나누기' });
    const cell = (colspan: number, rowspan: number, text?: string): JSONContent => ({
      type: 'tableCell',
      attrs: { colspan, rowspan, colwidth: null },
      content: [text ? { type: 'paragraph', content: [{ type: 'text', text }] } : { type: 'paragraph' }],
    });
    /** A merged cell of 50 columns × `rowspan` rows on top (its other rows hold no cell of their own), then a row of 50 cells. */
    const merged = (rowspan: number): JSONContent => ({
      type: 'doc',
      content: [
        {
          type: 'table',
          content: [
            { type: 'tableRow', content: [cell(50, rowspan, '합친 칸')] },
            ...Array.from({ length: rowspan - 1 }, () => ({ type: 'tableRow', content: [] })),
            { type: 'tableRow', content: Array.from({ length: 50 }, () => cell(1, 1)) },
          ],
        },
      ],
    });

    // 51 cells; splitting the 50 × 200 cell makes 51 + 9,999 = 10,050 — over the limit, while the table is small.
    act(() => {
      editor.commands.setContent(merged(200));
    });
    cursorInFirstCell(editor);
    await waitFor(() => expect(splitCell()).toHaveAttribute('aria-disabled', 'true'));
    const before = editor.getJSON();
    await userEvent.click(splitCell());
    expect(editor.getJSON()).toEqual(before);

    // 50 × 199: 51 + 9,949 = 10,000 — at the limit, so it may split.
    act(() => {
      editor.commands.setContent(merged(199));
    });
    cursorInFirstCell(editor);
    await waitFor(() => expect(splitCell()).toHaveAttribute('aria-disabled', 'false'));
  });

  it('a 400 for a document limit shows its own message; another 400 keeps the generic one (R6)', async () => {
    const { api } = setup();
    let field = 'doc.content[0].content[0].content[0]';
    api.on('PUT', '/wiki/pages/:pageId/content', () =>
      problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field, code: 'INVALID_VALUE', message: 'Node depth exceeds 32.' }] }),
    );
    const { editor } = await openEditor();
    typed(editor, '깊은 목록');
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    expect(await screen.findByText('페이지가 위키 문서 한도를 넘어 저장하지 못했습니다')).toBeInTheDocument();
    expect(screen.getByText(/표 하나는 500 행·50 열·10,000 셀/)).toBeInTheDocument();
    expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument();
    expect(editor.getText()).toBe('깊은 목록');

    field = 'version';
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(screen.queryByText('페이지가 위키 문서 한도를 넘어 저장하지 못했습니다')).not.toBeInTheDocument());
    expect(saves(api)).toHaveLength(2);
    expect(screen.getByRole('alert')).toBeInTheDocument();
  });

  it('the limit message only for the server limit errors; an href, src or alt refusal keeps the generic one (N2)', async () => {
    const { api } = setup();
    const limit = '페이지가 위키 문서 한도를 넘어 저장하지 못했습니다';
    const generic = '입력값을 확인해 주세요.';
    // The shapes StreamingWikiDocumentCodec answers with: limits on a node's own path, refusals on its parts.
    const deepNode = `doc${'.content[0]'.repeat(32)}`; // depth 33
    const cases: [ApiFieldError, boolean][] = [
      [{ field: 'doc', code: 'TOO_LONG', message: 'The document has more than 100,000 nodes.' }, true],
      [{ field: 'doc.content[0].content[0].marks[0].attrs.href', code: 'INVALID_VALUE', message: 'This value is not allowed.' }, false],
      [{ field: 'doc.content[1].content[500]', code: 'TOO_LONG', message: 'A table has at most 500 rows.' }, true],
      [{ field: 'doc.content[2].attrs.src', code: 'INVALID_VALUE', message: 'This value is not allowed.' }, false],
      [{ field: 'doc.content[1].content[0].content[50]', code: 'TOO_LONG', message: 'A table has at most 50 columns.' }, true],
      [{ field: 'doc.content[2].attrs.alt', code: 'TOO_LONG', message: 'This value is not allowed.' }, false],
      [{ field: deepNode, code: 'INVALID_VALUE', message: 'Node depth exceeds 32.' }, true],
      [{ field: 'doc.content[0].content[0].marks[0].attrs.href', code: 'INVALID_FORMAT', message: 'This value is not allowed.' }, false],
      [{ field: 'doc.content[0].type', code: 'INVALID_VALUE', message: 'Unknown node type.' }, false],
      [{ field: 'doc', code: 'INVALID_FORMAT', message: 'doc must be an object.' }, false],
    ];
    let current: ApiFieldError | undefined;
    api.on('PUT', '/wiki/pages/:pageId/content', () => problem(400, 'VALIDATION_FAILED', { fieldErrors: current ? [current] : [] }));
    const { editor } = await openEditor();
    typed(editor, '한도');
    const saveButton = screen.getByRole('button', { name: '저장' });
    for (const [fieldError, isLimit] of cases) {
      current = fieldError;
      const before = saves(api).length;
      await waitFor(() => expect(saveButton).toBeEnabled());
      await userEvent.click(saveButton);
      await waitFor(() => expect(saves(api)).toHaveLength(before + 1));
      const shown = await screen.findByText(isLimit ? limit : generic);
      expect(shown, `${fieldError.field} ${fieldError.code}`).toBeInTheDocument();
      expect(screen.queryByText(isLimit ? generic : limit), `${fieldError.field} ${fieldError.code}`).not.toBeInTheDocument();
    }
    expect(editor.getText()).toBe('한도');
  });

  it('edits typed while a save is on its way stay unsaved, keep both guards on and go with the next save (R1)', async () => {
    const { api, wiki } = setup();
    let release: () => void = () => undefined;
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    api.on('PUT', '/wiki/pages/:pageId/content', async (call, { pageId }) => {
      await held;
      const page = wiki.pages.find((candidate) => candidate.id === pageId);
      const body = call.body as { version: number; doc: unknown };
      if (!page || body.version !== page.version) {
        return problem(409, 'VERSION_CONFLICT');
      }
      wiki.docs.set(page.id, body.doc);
      page.version += 1;
      return json(page);
    });
    const { editor } = await openEditor();
    typed(editor, '첫 판');
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    act(() => {
      typeInto(editor, '.'); // typed before the answer arrives — the editor stays editable
    });
    expect(editor.isEditable).toBe(true);
    release();
    expect(await screen.findByText('페이지를 저장했습니다.')).toBeInTheDocument();
    expect(saves(api)[0]?.doc.content?.[0]?.content?.[0]?.text).toBe('첫 판');

    expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument();
    const unload = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(unload);
    expect(unload.defaultPrevented).toBe(true);
    await userEvent.click(within(screen.getByRole('navigation', { name: '위치' })).getByRole('link', { name: '위키' }));
    const leave = await screen.findByRole('dialog', { name: '저장하지 않고 나갈까요?' });
    await userEvent.click(within(leave).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(saves(api)).toHaveLength(2));
    expect(saves(api)[1]).toEqual({ version: 4, doc: editor.getJSON() });
    expect(saves(api)[1]?.doc.content?.[0]?.content?.[0]?.text).toBe('첫 판.');
    await waitFor(() => expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument());
    const after = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(after);
    expect(after.defaultPrevented).toBe(false);
  });

  it('the size meter measures after a pause in typing, a save measures at once (R5)', async () => {
    const { api } = setup();
    const { editor, textbox } = await openEditor();
    const getJSON = vi.spyOn(editor, 'getJSON');
    // Fake timers for the debounce (N5): the meter's own setTimeout only; the clock still follows real time.
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true });
    try {
      act(() => {
        cursorAtEnd(editor);
        typeInto(editor, 'abcdefghij');
      });
      expect(getJSON).not.toHaveBeenCalled(); // not once per keystroke
      act(() => {
        vi.advanceTimersByTime(SIZE_METER_DELAY_MS - 1);
      });
      expect(getJSON).not.toHaveBeenCalled();
      act(() => {
        vi.advanceTimersByTime(1);
      });
      expect(getJSON).toHaveBeenCalledTimes(1); // once, after the pause
      act(() => {
        vi.advanceTimersByTime(SIZE_METER_DELAY_MS * 3);
      });
      expect(getJSON).toHaveBeenCalledTimes(1);
    } finally {
      vi.useRealTimers();
    }
    getJSON.mockRestore();

    act(() => {
      editor.commands.setContent({
        type: 'doc',
        content: [{ type: 'paragraph', content: [{ type: 'text', text: 'a'.repeat(1_048_600) }] }],
      });
    });
    fireEvent.keyDown(textbox, { key: 's', ctrlKey: true }); // before the meter has caught up
    expect(screen.getByText('페이지가 너무 커서 저장할 수 없습니다')).toBeInTheDocument();
    await act(async () => {
      await Promise.resolve();
    });
    expect(saves(api)).toEqual([]);
  });

  it('Mod+S and Mod+K act from the editor, its toolbar and the Save/Close row, not from a dialog (R12, N4)', async () => {
    const { api } = setup();
    const { editor, textbox } = await openEditor();
    typed(editor, '단축키');
    fireEvent.keyDown(textbox, { key: 'k', ctrlKey: true });
    const dialog = await screen.findByRole('dialog', { name: '링크' });
    const address = within(dialog).getByRole('textbox', { name: /주소/ });
    fireEvent.keyDown(address, { key: 's', ctrlKey: true });
    fireEvent.keyDown(address, { key: 'k', metaKey: true });
    await act(async () => {
      await Promise.resolve();
    });
    expect(saves(api)).toEqual([]);
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
    const cancel = within(dialog).getAllByRole('button', { name: '취소' }).at(-1) as HTMLElement;
    await userEvent.click(cancel);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

    fireEvent.keyDown(screen.getByRole('button', { name: 'B 굵게' }), { key: 's', ctrlKey: true });
    await waitFor(() => expect(saves(api)).toHaveLength(1));

    // N4: focus on the Save or Close button is still in the editing area — Mod+S saves there instead of reaching the
    // browser's "save page" (the key's default is prevented).
    const saveButton = screen.getByRole('button', { name: '저장' });
    await waitFor(() => expect(saveButton).toBeEnabled());
    expect(fireEvent.keyDown(saveButton, { key: 's', ctrlKey: true })).toBe(false);
    await waitFor(() => expect(saves(api)).toHaveLength(2));
    await waitFor(() => expect(saveButton).toBeEnabled());
    expect(fireEvent.keyDown(screen.getByRole('button', { name: '편집 닫기' }), { key: 's', metaKey: true })).toBe(false);
    await waitFor(() => expect(saves(api)).toHaveLength(3));
    expect(saves(api).map((body) => body.version)).toEqual([3, 4, 5]);
  });

  it('Mod+Shift+S is strikethrough, not a save; a key an inner handler already took is no save either (N1)', async () => {
    const { api } = setup();
    const { editor, textbox } = await openEditor();
    typed(editor, '지울 글');
    act(() => {
      editor.commands.selectAll();
    });
    const settle = () =>
      act(async () => {
        await new Promise((resolve) => setTimeout(resolve, 20)); // room for a save request that should not come
      });

    // Ctrl+Shift+S (TipTap's Mod is Ctrl on this test platform): ProseMirror strikes the selection through and takes
    // the key. Browsers report the shifted letter as "S", with keyCode 83.
    expect(fireEvent.keyDown(textbox, { key: 'S', code: 'KeyS', keyCode: 83, ctrlKey: true, shiftKey: true })).toBe(false);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', marks: [{ type: 'strike' }], text: '지울 글' }]);
    // Meta+Shift+S is no binding here, so nothing inside takes it — still no save.
    fireEvent.keyDown(textbox, { key: 's', code: 'KeyS', keyCode: 83, metaKey: true, shiftKey: true });
    // From the toolbar or the Save/Close row, where ProseMirror never sees the key, it strikes the editor's selection
    // through (here: off, then on again) and the browser gets nothing (W10 review R-C3-1) — still no save.
    const strike = screen.getByRole('button', { name: 'S 취소선' });
    expect(fireEvent.keyDown(strike, { key: 'S', code: 'KeyS', keyCode: 83, ctrlKey: true, shiftKey: true })).toBe(false);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', text: '지울 글' }]);
    const close = screen.getByRole('button', { name: '편집 닫기' });
    expect(fireEvent.keyDown(close, { key: 'S', code: 'KeyS', keyCode: 83, ctrlKey: true, shiftKey: true })).toBe(false);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', marks: [{ type: 'strike' }], text: '지울 글' }]);
    // Meta is not the Mod on this platform: ⇧⊞S from the toolbar does nothing.
    expect(fireEvent.keyDown(strike, { key: 'S', code: 'KeyS', keyCode: 83, metaKey: true, shiftKey: true })).toBe(true);
    // A Mod+S that a handler inside the editor already took (defaultPrevented) is left to that handler.
    textbox.addEventListener('keydown', (event) => event.preventDefault(), { once: true });
    fireEvent.keyDown(textbox, { key: 's', ctrlKey: true });
    await settle();
    expect(saves(api)).toEqual([]);
    expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument();
    expect(editor.getJSON().content?.[0]?.content?.[0]?.marks).toEqual([{ type: 'strike' }]);

    // Plain Mod+S still saves — the struck-through text included.
    fireEvent.keyDown(textbox, { key: 's', ctrlKey: true });
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    expect(saves(api)[0]?.doc.content?.[0]?.content?.[0]?.marks).toEqual([{ type: 'strike' }]);
    await settle();
    expect(saves(api)).toHaveLength(1);
  });

  it('on a non-Latin layout the key code names the letter: Mod+S saves, Mod+K links, Mod+Shift+S strikes (R-C3-4)', async () => {
    const { api } = setup();
    const { editor, textbox } = await openEditor();
    typed(editor, '한글 글');
    act(() => {
      editor.commands.selectAll();
    });
    // The Korean 2-set layout reports ㅏ for the K key and ㄴ for S; a Russian one ы for S.
    expect(fireEvent.keyDown(textbox, { key: 'ㅏ', code: 'KeyK', keyCode: 75, ctrlKey: true })).toBe(false);
    const dialog = await screen.findByRole('dialog', { name: '링크' });
    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(dialog).not.toBeInTheDocument();

    const strike = screen.getByRole('button', { name: 'S 취소선' });
    expect(fireEvent.keyDown(strike, { key: 'ㄴ', code: 'KeyS', keyCode: 83, ctrlKey: true, shiftKey: true })).toBe(false);
    expect(editor.getJSON().content?.[0]?.content?.[0]?.marks).toEqual([{ type: 'strike' }]);

    expect(fireEvent.keyDown(textbox, { key: 'ы', code: 'KeyS', keyCode: 83, ctrlKey: true })).toBe(false);
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    // Another non-Latin letter on a key the editor does not use is nothing.
    expect(fireEvent.keyDown(textbox, { key: 'ㅇ', code: 'KeyD', keyCode: 68, ctrlKey: true })).toBe(true);
  });

  it('a 409 refreshes the page without remounting the editor; dropping the draft then shows the latest (R10)', async () => {
    const { api, wiki } = setup();
    const { editor, textbox } = await openEditor();
    typed(editor, '내 초안');
    wiki.docs.set(DESIGN.id, { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: '남의 판' }] }] });
    wiki.bump('설계');
    const pageReads = () => api.callsTo('GET', `/wiki/pages/${DESIGN.id}`).length;
    const readsBefore = pageReads();
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    const dialog = await screen.findByRole('dialog', { name: '다른 사람이 먼저 이 페이지를 저장했습니다' });
    await waitFor(() => expect(pageReads()).toBeGreaterThan(readsBefore));
    await userEvent.click(within(dialog).getByRole('button', { name: '초안 유지' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByRole('textbox', { name: '페이지 본문' })).toBe(textbox);
    expect(editor.isDestroyed).toBe(false);
    expect(editor.getText()).toBe('내 초안');

    await userEvent.click(screen.getByRole('button', { name: '편집 닫기' }));
    const leave = await screen.findByRole('dialog', { name: '저장하지 않고 나갈까요?' });
    await userEvent.click(within(leave).getByRole('button', { name: '저장하지 않고 나가기' }));
    const content = await screen.findByRole('document', { name: "'설계' 본문" });
    await waitFor(() => expect(content).toHaveTextContent('남의 판'));
    expect(pageReads()).toBe(readsBefore + 1);
  });

  it('the link dialog refuses an address the rule refuses and links a selection with an allowed one', async () => {
    setup();
    const { editor, textbox } = await openEditor();
    typed(editor, '링크 글');
    act(() => {
      editor.commands.selectAll();
    });
    fireEvent.keyDown(textbox, { key: 'k', ctrlKey: true });
    const dialog = await screen.findByRole('dialog', { name: '링크' });
    const address = within(dialog).getByRole('textbox', { name: /주소/ });
    await userEvent.type(address, 'javascript:alert(1)');
    await userEvent.click(within(dialog).getByRole('button', { name: '적용' }));
    expect(within(dialog).getByText(/쓸 수 없는 주소입니다/)).toBeInTheDocument();
    await userEvent.clear(address);
    await userEvent.type(address, 'https://example.com/x');
    await userEvent.click(within(dialog).getByRole('button', { name: '적용' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(editor.getJSON().content?.[0]?.content?.[0]?.marks).toEqual([
      { type: 'link', attrs: { href: 'https://example.com/x', target: '_blank', rel: 'noopener noreferrer nofollow', class: null } },
    ]);
  });
});

describe('wiki editor paste (W11, AC-372)', () => {
  it('pastes Excel/TSV cells as a table, and refuses one over the limits with a notice, the page unchanged', async () => {
    setup();
    const { editor } = await openEditor();
    const before = editor.getJSON();
    let taken = false;
    act(() => {
      taken = paste(editor, { text: tsv(201, 50) });
    });
    expect(taken).toBe(true);
    const notice = await screen.findByRole('alert');
    expect(within(notice).getByText('표가 너무 커서 붙여넣지 않았습니다')).toBeInTheDocument();
    expect(
      within(notice).getByText(
        '붙여넣으면 표가 201 행·50 열·10,050 셀이 됩니다. 표 하나는 500 행·50 열·10,000 셀까지입니다. 페이지는 바뀌지 않았습니다.',
      ),
    ).toBeInTheDocument();
    expect(editor.getJSON()).toEqual(before);
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();

    act(() => {
      taken = paste(editor, { text: 'a\tb\r\nc\td\r\n' });
    });
    expect(taken).toBe(true);
    expect(editor.getJSON().content?.some((node) => node.type === 'table')).toBe(true);
    expect(await screen.findByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument();
  });
});

describe('wiki read view (W10, AC-371)', () => {
  it('renders the stored document with the schema, read only; an external link has rel="noopener noreferrer nofollow"', async () => {
    const { wiki } = setup();
    wiki.docs.set(DESIGN.id, LINKED);
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const content = await screen.findByRole('document', { name: "'설계' 본문" });
    const link = await within(content).findByRole('link', { name: '예시' });
    expect(link).toHaveAttribute('href', 'https://example.com/a');
    expect(link).toHaveAttribute('rel', 'noopener noreferrer nofollow');
    expect(link).toHaveAttribute('target', '_blank');
    expect(content).toHaveAttribute('contenteditable', 'false');
  });

  it('a stored link with a null or other target/rel still renders the fixed rel and a new tab, never a class (R3)', async () => {
    const { wiki } = setup();
    const stored = (href: string, text: string, attrs: Record<string, unknown>): JSONContent => ({
      type: 'text',
      marks: [{ type: 'link', attrs: { href, ...attrs } }],
      text,
    });
    const doc: JSONContent = {
      type: 'doc',
      content: [
        {
          type: 'paragraph',
          content: [
            stored('https://example.com/null', '널', { target: null, rel: null, class: null }),
            { type: 'text', text: ' ' },
            stored('https://example.com/other', '다른 값', { target: '_self', rel: 'opener', class: 'tf-evil' }),
          ],
        },
      ],
    };
    wiki.docs.set(DESIGN.id, doc);
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const content = await screen.findByRole('document', { name: "'설계' 본문" });
    for (const name of ['널', '다른 값']) {
      const link = await within(content).findByRole('link', { name });
      expect(link).toHaveAttribute('rel', 'noopener noreferrer nofollow');
      expect(link).toHaveAttribute('target', '_blank');
      expect(link).not.toHaveAttribute('class');
    }

    // The editor draws the same way; the stored attributes are not rewritten by rendering (getJSON is unchanged).
    await userEvent.click(screen.getByRole('button', { name: '편집' }));
    const textbox = await screen.findByRole('textbox', { name: '페이지 본문' });
    const editor = (textbox as HTMLElement & { editor: Editor }).editor;
    expect(within(textbox).getByRole('link', { name: '널' })).toHaveAttribute('rel', 'noopener noreferrer nofollow');
    expect(editor.getJSON()).toEqual(doc);
  });

  it('a stored image whose src the rule refuses renders without src; a wiki preview renders (R4)', async () => {
    const { wiki } = setup();
    const preview = '/api/v1/wiki/files/0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b/preview';
    const image = (src: string, alt: string): JSONContent => ({
      type: 'image',
      attrs: { src, alt, title: null, width: null, height: null },
    });
    wiki.docs.set(DESIGN.id, {
      type: 'doc',
      content: [
        image('https://tracker.example/pixel.gif', '추적'),
        image('/api/v1/wiki/files/0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b/download', '다운로드'),
        image('javascript:alert(1)', '스크립트'),
        image(preview, '미리보기'),
      ],
    });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const content = await screen.findByRole('document', { name: "'설계' 본문" });
    await waitFor(() => expect(content.querySelectorAll('img')).toHaveLength(4));
    const withSrc = [...content.querySelectorAll('img[src]')];
    expect(withSrc.map((element) => element.getAttribute('src'))).toEqual([preview]);
    const refused = [...content.querySelectorAll('img[data-wiki-image-refused]')];
    expect(refused.map((element) => element.getAttribute('alt'))).toEqual(['추적', '다운로드', '스크립트']);
    expect(refused.every((element) => !element.hasAttribute('src'))).toBe(true);
  });
});
