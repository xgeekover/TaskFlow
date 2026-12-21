import type { Editor, JSONContent } from '@tiptap/core';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installFakeUploads } from '../../support/fake-upload';
import { attachmentLimits, MIB, PERSONAL_WORKSPACE, TEAM_WORKSPACE_ID, teamWorkspace } from '../../support/fixtures';
import {
  installWiki,
  ME,
  OTHER,
  wikiDownloadUrl,
  wikiFile,
  wikiFileId,
  wikiPage,
  wikiPageId,
  wikiPreviewUrl,
} from '../../support/fake-wiki';
import { installProseMirrorDomStubs } from '../../support/prosemirror-dom';
import { drop, paste, tsv } from '../../support/wiki-paste';
import { renderRoute } from '../../test-utils';

/**
 * The wiki page's files (card W12, AC-373 — FR-361, FR-362): files dropped into the editor go in where they were
 * dropped, the toolbar's "Upload files" and pasted files at the cursor — a raster image as an image (preview `src`,
 * `alt` = the name), anything else as a download link; a refused upload (415, 413, 422, 404) says why and inserts
 * nothing; the placeholder is a decoration, never in the document; at most 10 files per action. The page's file panel
 * lists the files with download links, and offers "Delete" to the uploader and ADMIN/OWNER only — with a dead-link
 * warning that counts the places of the page pointing to the file. An image whose preview fails shows its alt text. A
 * paste without files is still W11's.
 */
type WorkspaceRole = components['schemas']['WorkspaceRole'];

const BASE = `/workspaces/${TEAM_WORKSPACE_ID}/wiki`;
const DESIGN = wikiPage({ id: wikiPageId(1), title: '설계', version: 3 });
const LINK_ATTRS = { target: '_blank', rel: 'noopener noreferrer nofollow', class: null };
/** One paragraph "앞뒤": position 2 is between the two characters. */
const BETWEEN: JSONContent = { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: '앞뒤' }] }] };

interface Setup {
  role?: WorkspaceRole;
  files?: Parameters<typeof wikiFile>[0][];
  /** The workspace's effective attachment limits (D-148); the server defaults when left out, `'unreadable'` for a 500. */
  limits?: Parameters<typeof attachmentLimits>[0] | 'unreadable';
}

function setup({ role = 'MEMBER', files = [], limits }: Setup = {}) {
  const workspace = teamWorkspace({ myRole: role });
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, workspace] });
  api.on('GET', '/workspaces/:workspaceId', json(workspace));
  if (limits) {
    api.on(
      'GET',
      '/workspaces/:workspaceId/attachment-limits',
      limits === 'unreadable' ? problem(500, 'INTERNAL_ERROR') : json(attachmentLimits(limits)),
    );
  }
  const wiki = installWiki(api, workspace.id, [DESIGN], { role, files: files.map((file) => wikiFile(file)) });
  wiki.docs.set(DESIGN.id, BETWEEN);
  const uploads = installFakeUploads(api);
  return { api, wiki, uploads };
}

async function openEditor(): Promise<Editor> {
  renderRoute(`${BASE}/pages/${DESIGN.id}`);
  await userEvent.click(await screen.findByRole('button', { name: '편집' }));
  const textbox = await screen.findByRole('textbox', { name: '페이지 본문' });
  // TipTap keeps its editor on the editable element (`view.dom.editor`) — jsdom cannot type into contenteditable.
  return (textbox as HTMLElement & { editor: Editor }).editor;
}

function png(name = '그림.png'): File {
  return new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], name, { type: 'image/png' });
}

function pdf(name = '문서.pdf'): File {
  return new File([new Uint8Array([0x25, 0x50, 0x44, 0x46])], name, { type: 'application/pdf' });
}

function panel(): HTMLElement {
  return screen.getByRole('region', { name: '파일' });
}

function uploadPosts(api: ReturnType<typeof setup>['api']) {
  return api.callsTo('POST', `/wiki/pages/${DESIGN.id}/files`);
}

function saves(api: ReturnType<typeof setup>['api']) {
  return api.callsTo('PUT', `/wiki/pages/${DESIGN.id}/content`).map((call) => call.body as { version: number; doc: JSONContent });
}

function placeholder(editor: Editor): HTMLElement | null {
  return editor.view.dom.querySelector('[data-wiki-upload-placeholder]');
}

function linked(name: string, id: number): JSONContent {
  return { type: 'text', marks: [{ type: 'link', attrs: { href: wikiDownloadUrl(wikiFileId(id)), ...LINK_ATTRS } }], text: name };
}

/** Whether a `beforeunload` now would ask before the tab closes. */
function unloadAsks(): boolean {
  const unload = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(unload);
  return unload.defaultPrevented;
}

/** A drag event of `type` on `target` carrying `files` (jsdom has no DataTransfer); returns whether it was prevented. */
function dragEvent(target: Element, type: 'dragover' | 'drop', files: File[], types = files.length > 0 ? ['Files'] : []): boolean {
  const event = new Event(type, { bubbles: true, cancelable: true });
  Object.defineProperty(event, 'dataTransfer', { value: { files, types, getData: () => '', items: [] } });
  Object.assign(event, { clientX: 1, clientY: 1 });
  target.dispatchEvent(event);
  return event.defaultPrevented;
}

/** Waits until every upload of the page was answered and the editor has no placeholder left. */
async function uploadsDone(editor: Editor, uploads: ReturnType<typeof setup>['uploads'], count: number) {
  await waitFor(() => expect(uploads.requests.filter((request) => request.settled)).toHaveLength(count), { timeout: 5000 });
  await waitFor(() => expect(placeholder(editor)).toBeNull());
}

beforeAll(() => {
  installProseMirrorDomStubs();
});

beforeEach(async () => {
  await changeLanguage('ko');
});

