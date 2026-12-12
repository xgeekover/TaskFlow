import type { Editor, JSONContent } from '@tiptap/core';
import { MarkdownManager } from '@tiptap/markdown';
import { undoDepth } from '@tiptap/pm/history';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { installFakeUploads } from '../../support/fake-upload';
import { PERSONAL_WORKSPACE, TEAM_WORKSPACE_ID, teamWorkspace } from '../../support/fixtures';
import { installWiki, wikiPage, wikiPageId, wikiPreviewUrl, wikiFileId } from '../../support/fake-wiki';
import { cursorAtEnd, installProseMirrorDomStubs, typeInto } from '../../support/prosemirror-dom';
import { paste } from '../../support/wiki-paste';
import { renderRoute } from '../../test-utils';

/** Makes the rich text → Markdown conversion fail, for the plain-text fallback of "copy my draft". */
const markdownFails = vi.hoisted(() => ({ on: false }));
vi.mock('@/features/wiki/editor/markdown/wiki-markdown', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/features/wiki/editor/markdown/wiki-markdown')>();
  return {
    ...actual,
    docToMarkdown: (doc: JSONContent) => {
      if (markdownFails.on) {
        throw new Error('conversion failed');
      }
      return actual.docToMarkdown(doc);
    },
  };
});

/**
 * The editor's Markdown view (card W13, AC-374, ADR-013 §3.10a): the toggle, the history boundary of a switch, the
 * flattening warning before content GFM cannot hold is flattened, a `javascript:` link typed in Markdown that is dropped
 * and never saved, a save from the Markdown view through the normal save path (version, 409, size), and "copy my
 * draft" as Markdown with a plain-text fallback. The converter itself is unit-tested in
 * tests/features/wiki/editor/markdown/.
 */
const BASE = `/workspaces/${TEAM_WORKSPACE_ID}/wiki`;
const DESIGN = wikiPage({ id: wikiPageId(1), title: '설계', version: 3 });
const TOGGLE = 'Markdown 원문';
const SOURCE = '페이지 본문 (Markdown)';
const FLATTEN_TITLE = 'Markdown 이 담지 못하는 서식이 있습니다';

function setup() {
  const workspace = teamWorkspace({ myRole: 'MEMBER' });
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspace] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  const wiki = installWiki(api, workspace.id, [DESIGN]);
  const uploads = installFakeUploads(api);
  return { api, wiki, uploads };
}

async function openEditor(): Promise<Editor> {
  renderRoute(`${BASE}/pages/${DESIGN.id}`);
  await userEvent.click(await screen.findByRole('button', { name: '편집' }));
  const textbox = await screen.findByRole('textbox', { name: '페이지 본문' });
  return (textbox as HTMLElement & { editor: Editor }).editor;
}

function load(editor: Editor, html: string): void {
  act(() => {
    editor.commands.setContent(html, { emitUpdate: false });
  });
}

function type(editor: Editor, text: string): void {
  act(() => {
    cursorAtEnd(editor);
    typeInto(editor, text);
  });
}

function source(): HTMLTextAreaElement {
  return screen.getByRole('textbox', { name: SOURCE });
}

function editSource(text: string): void {
  fireEvent.change(source(), { target: { value: text } });
}

function saves(api: ReturnType<typeof setup>['api']) {
  return api.callsTo('PUT', `/wiki/pages/${DESIGN.id}/content`).map((call) => call.body as { version: number; doc: JSONContent });
}

function marks(doc: JSONContent, type: string): JSONContent[] {
  const found: JSONContent[] = [];
  const walk = (node: JSONContent) => {
    node.marks?.filter((mark) => mark.type === type).forEach((mark) => found.push(mark));
    node.content?.forEach(walk);
  };
  walk(doc);
  return found;
}

const MERGED_TABLE =
  '<table><tbody><tr><th colspan="2"><p>머리 2칸</p></th></tr><tr><td><p>a</p></td><td><p>b</p></td></tr></tbody></table>';

beforeAll(() => {
  installProseMirrorDomStubs();
});

beforeEach(async () => {
  markdownFails.on = false;
  await changeLanguage('ko');
});

afterEach(() => {
  markdownFails.on = false;
});