describe('wiki editor uploads (W12, AC-373)', () => {
  it('a PNG and a PDF dropped into the text land at the drop position: an image (preview src, alt = name), then a link (download href)', async () => {
    const { api, uploads } = setup();
    const editor = await openEditor();

    expect(drop(editor, { files: [png(), pdf()] }, 2)).toBe(true);

    await waitFor(() => expect(uploads.requests.filter((request) => request.settled)).toHaveLength(2));
    // One after another, in the order they were dropped; the token in the header (multipart rule, D-012a).
    expect(uploads.requests.map((request) => request.file?.name)).toEqual(['그림.png', '문서.pdf']);
    expect(uploads.requests.every((request) => request.headers.get('X-XSRF-TOKEN'))).toBe(true);
    expect(uploadPosts(api)).toHaveLength(2);
    const [image, link] = [wikiFileId(101), wikiFileId(102)];
    await waitFor(() =>
      expect(editor.getJSON()).toEqual({
        type: 'doc',
        content: [
          { type: 'paragraph', content: [{ type: 'text', text: '앞' }] },
          { type: 'image', attrs: { src: wikiPreviewUrl(image), alt: '그림.png', title: null, width: null, height: null } },
          {
            type: 'paragraph',
            content: [
              { type: 'text', marks: [{ type: 'link', attrs: { href: wikiDownloadUrl(link), ...LINK_ATTRS } }], text: '문서.pdf' },
              { type: 'text', text: ' 뒤' },
            ],
          },
        ],
      }),
    );
    // The placeholder is gone, and the file panel shows both files (it reloads after an upload).
    expect(editor.view.dom.querySelector('[data-wiki-upload-placeholder]')).toBeNull();
    // The polite status line says that they went in (W12 review R7), not just that they were going up.
    const done = await screen.findByText('파일 2개를 본문에 넣었습니다.');
    expect(done.closest('[aria-live="polite"]')).not.toBeNull();
    const list = await within(panel()).findByRole('list', { name: '이 페이지의 파일' });
    await waitFor(() => expect(within(list).getAllByRole('listitem')).toHaveLength(2));
    expect(within(list).getByRole('link', { name: '그림.png' })).toHaveAttribute('href', wikiDownloadUrl(image));
  });

  it('a link dropped right after a word is kept apart from it by a space', async () => {
    setup();
    const editor = await openEditor();
    drop(editor, { files: [pdf()] }, 2);
    await waitFor(() =>
      expect(editor.getJSON().content?.[0]?.content).toEqual([
        { type: 'text', text: '앞 ' },
        { type: 'text', marks: [{ type: 'link', attrs: { href: wikiDownloadUrl(wikiFileId(101)), ...LINK_ATTRS } }], text: '문서.pdf' },
        { type: 'text', text: ' 뒤' },
      ]),
    );
  });

  it('the placeholder shows while the file goes up and is never part of the document (getJSON)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    const before = editor.getJSON();
    uploads.hold();

    drop(editor, { files: [pdf()] }, 3);

    const placeholder = await waitFor(() => {
      const found = editor.view.dom.querySelector('[data-wiki-upload-placeholder]');
      expect(found).not.toBeNull();
      return found as HTMLElement;
    });
    await waitFor(() => expect(placeholder).toHaveTextContent(/문서\.pdf/));
    expect(screen.getByText('파일 올리는 중 (1/1): 문서.pdf')).toBeInTheDocument();
    expect(editor.getJSON()).toEqual(before);
    expect(JSON.stringify(editor.getJSON())).not.toContain('placeholder');
    // Nothing to save yet: a placeholder is not an edit.
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();

    await act(() => uploads.release());
    await waitFor(() => expect(editor.view.dom.querySelector('[data-wiki-upload-placeholder]')).toBeNull());
    expect(editor.getJSON()).not.toEqual(before);
  });

  it('the toolbar button inserts what was picked at the cursor', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.commands.setTextSelection(2);
    });
    const button = screen.getByRole('button', { name: '파일 올리기' });
    expect(within(screen.getByRole('toolbar', { name: '서식' })).getByRole('button', { name: '파일 올리기' })).toBe(button);
    await userEvent.click(button);

    await userEvent.upload(screen.getByLabelText('페이지에 올릴 파일 선택'), [png('사진.png')]);

    await waitFor(() => expect(uploads.requests.filter((request) => request.settled)).toHaveLength(1));
    await waitFor(() =>
      expect(editor.getJSON().content).toEqual([
        { type: 'paragraph', content: [{ type: 'text', text: '앞' }] },
        { type: 'image', attrs: { src: wikiPreviewUrl(wikiFileId(101)), alt: '사진.png', title: null, width: null, height: null } },
        { type: 'paragraph', content: [{ type: 'text', text: '뒤' }] },
      ]),
    );
  });

  it('the image alt is the file name cut at 500 code points', async () => {
    setup();
    const editor = await openEditor();
    const long = `${'🖼'.repeat(600)}.png`;
    drop(editor, { files: [png(long)] }, 1);
    await waitFor(() => expect(editor.getJSON().content?.some((node) => node.type === 'image')).toBe(true));
    const image = editor.getJSON().content?.find((node) => node.type === 'image');
    expect([...(image?.attrs?.['alt'] as string)]).toHaveLength(500);
  });

  it.each([
    [
      '415 type',
      problem(415, 'FILE_TYPE_NOT_ALLOWED'),
      "'문서.pdf' 파일을 올리지 못했습니다. 허용되지 않는 파일 형식입니다. 이미지(PNG·JPEG·GIF·WebP)·PDF·텍스트(TXT·CSV)·Office 문서(DOCX·XLSX·PPTX)·ZIP 파일만 올릴 수 있고, 파일 이름의 확장자가 실제 형식과 맞아야 합니다.",
    ],
    [
      '413 size',
      new Response(null, { status: 413 }),
      // The workspace's effective limit, read again after the answer (the fake's default — the server's 20 MiB).
      "'문서.pdf' 파일을 올리지 못했습니다. 파일 하나는 최대 20 MB까지 올릴 수 있습니다.",
    ],
    [
      '422 per-page limit or workspace storage',
      problem(422, 'LIMIT_EXCEEDED'),
      "'문서.pdf' 파일을 올리지 못했습니다. 페이지 하나에는 파일을 최대 100개까지 올릴 수 있고, 워크스페이스 하나의 첨부 저장 용량(업무 첨부와 함께 셉니다)에도 한도가 있습니다. 둘 중 하나에 이르렀습니다.",
    ],
    [
      '404 page in the trash',
      problem(404, 'RESOURCE_NOT_FOUND'),
      "'문서.pdf' 파일을 올리지 못했습니다. 페이지가 휴지통으로 옮겨졌거나 더는 볼 수 없습니다.",
    ],
  ])('a refused upload (%s) shows the matching text and inserts nothing', async (_name, answer, text) => {
    const { wiki, uploads } = setup();
    wiki.refuseUpload.set('문서.pdf', answer);
    const editor = await openEditor();
    const before = editor.getJSON();

    drop(editor, { files: [pdf()] }, 2);

    const alert = await screen.findByText(text);
    expect(alert.closest('[role="alert"]')).not.toBeNull();
    await waitFor(() => expect(editor.view.dom.querySelector('[data-wiki-upload-placeholder]')).toBeNull());
    expect(uploads.requests).toHaveLength(1);
    expect(editor.getJSON()).toEqual(before);
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();

    // The notice stays until dismissed.
    await userEvent.click(screen.getByRole('button', { name: '안내 닫기: 문서.pdf' }));
    expect(screen.queryByText(text)).not.toBeInTheDocument();
  });

  it('a refused file among others inserts nothing of its own; the others still go in, in order', async () => {
    const { wiki } = setup();
    wiki.refuseUpload.set('나쁜.pdf', problem(415, 'FILE_TYPE_NOT_ALLOWED'));
    const editor = await openEditor();
    drop(editor, { files: [pdf('첫째.pdf'), pdf('나쁜.pdf'), pdf('셋째.pdf')] }, 3);
    await screen.findByText(/'나쁜\.pdf' 파일을 올리지 못했습니다/);
    await waitFor(() => expect(editor.view.dom.querySelector('[data-wiki-upload-placeholder]')).toBeNull());
    const texts = (editor.getJSON() as JSONContent).content?.[0]?.content?.map((node) => node.text);
    expect(texts).toEqual(['앞뒤 ', '첫째.pdf', ' ', '셋째.pdf']);
  });

  describe('the workspace\'s effective limits are checked before sending (D-149, AC5)', () => {
    function sizedPdf(name: string, size: number): File {
      const file = pdf(name);
      Object.defineProperty(file, 'size', { value: size });
      return file;
    }

    it('a file over the effective per-file limit is refused before any POST, one of exactly that size is sent', async () => {
      const { api, uploads } = setup({ limits: { maxFileSizeBytes: 2 * MIB } });
      const editor = await openEditor();

      drop(editor, { files: [sizedPdf('큰.pdf', 2 * MIB + 1)] }, 2);
      const alert = await screen.findByText("'큰.pdf' 파일을 올리지 못했습니다. 파일 하나는 최대 2 MB까지 올릴 수 있습니다.");
      expect(alert.closest('[role="alert"]')).not.toBeNull();
      await waitFor(() => expect(placeholder(editor)).toBeNull());
      expect(uploads.requests).toHaveLength(0);
      expect(uploadPosts(api)).toHaveLength(0);

      drop(editor, { files: [sizedPdf('딱.pdf', 2 * MIB)] }, 2);
      await uploadsDone(editor, uploads, 1);
      expect(uploadPosts(api)).toHaveLength(1);
      expect(uploads.requests.map((request) => request.file?.name)).toEqual(['딱.pdf']);
    });

    it('reads the workspace limits (never a project\'s) once per action and refuses what the quota has no room for', async () => {
      const { api, uploads } = setup({ limits: { quotaBytes: 10 * MIB, usedBytes: 7 * MIB } });
      const editor = await openEditor();
      const reads = api.callsTo('GET', `/workspaces/${TEAM_WORKSPACE_ID}/attachment-limits`).length;

      drop(editor, { files: [sizedPdf('첫째.pdf', 2 * MIB), sizedPdf('둘째.pdf', 2 * MIB)] }, 2);

      await screen.findByText(
        "'둘째.pdf' 파일을 올리지 못했습니다. 워크스페이스의 첨부 저장 용량이 모자랍니다. 남은 용량은 1 MB입니다.",
      );
      await uploadsDone(editor, uploads, 1);
      expect(uploads.requests.map((request) => request.file?.name)).toEqual(['첫째.pdf']);
      // One read for the action's check (not one per file), and one after the upload settled for the hint (A-R3).
      expect(api.callsTo('GET', `/workspaces/${TEAM_WORKSPACE_ID}/attachment-limits`)).toHaveLength(reads + 2);
      expect(api.callsTo('GET', '/projects/:projectId/attachment-limits')).toHaveLength(0);
    });

    it('sends the files when the limits cannot be read: the server decides', async () => {
      const { api, uploads } = setup({ limits: 'unreadable' });
      const editor = await openEditor();

      drop(editor, { files: [sizedPdf('큰.pdf', 50 * MIB)] }, 2);

      await uploadsDone(editor, uploads, 1);
      expect(uploadPosts(api)).toHaveLength(1);
    });

    it('shows the effective per-file limit and the storage left as a hint near the upload control', async () => {
      setup({ limits: { maxFileSizeBytes: 2 * MIB, quotaBytes: 100 * MIB, usedBytes: 40 * MIB } });
      await openEditor();

      expect(
        await screen.findByText(
          '파일 하나는 최대 2 MB까지 올릴 수 있고, 이 워크스페이스에 남은 첨부 저장 용량(업무 첨부와 함께 셉니다)은 60 MB입니다.',
        ),
      ).toBeInTheDocument();
    });

    it('reads the storage left again once an upload is done, so the hint shows what is left now', async () => {
      const { api, uploads } = setup({ limits: { quotaBytes: 100 * MIB, usedBytes: 40 * MIB } });
      const editor = await openEditor();
      await screen.findByText(/남은 첨부 저장 용량\(업무 첨부와 함께 셉니다\)은 60 MB입니다/);
      uploads.hold();

      drop(editor, { files: [sizedPdf('둘.pdf', 2 * MIB)] }, 2);
      await waitFor(() => expect(uploads.requests).toHaveLength(1));
      // The server stores it: 2 MB more used. The action's own read came before, so the hint still says 60 MB.
      api.on('GET', '/workspaces/:workspaceId/attachment-limits', json(attachmentLimits({ quotaBytes: 100 * MIB, usedBytes: 42 * MIB })));
      expect(screen.getByText(/남은 첨부 저장 용량\(업무 첨부와 함께 셉니다\)은 60 MB입니다/)).toBeInTheDocument();
      await uploads.release();
      await uploadsDone(editor, uploads, 1);

      expect(await screen.findByText(/남은 첨부 저장 용량\(업무 첨부와 함께 셉니다\)은 58 MB입니다/)).toBeInTheDocument();
    });
  });

  it('uploads at most 10 files per action and says the rest were not uploaded', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    const files = Array.from({ length: 12 }, (_value, index) => pdf(`파일${index + 1}.pdf`));

    drop(editor, { files }, 3);

    await screen.findByText('한 번에 최대 10개까지 올릴 수 있어서 나머지 2개는 올리지 않았습니다.');
    await waitFor(() => expect(uploads.requests.filter((request) => request.settled)).toHaveLength(10), { timeout: 5000 });
    await waitFor(() => expect(editor.view.dom.querySelector('[data-wiki-upload-placeholder]')).toBeNull());
    expect(uploads.requests.map((request) => request.file?.name)).toEqual(files.slice(0, 10).map((file) => file.name));
    const links = editor.getJSON().content?.[0]?.content?.filter((node) => node.marks?.length);
    expect(links?.map((node: JSONContent) => node.text)).toEqual(files.slice(0, 10).map((file) => file.name));
  });

  it('pasted files go in at the cursor', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.commands.setTextSelection(1);
    });
    expect(paste(editor, { files: [pdf()] })).toBe(true);
    await waitFor(() => expect(uploads.requests.filter((request) => request.settled)).toHaveLength(1));
    await waitFor(() =>
      expect(editor.getJSON().content?.[0]?.content?.[0]).toEqual({
        type: 'text',
        marks: [{ type: 'link', attrs: { href: wikiDownloadUrl(wikiFileId(101)), ...LINK_ATTRS } }],
        text: '문서.pdf',
      }),
    );
  });

  it('a paste without files is still the table paste of W11 — and Excel HTML with a picture of the cells too', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.commands.setContent('<p></p>', { emitUpdate: false });
    });

    expect(paste(editor, { text: tsv(2, 2) })).toBe(true);
    expect(editor.getJSON().content?.[0]).toMatchObject({ type: 'table' });

    act(() => {
      editor.commands.setContent('<p></p>', { emitUpdate: false });
    });
    // Excel puts a picture of the copied range beside its HTML: the HTML is what was meant, no upload.
    paste(editor, { html: '<table><tr><td>x</td><td>y</td></tr></table>', text: 'x\ty\n', files: [png('image.png')] });
    expect(editor.getJSON().content?.[0]).toMatchObject({ type: 'table' });
    expect(uploads.requests).toHaveLength(0);
  });

  it('a drop without files is left to ProseMirror (W11 handlers still see it)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    drop(editor, { html: '<p>끌어온 글</p>', text: '끌어온 글' }, 1);
    expect(editor.getText()).toContain('끌어온 글');
    expect(uploads.requests).toHaveLength(0);
  });
});