describe('wiki editor — Markdown view (W13, AC-374)', () => {
  it('switches to a monospace Markdown field and back; the text becomes the document', async () => {
    setup();
    const editor = await openEditor();
    load(editor, '<h2>제목</h2><p><strong>굵게</strong> 보통</p>');
    const toggle = screen.getByRole('button', { name: TOGGLE });
    expect(toggle).toHaveAttribute('aria-pressed', 'false');

    await userEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-pressed', 'true');
    expect(source().value).toBe('## 제목\n\n**굵게** 보통');
    expect(source()).toHaveFocus();
    expect(source()).toHaveClass('tf-wiki-markdown-source');
    // The formatting toolbar and the rich-text editor are out of the way.
    expect(screen.queryByRole('toolbar', { name: '서식' })).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: '페이지 본문' })).not.toBeInTheDocument();

    editSource('## 제목\n\n- 하나\n  - 둘\n\n> 인용');
    await waitFor(() => expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument());
    await userEvent.click(toggle);
    expect(screen.queryByRole('textbox', { name: SOURCE })).not.toBeInTheDocument();
    expect(screen.getByRole('toolbar', { name: '서식' })).toBeInTheDocument();
    // The editor keeps an empty paragraph after a last block that is not one (TipTap's trailing node).
    expect(editor.getJSON().content?.map((node) => node.type)).toEqual(['heading', 'bulletList', 'blockquote', 'paragraph']);
  });

  it('opening and closing the view without an edit changes nothing: no undo step, still no unsaved change', async () => {
    setup();
    const editor = await openEditor();
    load(editor, '<p>그대로 <a href="https://example.com">링크</a></p><p></p><p>빈 단락 뒤</p>');
    const before = editor.getJSON();
    const depth = undoDepth(editor.state) as number;
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(editor.getJSON()).toEqual(before);
    expect(undoDepth(editor.state) as number).toBe(depth);
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();
  });

  it('a switch is one history boundary: one undo reverts the whole Markdown edit, typing after it is its own step', async () => {
    setup();
    const editor = await openEditor();
    type(editor, '서식 글');
    const richOnly = editor.getJSON();

    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    editSource('# 새 제목\n\n서식 글 더함');
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const fromMarkdown = editor.getJSON();
    expect(fromMarkdown.content?.[0]).toMatchObject({ type: 'heading', attrs: { level: 1 } });

    type(editor, '!');
    act(() => {
      editor.commands.undo();
    });
    expect(editor.getJSON()).toEqual(fromMarkdown);
    act(() => {
      editor.commands.undo();
    });
    expect(editor.getJSON()).toEqual(richOnly);
    act(() => {
      editor.commands.redo();
    });
    expect(editor.getJSON()).toEqual(fromMarkdown);
  });

  it('merged cells: the flattening warning comes first; cancel keeps everything, confirm flattens (undo restores)', async () => {
    setup();
    const editor = await openEditor();
    load(editor, MERGED_TABLE);
    const before = editor.getJSON();

    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const warning = await screen.findByRole('dialog', { name: FLATTEN_TITLE });
    expect(within(warning).getByText('병합된 셀 1개 — 나뉘고, 내용은 첫 칸에 남습니다.')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: SOURCE })).not.toBeInTheDocument();
    await userEvent.click(within(warning).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.queryByRole('textbox', { name: SOURCE })).not.toBeInTheDocument();
    expect(editor.getJSON()).toEqual(before);

    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const again = await screen.findByRole('dialog', { name: FLATTEN_TITLE });
    await userEvent.click(within(again).getByRole('button', { name: '단순하게 바꾸고 Markdown 열기' }));
    await waitFor(() => expect(source()).toHaveFocus());
    expect(source().value).toMatch(/^\| 머리 2칸 \|\s+\|$/m);

    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const flat: JSONContent = editor.getJSON();
    const cells = (flat.content?.[0]?.content ?? []).map((row) => row.content?.length);
    expect(cells).toEqual([2, 2]);
    expect(JSON.stringify(editor.getJSON())).not.toContain('"colspan":2');
    await waitFor(() => expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument());
    act(() => {
      editor.commands.undo();
    });
    expect(editor.getJSON()).toEqual(before);
  });

  it('a spreadsheet paste into an empty page opens without the flattening warning: its first row is the header (D-136)', async () => {
    setup();
    const editor = await openEditor();
    load(editor, '<p></p>');
    act(() => {
      expect(paste(editor, { text: '이름\t점수\r\n가\t90\r\n' })).toBe(true);
    });

    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const markdown = await screen.findByRole('textbox', { name: SOURCE });
    expect(screen.queryByRole('dialog', { name: FLATTEN_TITLE })).not.toBeInTheDocument();
    expect((markdown as HTMLTextAreaElement).value.trim()).toBe('| 이름  | 점수  |\n| --- | --- |\n| 가   | 90  |');
  });

  it('underline: the flattening warning comes first, and the Markdown has no underline', async () => {
    setup();
    const editor = await openEditor();
    load(editor, '<p><u>밑줄</u> 글</p>');
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const warning = await screen.findByRole('dialog', { name: FLATTEN_TITLE });
    expect(within(warning).getByText('밑줄 1곳 — 사라집니다.')).toBeInTheDocument();
    await userEvent.click(within(warning).getByRole('button', { name: '단순하게 바꾸고 Markdown 열기' }));
    expect(await screen.findByRole('textbox', { name: SOURCE })).toHaveValue('밑줄 글');
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(marks(editor.getJSON(), 'underline')).toEqual([]);
  });

  it('a javascript: link typed in Markdown is dropped with a notice and is never saved; its text stays', async () => {
    const { api } = setup();
    const editor = await openEditor();
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    editSource('[나쁜 링크](javascript:alert(1)) 와 [좋은 링크](https://example.com)');
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    const saved = saves(api)[0]!;
    expect(saved.version).toBe(3);
    expect(JSON.stringify(saved.doc)).not.toMatch(/javascript/i);
    expect(marks(saved.doc, 'link').map((mark) => mark.attrs?.['href'] as unknown)).toEqual(['https://example.com']);
    expect(JSON.stringify(saved.doc)).toContain('나쁜 링크');
    expect(screen.getByText('허용되지 않는 주소의 링크·그림 1개를 뺐습니다. 링크의 글은 남겼습니다.').closest('[role="alert"]')).not.toBeNull();
    // The editor's document is what was saved.
    expect(editor.getJSON()).toEqual(saved.doc);
  });

  it('saves from the Markdown view through the normal path: JSON first, the version, Mod+S, the 409 dialog and the size block', async () => {
    const { api, wiki } = setup();
    const editor = await openEditor();
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const preview = wikiPreviewUrl(wikiFileId(1));
    editSource(`# 제목\n\n\`\`\`JSON\n{}\n\`\`\`\n\n![그림](${preview})`);
    fireEvent.keyDown(source(), { key: 's', ctrlKey: true });
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    expect(saves(api)[0]?.version).toBe(3);
    expect(saves(api)[0]?.doc.content?.map((node): unknown[] => [node.type, (node.attrs?.['language'] ?? node.attrs?.['src'] ?? null) as unknown])).toEqual([
      ['heading', null],
      ['codeBlock', 'json'],
      ['image', preview],
      ['paragraph', null],
    ]);
    await waitFor(() => expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument());
    // Still in the Markdown view, its text as typed.
    expect(source().value).toContain('```JSON');

    wiki.bump('설계');
    editSource('# 제목\n\n둘째 판');
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    const conflict = await screen.findByRole('dialog', { name: '다른 사람이 먼저 이 페이지를 저장했습니다' });
    expect(saves(api)[1]?.version).toBe(4);
    await userEvent.click(within(conflict).getByRole('button', { name: '초안 유지' }));
    expect(source().value).toBe('# 제목\n\n둘째 판');

    const before = editor.getJSON();
    editSource('가'.repeat(400_000));
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    expect(await screen.findByText('페이지가 너무 커서 저장할 수 없습니다')).toBeInTheDocument();
    expect(saves(api)).toHaveLength(2);
    // The text alone is over 1 MiB, so it is not converted at all (W13 review R3): the document stays, the view too.
    expect(editor.getJSON()).toEqual(before);
    expect(source().value).toHaveLength(400_000);
  });

  it('a Markdown text that cannot become a document keeps the view open and says why', async () => {
    setup();
    const editor = await openEditor();
    const before = editor.getJSON();
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    editSource('<table><tr><td><blockquote><table><tr><td>안</td></tr></table></blockquote></td></tr></table>');
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(screen.getByText(/표 안에 표가 있어 문서로 바꿀 수 없습니다/).closest('[role="alert"]')).not.toBeNull();
    expect(source()).toHaveAttribute('aria-invalid', 'true');
    // The reason is the field's description, so a user who comes back to the field hears it (R5).
    expect(source()).toHaveAccessibleDescription(expect.stringContaining('표 안에 표가 있어 문서로 바꿀 수 없습니다'));
    expect(editor.getJSON()).toEqual(before);
  });

  it('a text over 1 MiB is never parsed: the size block shows after the pause, and switching back keeps the view (R3)', async () => {
    setup();
    const editor = await openEditor();
    const before = editor.getJSON();
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const parse = vi.spyOn(MarkdownManager.prototype, 'parse');
    try {
      editSource('가'.repeat(400_000));
      expect(await screen.findByText('페이지가 너무 커서 저장할 수 없습니다')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: '저장' })).toBeDisabled();
      await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
      expect(source()).toHaveAccessibleDescription(expect.stringContaining('저장 한도(1 MiB)보다 커서 문서로 바꾸지 않았습니다'));
      expect(parse).not.toHaveBeenCalled();
      expect(editor.getJSON()).toEqual(before);
    } finally {
      parse.mockRestore();
    }
  });

  it('too many HTML tags or too deep a nesting: the view stays and names the bound (R3)', async () => {
    setup();
    const editor = await openEditor();
    const before = editor.getJSON();
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    editSource('x <b>'.repeat(600));
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(screen.getByText(/HTML 태그가 500개를 넘어 문서로 바꾸지 않았습니다/).closest('[role="alert"]')).not.toBeNull();
    editSource(Array.from({ length: 40 }, (_, i) => `${'  '.repeat(i)}- 항목`).join('\n'));
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(source()).toHaveAccessibleDescription(expect.stringContaining('목록·인용·HTML 중첩이 너무 깊어 문서로 바꿀 수 없습니다(목록·인용은 32단계'));
    // It says that code counts too, and how to leave (W13 review F2).
    expect(source()).toHaveAccessibleDescription(expect.stringContaining('코드 블록 안의'));
    expect(source()).toHaveAccessibleDescription(expect.stringContaining("'Markdown 편집 취소'"));
    expect(editor.getJSON()).toEqual(before);
  });

  it('code that trips tooDeep after the flattening warning: "Markdown 편집 취소" leaves without committing — the same document, undo and saved state (F2)', async () => {
    const { api } = setup();
    const editor = await openEditor();
    // A merged cell (the warning) and a code block in a quote whose lines look like a quote 40 deep: in a quote its fence
    // is not at the line start, so the check before parsing measures those lines.
    const deepCode = `${'&gt; '.repeat(40)}x`;
    load(editor, `${MERGED_TABLE}<blockquote><pre><code>${deepCode}</code></pre></blockquote>`);
    const before = editor.getJSON();
    const depth = undoDepth(editor.state) as number;
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const warning = await screen.findByRole('dialog', { name: FLATTEN_TITLE });
    await userEvent.click(within(warning).getByRole('button', { name: '단순하게 바꾸고 Markdown 열기' }));
    await waitFor(() => expect(source()).toHaveFocus());
    // The flattened text must be committed to go back — and it cannot be.
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(source()).toHaveAccessibleDescription(expect.stringContaining('코드 블록 안의'));
    expect(screen.getByRole('textbox', { name: SOURCE })).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Markdown 편집 취소' }));
    expect(screen.queryByRole('textbox', { name: SOURCE })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: TOGGLE })).toHaveAttribute('aria-pressed', 'false');
    await waitFor(() => expect(screen.getByRole('textbox', { name: '페이지 본문' })).toHaveFocus());
    expect(editor.getJSON()).toEqual(before);
    expect(JSON.stringify(editor.getJSON())).toContain('"colspan":2');
    expect(undoDepth(editor.state) as number).toBe(depth);
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();
    expect(saves(api)).toHaveLength(0);
  });

  it('"Markdown 편집 취소" drops what was typed in the view; an unsaved rich-text edit stays unsaved, undo goes on from it (F2)', async () => {
    setup();
    const editor = await openEditor();
    type(editor, '서식 글');
    await waitFor(() => expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument());
    const before = editor.getJSON();
    const depth = undoDepth(editor.state) as number;

    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    editSource('# 버릴 제목\n\n버릴 글');
    await userEvent.click(screen.getByRole('button', { name: 'Markdown 편집 취소' }));

    expect(editor.getJSON()).toEqual(before);
    expect(undoDepth(editor.state) as number).toBe(depth);
    expect(screen.getByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument();
    act(() => {
      editor.commands.undo();
    });
    expect(editor.getText()).not.toContain('서식 글');
    // Opening the view again starts from the document, not from the dropped text.
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(source().value).not.toContain('버릴');
  });

  it('while files upload the toggle is aria-disabled but focusable, and its description says why (R5)', async () => {
    const { uploads } = setup();
    await openEditor();
    const toggle = screen.getByRole('button', { name: TOGGLE });
    expect(toggle).toHaveAccessibleDescription('서식 편집기와 이 페이지의 Markdown 원문 사이를 오갑니다.');
    expect(toggle).not.toHaveAttribute('aria-disabled');

    uploads.hold();
    fireEvent.change(screen.getByLabelText('페이지에 올릴 파일 선택'), {
      target: { files: [new File([new Uint8Array([0x25, 0x50, 0x44, 0x46])], '문서.pdf', { type: 'application/pdf' })] },
    });
    await waitFor(() => expect(toggle).toHaveAttribute('aria-disabled', 'true'));
    expect(toggle).not.toBeDisabled();
    expect(toggle).toHaveAccessibleDescription('파일 올리기가 끝나면 Markdown 으로 바꿀 수 있습니다.');
    act(() => toggle.focus());
    expect(toggle).toHaveFocus();
    fireEvent.click(toggle);
    expect(screen.queryByRole('textbox', { name: SOURCE })).not.toBeInTheDocument();

    await act(() => uploads.release());
    await waitFor(() => expect(toggle).not.toHaveAttribute('aria-disabled'));
    expect(toggle).toHaveAccessibleDescription('서식 편집기와 이 페이지의 Markdown 원문 사이를 오갑니다.');
  });

  it('a document that cannot be written as Markdown keeps the rich-text editor and says so (R6)', async () => {
    setup();
    const editor = await openEditor();
    load(editor, '<p>글</p>');
    markdownFails.on = true;
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    expect(await screen.findByText('이 문서를 Markdown 으로 바꾸지 못했습니다. 서식 편집기에서 계속 편집할 수 있습니다.')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: SOURCE })).not.toBeInTheDocument();
    expect(screen.getByRole('toolbar', { name: '서식' })).toBeInTheDocument();
  });

  it('a hard break inside a heading: the flattening warning names it (R2b)', async () => {
    setup();
    const editor = await openEditor();
    load(editor, '<h2>위<br>아래</h2><p>끝</p>');
    await userEvent.click(screen.getByRole('button', { name: TOGGLE }));
    const warning = await screen.findByRole('dialog', { name: FLATTEN_TITLE });
    expect(within(warning).getByText('제목 안의 줄바꿈 1개 — 빈칸이 됩니다(Markdown 제목은 한 줄입니다).')).toBeInTheDocument();
    await userEvent.click(within(warning).getByRole('button', { name: '단순하게 바꾸고 Markdown 열기' }));
    expect(await screen.findByRole('textbox', { name: SOURCE })).toHaveValue('## 위 아래\n\n끝');
  });
});