describe('while files go up (W12 review R1–R6, R9)', () => {
  it('text typed at the placeholder goes before it: the file lands after what was typed (R1)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);

    act(() => {
      editor.view.dispatch(editor.state.tr.insertText('XY', 2));
    });
    expect(placeholder(editor)).not.toBeNull();

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 1);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', text: '앞XY ' }, linked('문서.pdf', 101), { type: 'text', text: ' 뒤' }]);
  });

  it('a forward Delete right after the placeholder keeps it: the file still goes in there (R1)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);

    // Delete with the cursor at the placeholder: the character after it ("뒤") goes.
    act(() => {
      editor.view.dispatch(editor.state.tr.delete(2, 3));
    });
    expect(placeholder(editor)).not.toBeNull();

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 1);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', text: '앞 ' }, linked('문서.pdf', 101)]);
    expect(screen.queryByText(/본문에 넣지 못했습니다/)).not.toBeInTheDocument();
  });

  it('typing over a selection that starts at the placeholder (a paste keeps the selection) keeps it too (R1)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.commands.setTextSelection({ from: 2, to: 3 });
    });
    uploads.hold();
    paste(editor, { files: [pdf()] });

    act(() => {
      editor.view.dispatch(editor.state.tr.insertText('Z')); // replaces the selected "뒤"
    });
    expect(placeholder(editor)).not.toBeNull();

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 1);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', text: '앞 ' }, linked('문서.pdf', 101), { type: 'text', text: ' Z' }]);
  });

  it('only "load the latest" loses the place: the stored file is not inserted, and the editor says so (R11)', async () => {
    const { wiki, uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.view.dispatch(editor.state.tr.insertText('내 초안 ', 1));
    });
    const latest: JSONContent = { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: '새 판' }] }] };
    wiki.docs.set(DESIGN.id, latest);
    wiki.bump('설계');
    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    const conflict = await screen.findByRole('dialog', { name: '다른 사람이 먼저 이 페이지를 저장했습니다' });
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);
    await waitFor(() => expect(uploads.requests).toHaveLength(1));

    await userEvent.click(within(conflict).getByRole('button', { name: '최신 불러오기' }));
    const confirm = await screen.findByRole('dialog', { name: '최신 판을 불러올까요?' });
    await userEvent.click(within(confirm).getByRole('button', { name: '최신 불러오기' }));
    await waitFor(() => expect(editor.getJSON()).toEqual(latest));
    expect(placeholder(editor)).toBeNull();

    await act(() => uploads.release());
    expect(await screen.findByText("'문서.pdf' 파일은 올렸지만 본문에 넣지 못했습니다. 아래 파일 목록에 있습니다.")).toBeInTheDocument();
    expect(editor.getJSON()).toEqual(latest);
    expect(screen.queryByText(/올리지 못했습니다/)).not.toBeInTheDocument();
    const list = await within(panel()).findByRole('list', { name: '이 페이지의 파일' });
    expect(await within(list).findByRole('link', { name: '문서.pdf' })).toBeInTheDocument();
  });

  it('Ctrl+A then Delete while a file goes up keeps the place: the file goes into what is left (R11)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);

    act(() => {
      editor.commands.selectAll();
    });
    fireEvent.keyDown(editor.view.dom, { key: 'Delete' });
    expect(editor.getText()).toBe('');
    expect(placeholder(editor)).not.toBeNull();

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 1);
    expect(editor.getJSON()).toEqual({ type: 'doc', content: [{ type: 'paragraph', content: [linked('문서.pdf', 101)] }] });
    expect(screen.queryByText(/본문에 넣지 못했습니다/)).not.toBeInTheDocument();
  });

  it('Ctrl+A then a paste over everything while a file goes up keeps the place too (R11)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);

    act(() => {
      editor.commands.selectAll();
    });
    paste(editor, { text: '붙인 글' });
    expect(editor.getText()).toBe('붙인 글');

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 1);
    expect(editor.getText()).toContain('문서.pdf');
    expect(screen.queryByText(/본문에 넣지 못했습니다/)).not.toBeInTheDocument();
  });

  it('two pastes at the end of a paragraph while the first goes up land in their order: A before B (R12)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.commands.setTextSelection(3);
    });
    uploads.hold();
    paste(editor, { files: [png('가.png')] });
    paste(editor, { files: [png('나.png')] });

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 2);
    const image = (id: number, alt: string): JSONContent => ({
      type: 'image',
      attrs: { src: wikiPreviewUrl(wikiFileId(id)), alt, title: null, width: null, height: null },
    });
    // Each image goes after what is there; TipTap's trailing paragraph follows the last block that is not one.
    expect(editor.getJSON().content).toEqual([
      { type: 'paragraph', content: [{ type: 'text', text: '앞뒤' }] },
      image(101, '가.png'),
      { type: 'paragraph' },
      image(102, '나.png'),
      { type: 'paragraph' },
    ]);
  });

  it('two links into a code block, one action after the other, keep their order too (R12)', async () => {
    const { wiki, uploads } = setup();
    const code: JSONContent = { type: 'codeBlock', attrs: { language: null }, content: [{ type: 'text', text: 'let a' }] };
    wiki.docs.set(DESIGN.id, { type: 'doc', content: [code] });
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf('가.pdf')] }, 3);
    drop(editor, { files: [pdf('나.pdf')] }, 3);

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 2);
    expect(editor.getJSON().content).toEqual([
      code,
      { type: 'paragraph', content: [linked('가.pdf', 101), { type: 'text', text: ' ' }, linked('나.pdf', 102)] },
      { type: 'paragraph' }, // TipTap's trailing paragraph after the code block, there from the start
    ]);
  });

  it('an insert that fails after the upload says "not inserted", not "could not be uploaded" — and the next upload still runs (R6)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);
    const dispatch = editor.view.dispatch.bind(editor.view);
    let broken = true;
    const spy = vi.spyOn(editor.view, 'dispatch').mockImplementation((transaction) => {
      if (broken) {
        throw new Error('dispatch failed');
      }
      dispatch(transaction);
    });

    try {
      await act(() => uploads.release());
      expect(await screen.findByText("'문서.pdf' 파일은 올렸지만 본문에 넣지 못했습니다. 아래 파일 목록에 있습니다.")).toBeInTheDocument();
      expect(screen.queryByText(/올리지 못했습니다/)).not.toBeInTheDocument();
      broken = false;

      // Even the placeholder's removal failed above — the queue did not stay rejected: the next action runs.
      drop(editor, { files: [pdf('다음.pdf')] }, 1);
      await waitFor(() => expect(uploads.requests.filter((request) => request.settled)).toHaveLength(2));
      await waitFor(() => expect(editor.getJSON().content?.[0]?.content?.[0]).toEqual(linked('다음.pdf', 102)));
    } finally {
      spy.mockRestore();
    }
  });

  it('a save while a file goes up, then the file arrives: the page is unsaved again', async () => {
    const { api, uploads } = setup();
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);

    await userEvent.click(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(saves(api)).toHaveLength(1));
    expect(JSON.stringify(saves(api)[0]?.doc)).not.toContain('문서.pdf');
    await screen.findByText('페이지를 저장했습니다.');
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();
    // Saved, but the upload still runs: closing the tab still asks.
    expect(unloadAsks()).toBe(true);

    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 1);
    expect(await screen.findByText(/저장하지 않은 변경이 있습니다/)).toBeInTheDocument();
    expect(editor.getText()).toContain('문서.pdf');
    expect(unloadAsks()).toBe(true);
  });

  it('Close while a file goes up asks first; leaving cancels the upload — nothing inserted, nothing saved, no error (R2)', async () => {
    const { api, wiki, uploads } = setup();
    const editor = await openEditor();
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);
    await waitFor(() => expect(uploads.requests).toHaveLength(1));
    expect(screen.getByText('저장하지 않은 변경이 없습니다.')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: '편집 닫기' }));
    const dialog = await screen.findByRole('dialog', { name: '올리기를 취소하고 나갈까요?' });
    expect(within(dialog).getByText(/아직 올리는 중인 파일이 있습니다/)).toBeInTheDocument();
    expect(within(dialog).queryByText(/변경을 저장하지 않았고/)).not.toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: '올리기 취소하고 나가기' }));

    await screen.findByRole('document', { name: "'설계' 본문" });
    expect(screen.queryByRole('textbox', { name: '페이지 본문' })).not.toBeInTheDocument();
    expect(uploads.requests[0]?.aborted).toBe(true);
    await act(() => uploads.release());
    expect(uploads.requests[0]?.settled).toBe(false);
    expect(screen.queryByText(/올리지 못했습니다/)).not.toBeInTheDocument();
    expect(screen.queryByText(/본문에 넣지 못했습니다/)).not.toBeInTheDocument();
    expect(saves(api)).toHaveLength(0);
    expect(JSON.stringify(wiki.docs.get(DESIGN.id))).not.toContain('문서.pdf');
    expect(unloadAsks()).toBe(false);
  });

  it('leaving in the app or closing the tab while a file goes up asks too, with nothing unsaved yet (R2)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    expect(unloadAsks()).toBe(false);
    uploads.hold();
    drop(editor, { files: [pdf()] }, 2);

    await waitFor(() => expect(unloadAsks()).toBe(true));
    await userEvent.click(within(screen.getByRole('navigation', { name: '위치' })).getByRole('link', { name: '위키' }));
    const dialog = await screen.findByRole('dialog', { name: '올리기를 취소하고 나갈까요?' });
    await userEvent.click(within(dialog).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByRole('textbox', { name: '페이지 본문' })).toBeInTheDocument();

    // The upload goes on and lands; now the page is unsaved, and leaving says so.
    await act(() => uploads.release());
    await uploadsDone(editor, uploads, 1);
    await userEvent.click(within(screen.getByRole('navigation', { name: '위치' })).getByRole('link', { name: '위키' }));
    expect(await screen.findByRole('dialog', { name: '저장하지 않고 나갈까요?' })).toBeInTheDocument();
  });

  it('a later upload does not hide the "N files were not uploaded" notice of an earlier one (R5)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    const files = Array.from({ length: 11 }, (_value, index) => pdf(`파일${index + 1}.pdf`));
    drop(editor, { files }, 3);
    const notice = '한 번에 최대 10개까지 올릴 수 있어서 나머지 1개는 올리지 않았습니다.';
    await screen.findByText(notice);

    drop(editor, { files: [pdf('하나.pdf')] }, 1);

    expect(screen.getByText(notice)).toBeInTheDocument();
    await uploadsDone(editor, uploads, 11);
    expect(screen.getByText(notice)).toBeInTheDocument();
  });

  it('a link uploaded into a code block goes in a paragraph right after the block, its link kept (R4)', async () => {
    const { wiki, uploads } = setup();
    const code: JSONContent = { type: 'codeBlock', attrs: { language: null }, content: [{ type: 'text', text: 'let a' }] };
    const after: JSONContent = { type: 'paragraph', content: [{ type: 'text', text: '뒤' }] };
    wiki.docs.set(DESIGN.id, { type: 'doc', content: [code, after] });
    const editor = await openEditor();

    drop(editor, { files: [pdf('가.pdf'), pdf('나.pdf')] }, 3);

    await uploadsDone(editor, uploads, 2);
    expect(editor.getJSON().content).toEqual([
      code,
      { type: 'paragraph', content: [linked('가.pdf', 101), { type: 'text', text: ' ' }, linked('나.pdf', 102)] },
      after,
    ]);
  });

  it('files dragged over the frame may be dropped; one dropped outside the text goes in at the cursor, not to the browser (R9)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.commands.setTextSelection(1);
    });
    const frame = editor.view.dom.closest('.tf-wiki-editor-frame') as HTMLElement;

    expect(dragEvent(frame, 'dragover', [pdf()])).toBe(true);
    expect(dragEvent(frame, 'dragover', [], ['text/plain'])).toBe(false);
    expect(dragEvent(frame, 'drop', [pdf()])).toBe(true);

    await uploadsDone(editor, uploads, 1);
    expect(editor.getJSON().content?.[0]?.content).toEqual([linked('문서.pdf', 101), { type: 'text', text: ' 앞뒤' }]);
  });

  it('Excel cells dropped on the frame padding (HTML that holds content beside a picture): no upload — pasted at the cursor (R14)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    const frame = editor.view.dom.closest('.tf-wiki-editor-frame') as HTMLElement;
    const excel = (html: string) => {
      const event = new Event('drop', { bubbles: true, cancelable: true });
      const flavours: Record<string, string> = { 'text/html': html, 'text/plain': 'x\ty\n' };
      Object.defineProperty(event, 'dataTransfer', {
        value: { files: [png('image.png')], types: ['text/html', 'text/plain', 'Files'], getData: (type: string) => flavours[type] ?? '', items: [] },
      });
      frame.dispatchEvent(event);
      return event.defaultPrevented;
    };

    act(() => {
      editor.commands.setTextSelection(3);
    });
    // Kept from the browser, which would open the picture and leave the page; the cells go in as their paste would.
    expect(excel('<table><tr><td>x</td><td>y</td></tr></table>')).toBe(true);
    await act(async () => {});
    expect(uploads.requests).toHaveLength(0);
    expect(placeholder(editor)).toBeNull();
    expect(editor.getJSON().content?.map((node) => node.type)).toContain('table');
    expect(editor.getText()).toContain('앞뒤');

    // HTML that holds nothing the schema keeps (an outside image) does not stop the file.
    expect(excel('<img src="https://example.com/a.png">')).toBe(true);
    await uploadsDone(editor, uploads, 1);
  });

  it('a file dropped on the text where ProseMirror finds no position goes in at the cursor, once (R9)', async () => {
    const { uploads } = setup();
    const editor = await openEditor();
    act(() => {
      editor.commands.setTextSelection(3);
    });
    const posAtCoords = editor.view.posAtCoords.bind(editor.view);
    editor.view.posAtCoords = () => null;
    try {
      expect(dragEvent(editor.view.dom, 'drop', [pdf()])).toBe(true);
    } finally {
      editor.view.posAtCoords = posAtCoords;
    }

    await uploadsDone(editor, uploads, 1);
    expect(uploads.requests).toHaveLength(1);
    expect(editor.getJSON().content?.[0]?.content).toEqual([{ type: 'text', text: '앞뒤 ' }, linked('문서.pdf', 101)]);
  });
});

describe('page file panel (W12, AC-373)', () => {
  const mine = { id: wikiFileId(1), pageId: DESIGN.id, fileName: '내 문서.pdf', uploadedBy: ME };
  const theirs = {
    id: wikiFileId(2),
    pageId: DESIGN.id,
    fileName: '남의 그림.png',
    contentType: 'image/png',
    previewable: true,
    uploadedBy: OTHER,
    createdAt: '2026-11-20T05:00:00Z',
  };

  it('lists the files with download links, and deleting warns that links to the file go dead (with their count)', async () => {
    const { api, wiki } = setup({ files: [mine, theirs] });
    wiki.docs.set(DESIGN.id, {
      type: 'doc',
      content: [
        {
          type: 'paragraph',
          content: [
            { type: 'text', marks: [{ type: 'link', attrs: { href: wikiDownloadUrl(mine.id), ...LINK_ATTRS } }], text: '내 문서.pdf' },
            { type: 'text', text: ' 와 ' },
            { type: 'text', marks: [{ type: 'link', attrs: { href: wikiPreviewUrl(mine.id), ...LINK_ATTRS } }], text: '미리보기' },
          ],
        },
      ],
    });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);

    const list = await within(await screen.findByRole('region', { name: '파일' })).findByRole('list', {
      name: '이 페이지의 파일',
    });
    const rows = within(list).getAllByRole('listitem');
    // The newest first, each name a download link.
    expect(rows.map((row) => within(row).getByRole('link').textContent)).toEqual(['남의 그림.png', '내 문서.pdf']);
    expect(within(rows[1] as HTMLElement).getByRole('link', { name: '내 문서.pdf' })).toHaveAttribute(
      'href',
      wikiDownloadUrl(mine.id),
    );
    expect(within(rows[1] as HTMLElement).getByRole('link', { name: '내 문서.pdf' })).toHaveAttribute('download', '내 문서.pdf');
    expect(rows[0]).toHaveTextContent('김철수');

    await userEvent.click(within(list).getByRole('button', { name: '삭제: 내 문서.pdf' }));
    const dialog = await screen.findByRole('dialog', { name: '파일 삭제' });
    expect(within(dialog).getByText("'내 문서.pdf' 파일을 삭제합니다. 되돌릴 수 없습니다.")).toBeInTheDocument();
    expect(
      within(dialog).getByText('본문에서 이 파일을 가리키는 링크나 이미지는 그대로 남지만 더는 열리지 않습니다(죽은 링크).'),
    ).toBeInTheDocument();
    expect(within(dialog).getByText('지금 본문에서 2곳이 이 파일을 가리킵니다.')).toBeInTheDocument();
    expect(api.callsTo('DELETE', `/wiki/files/${mine.id}`)).toHaveLength(0);

    await userEvent.click(within(dialog).getByRole('button', { name: '삭제' }));
    await waitFor(() => expect(api.callsTo('DELETE', `/wiki/files/${mine.id}`)).toHaveLength(1));
    await waitFor(() => expect(within(list).getAllByRole('listitem')).toHaveLength(1));
    expect(within(list).queryByRole('link', { name: '내 문서.pdf' })).not.toBeInTheDocument();
    // The focus does not fall to the body with the deleted row: it goes to the panel's heading (W12 review R3).
    await waitFor(() => expect(within(panel()).getByRole('heading', { name: '파일' })).toHaveFocus());
  });

  it('a MEMBER is offered delete only for the files they uploaded', async () => {
    setup({ role: 'MEMBER', files: [mine, theirs] });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const list = await within(await screen.findByRole('region', { name: '파일' })).findByRole('list', {
      name: '이 페이지의 파일',
    });
    expect(within(list).getByRole('button', { name: '삭제: 내 문서.pdf' })).toBeInTheDocument();
    expect(within(list).getByRole('link', { name: '남의 그림.png' })).toBeInTheDocument();
    expect(within(list).queryByRole('button', { name: '삭제: 남의 그림.png' })).not.toBeInTheDocument();
  });

  it.each(['ADMIN', 'OWNER'] as const)('%s is offered delete for every file', async (role) => {
    setup({ role, files: [mine, theirs] });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const list = await within(await screen.findByRole('region', { name: '파일' })).findByRole('list', {
      name: '이 페이지의 파일',
    });
    expect(within(list).getByRole('button', { name: '삭제: 남의 그림.png' })).toBeInTheDocument();
    expect(within(list).getByRole('button', { name: '삭제: 내 문서.pdf' })).toBeInTheDocument();
  });

  it('in the editor, the warning counts the draft — a file just inserted and not saved yet', async () => {
    setup();
    const editor = await openEditor();
    drop(editor, { files: [pdf()] }, 3);
    const list = await within(panel()).findByRole('list', { name: '이 페이지의 파일' });
    await waitFor(() => expect(editor.getText()).toContain('문서.pdf'));
    await userEvent.click(await within(list).findByRole('button', { name: '삭제: 문서.pdf' }));
    const dialog = await screen.findByRole('dialog', { name: '파일 삭제' });
    expect(within(dialog).getByText('지금 본문에서 1곳이 이 파일을 가리킵니다.')).toBeInTheDocument();
  });

  it('[AC-402] while the list loads it says so in a status; the spinner carries no label of its own (axe aria-prohibited-attr)', async () => {
    const { api } = setup({ files: [mine] });
    let release: () => void = () => undefined;
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    api.on('GET', '/wiki/pages/:pageId/files', async () => {
      await held;
      return json({ items: [] });
    });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const region = await screen.findByRole('region', { name: '파일' });
    expect(await within(region).findByRole('status')).toHaveTextContent('파일 목록을 불러오는 중');
    expect(region.querySelector('.mantine-Loader-root')).toHaveAttribute('aria-hidden', 'true');
    expect(region.querySelector('[aria-label="파일 목록을 불러오는 중"]')).toBeNull();
    release();
    expect(await within(region).findByText(/이 페이지에 올린 파일이 없습니다/)).toBeInTheDocument();
    expect(within(region).queryByRole('status')).not.toBeInTheDocument();
  });

  it('with no files it says so, and nothing points to a file the page does not use', async () => {
    setup({ files: [mine] });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const list = await within(await screen.findByRole('region', { name: '파일' })).findByRole('list', {
      name: '이 페이지의 파일',
    });
    await userEvent.click(within(list).getByRole('button', { name: '삭제: 내 문서.pdf' }));
    const dialog = await screen.findByRole('dialog', { name: '파일 삭제' });
    expect(within(dialog).getByText('지금 본문에는 이 파일을 가리키는 곳이 없습니다.')).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: '삭제' }));
    expect(await within(panel()).findByText(/이 페이지에 올린 파일이 없습니다/)).toBeInTheDocument();
  });
});