describe('wiki editor — copy my draft as Markdown (W13, follow-up of W10)', () => {
  it('the 404 notice copies the rich-text draft as Markdown', async () => {
    const { wiki } = setup();
    const user = userEvent.setup();
    const editor = await openEditor();
    load(editor, '<h1>제목</h1><p><strong>굵게</strong> 와 <a href="https://example.com">링크</a></p><ul><li><p>항목</p></li></ul>');
    wiki.pages.splice(0, wiki.pages.length);
    await user.click(screen.getByRole('button', { name: '저장' }));
    const notice = await screen.findByText('이 페이지는 더 이상 저장할 수 없습니다');
    await user.click(within(notice.closest('[role="alert"]') as HTMLElement).getByRole('button', { name: '내 초안 복사' }));
    expect(await navigator.clipboard.readText()).toBe('# 제목\n\n**굵게** 와 [링크](https://example.com)\n\n- 항목');
    expect(await screen.findByText('초안을 Markdown 으로 클립보드에 복사했습니다.')).toBeInTheDocument();
  });

  it('in the Markdown view the conflict dialog copies the text as it stands', async () => {
    const { wiki } = setup();
    const user = userEvent.setup();
    await openEditor();
    await user.click(screen.getByRole('button', { name: TOGGLE }));
    editSource('내 **Markdown** 초안');
    wiki.bump('설계');
    await user.click(screen.getByRole('button', { name: '저장' }));
    const conflict = await screen.findByRole('dialog', { name: '다른 사람이 먼저 이 페이지를 저장했습니다' });
    await user.click(within(conflict).getByRole('button', { name: '내 초안 복사' }));
    expect(await navigator.clipboard.readText()).toBe('내 **Markdown** 초안');
  });

  it('falls back to plain text when the Markdown conversion fails', async () => {
    const { wiki } = setup();
    const user = userEvent.setup();
    const editor = await openEditor();
    load(editor, '<h1>제목</h1><p><strong>굵게</strong></p>');
    markdownFails.on = true;
    wiki.pages.splice(0, wiki.pages.length);
    await user.click(screen.getByRole('button', { name: '저장' }));
    const notice = await screen.findByText('이 페이지는 더 이상 저장할 수 없습니다');
    await user.click(within(notice.closest('[role="alert"]') as HTMLElement).getByRole('button', { name: '내 초안 복사' }));
    expect(await navigator.clipboard.readText()).toBe('제목\n\n굵게');
    expect(await screen.findByText('초안을 텍스트로 클립보드에 복사했습니다.')).toBeInTheDocument();
  });
});