describe('read view images (W12)', () => {
  it('an image whose preview fails (a deleted file — 404) shows its alt text instead of a broken image', async () => {
    const { wiki } = setup();
    const gone = wikiPreviewUrl(wikiFileId(9));
    const kept = wikiPreviewUrl(wikiFileId(8));
    wiki.docs.set(DESIGN.id, {
      type: 'doc',
      content: [
        { type: 'image', attrs: { src: gone, alt: '지운 그림', title: null, width: null, height: null } },
        { type: 'image', attrs: { src: kept, alt: '남은 그림', title: null, width: null, height: null } },
        { type: 'image', attrs: { src: wikiPreviewUrl(wikiFileId(7)), alt: '', title: null, width: null, height: null } },
      ],
    });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const content = await screen.findByRole('document', { name: "'설계' 본문" });
    const broken = await within(content).findByRole('img', { name: '지운 그림' });
    expect(broken).toHaveAttribute('src', gone);

    fireEvent.error(broken);

    expect(within(content).queryByRole('img', { name: '지운 그림' })).not.toBeInTheDocument();
    expect(within(content).getByText('지운 그림')).toBeInTheDocument();
    // Still an image to assistive technology, named as one that is not available (W12 review R7).
    expect(within(content).getByRole('img', { name: '이미지를 불러올 수 없음: 지운 그림' })).toHaveTextContent('지운 그림');
    expect(within(content).getByRole('img', { name: '남은 그림' })).toHaveAttribute('src', kept);
    // Without alt text, a generic notice stands in.
    const unnamed = content.querySelector(`img[src="${wikiPreviewUrl(wikiFileId(7))}"]`);
    fireEvent.error(unnamed as Element);
    expect(within(content).getByText('이미지를 불러올 수 없습니다')).toBeInTheDocument();
    expect(within(content).getByRole('img', { name: '이미지를 불러올 수 없습니다' })).toHaveAttribute('data-wiki-image-missing');
  });
});

describe('the Files area folds (2026-12-13, D-138, FR-362 amendment)', () => {
  const mine = { id: wikiFileId(1), pageId: DESIGN.id, fileName: '내 문서.pdf', uploadedBy: ME };
  const theirs = { id: wikiFileId(2), pageId: DESIGN.id, fileName: '남의 그림.png', uploadedBy: OTHER };

  it('[AC-402] the toggle beside the heading folds the list away; the region name, the heading and the count stay; open by default', async () => {
    setup({ files: [mine, theirs] });
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const region = await screen.findByRole('region', { name: '파일' });
    const list = await within(region).findByRole('list', { name: '이 페이지의 파일' });
    expect(within(region).getByText('2개')).toBeVisible();
    const toggle = within(region).getByRole('button', { name: '파일 목록' });
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(document.getElementById(toggle.getAttribute('aria-controls') ?? '')).toContainElement(list);

    await userEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(within(region).queryByRole('list')).not.toBeInTheDocument();
    expect(screen.getByRole('region', { name: '파일' })).toBe(region);
    expect(within(region).getByRole('heading', { level: 2, name: '파일' })).toBeInTheDocument();
    expect(within(region).getByText('2개')).toBeVisible();
    expect(document.getElementById(toggle.getAttribute('aria-controls') ?? '')).toBeInTheDocument();
    expect(window.localStorage.getItem('taskflow.wiki.filesFolded')).toBe('true');

    // The editor shows the same area: folded too.
    await userEvent.click(screen.getByRole('button', { name: '편집' }));
    await screen.findByRole('textbox', { name: '페이지 본문' });
    const editorToggle = within(panel()).getByRole('button', { name: '파일 목록' });
    expect(editorToggle).toHaveAttribute('aria-expanded', 'false');
    expect(within(panel()).queryByRole('list')).not.toBeInTheDocument();
    expect(within(panel()).getByText('2개')).toBeVisible();

    await userEvent.click(editorToggle);
    expect(await within(panel()).findByRole('list', { name: '이 페이지의 파일' })).toBeInTheDocument();
    expect(window.localStorage.getItem('taskflow.wiki.filesFolded')).toBe('false');
  });

  it('[AC-402] folded, the empty text is hidden too; the count says 0', async () => {
    window.localStorage.setItem('taskflow.wiki.filesFolded', 'true');
    setup();
    renderRoute(`${BASE}/pages/${DESIGN.id}`);
    const region = await screen.findByRole('region', { name: '파일' });
    expect(await within(region).findByText('0개')).toBeVisible();
    expect(within(region).getByRole('button', { name: '파일 목록' })).toHaveAttribute('aria-expanded', 'false');
    expect(within(region).queryByText(/이 페이지에 올린 파일이 없습니다/)).not.toBeInTheDocument();
  });
});
