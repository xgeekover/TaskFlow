import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { CSRF_HEADER_NAME } from '@/api/csrf';
import { ApiError } from '@/api/errors';
import type { components } from '@/api/generated/schema';
import { uploadReasonKey } from '@/features/attachments/upload-errors';
import { changeLanguage, i18n } from '@/i18n/i18n';
import { LIMITS } from '@/lib/limits';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { attachment, comment, installCollaboration, KIM, ME } from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
import { installFakeUploads } from '../../support/fake-upload';
import {
  attachmentLimits,
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  project,
  projectMember,
  task,
  TASK_ID,
  teamWorkspace,
  transitionConfig,
  workflowStatuses,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Attachment = components['schemas']['Attachment'];
type Comment = components['schemas']['Comment'];
type ProjectRole = components['schemas']['ProjectRole'];

interface Setup {
  role?: ProjectRole;
  archived?: boolean;
  attachments?: Attachment[];
  comments?: Comment[];
  /** The project's effective attachment limits (D-148); the server defaults when left out, `'unreadable'` for a 500. */
  limits?: Parameters<typeof attachmentLimits>[0] | 'unreadable';
}

async function openTask({ role = 'MANAGER', archived = false, attachments = [], comments = [], limits }: Setup = {}) {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  if (limits) {
    api.on(
      'GET',
      '/projects/:projectId/attachment-limits',
      limits === 'unreadable' ? problem(500, 'INTERNAL_ERROR') : json(attachmentLimits(limits)),
    );
  }
  api.on('GET', '/tasks/:taskId', json(task({ archived, archivedAt: archived ? '2026-10-31T00:00:00Z' : null })));
  installNoDependencies(api);
  api.on('GET', '/projects/:projectId', json(project({ myRole: role })));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember(), projectMember()] }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const server = installCollaboration(api, { role, archived, attachments, comments });
  const uploads = installFakeUploads(api);
  const view = renderRoute(`/tasks/${TASK_ID}`);
  await screen.findByRole('heading', { level: 1, name: task().title });
  return { api, server, uploads, ...view, user: userEvent.setup() };
}

function section() {
  return screen.getByRole('region', { name: '첨부 파일' });
}

function fileInput(scope: HTMLElement = section()): HTMLInputElement {
  return within(scope).getByLabelText('첨부할 파일 선택');
}

function file(name: string, size = 1024, type = 'image/png'): File {
  return new File([new Uint8Array(size)], name, { type });
}

/** A file that reports `size` bytes without holding them (the screen only reads `size` before sending). */
function sized(name: string, size: number, type = 'application/zip'): File {
  const big = new File(['x'], name, { type });
  Object.defineProperty(big, 'size', { value: size });
  return big;
}

const MB = 1024 * 1024;

/**
 * Looks like a PDF, is a ZIP: Hangul fillers (U+3164 — letters drawn as blank space) push the real extension to the
 * end. Only the whole name and the type the server detected from the bytes keep it from passing for a PDF
 * (security-review P6-3 observation 5).
 */
const SPOOF_NAME = `a.pdf${'\u3164'.repeat(3)}.zip`;

/** The elements from the name up to its row or list item that would cut it off (CSS, Mantine `truncate`/`lineClamp`). */
function clipping(name: HTMLElement, container: HTMLElement): string[] {
  const found: string[] = [];
  for (let element: HTMLElement | null = name; element; element = element.parentElement) {
    const style = getComputedStyle(element);
    if (
      style.textOverflow === 'ellipsis' ||
      style.overflow === 'hidden' ||
      style.overflowX === 'hidden' ||
      style.whiteSpace === 'nowrap' ||
      element.hasAttribute('data-truncate') ||
      element.hasAttribute('data-line-clamp')
    ) {
      found.push(element.tagName.toLowerCase());
    }
    if (element === container) {
      break;
    }
  }
  return found;
}

/** The download link shows every character of the name, the real extension last — wrapped if need be, never clipped. */
function expectWholeName(container: HTMLElement): HTMLElement {
  const link = within(container).getByRole('link', { name: SPOOF_NAME });
  expect(link.textContent).toBe(SPOOF_NAME);
  expect(link.textContent).not.toContain('…');
  expect(link).toHaveAttribute('download', SPOOF_NAME);
  expect(clipping(within(link).getByText(SPOOF_NAME), container)).toEqual([]);
  return link;
}

describe('task attachments (SCR-15, FR-221~229)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists the task\'s and its comments\' files newest first: name (the download link), size, type, uploader, time', async () => {
    const note = comment({ author: ME, body: '자료 첨부' });
    const png = attachment({
      fileName: '화면 설계.png',
      sizeBytes: 150 * 1024,
      uploadedBy: KIM,
      createdAt: '2026-11-01T02:00:00Z',
    });
    const pdf = attachment({
      fileName: '요구사항 정의서.pdf',
      contentType: 'application/pdf',
      previewable: false,
      sizeBytes: 2.5 * MB,
      uploadedBy: ME,
      commentId: note.id,
      createdAt: '2026-11-01T03:00:00Z',
    });
    await openTask({ attachments: [png, pdf], comments: [note] });

    const table = await within(section()).findByRole('table', { name: '업무와 댓글의 첨부 파일(최신순)' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((row) => normalizeSpaces(row.textContent))).toEqual([
      expect.stringContaining('요구사항 정의서.pdf댓글 첨부2.5 MBPDF 문서홍길동2026. 11. 1. 오후 12:00'),
      expect.stringContaining('화면 설계.png150 KBPNG 이미지김철수2026. 11. 1. 오전 11:00'),
    ]);
    // A same-origin relative URL (D-012) that the browser saves under the original name (FR-226).
    const link = within(table).getByRole('link', { name: '요구사항 정의서.pdf' });
    expect(link).toHaveAttribute('href', `/api/v1/attachments/${pdf.id}/download`);
    expect(link).toHaveAttribute('download', '요구사항 정의서.pdf');
    expect(within(section()).getByText('첨부 파일 2개')).toBeInTheDocument();
  });

  it('offers a preview only for raster images (`previewable`) and shows the preview URL as an image in a dialog', async () => {
    const png = attachment({ fileName: '화면 설계.png' });
    const pdf = attachment({ fileName: '보고서.pdf', contentType: 'application/pdf', previewable: false });
    const { user } = await openTask({ attachments: [png, pdf] });

    const table = await within(section()).findByRole('table');
    expect(within(table).queryByRole('button', { name: '미리보기: 보고서.pdf' })).not.toBeInTheDocument();
    const preview = within(table).getByRole('button', { name: '미리보기: 화면 설계.png' });
    await user.click(preview);

    const dialog = await screen.findByRole('dialog', { name: '화면 설계.png' });
    const image = within(dialog).getByRole('img', { name: '화면 설계.png' });
    expect(image).toHaveAttribute('src', `/api/v1/attachments/${png.id}/preview`);
    await user.click(within(dialog).getByRole('button', { name: '닫기' }));
    await waitFor(() => expect(preview).toHaveFocus());
  });

  it('says so when the preview cannot be loaded (deleted meanwhile, access changed) and offers the download', async () => {
    const png = attachment({ fileName: '화면 설계.png' });
    const { user } = await openTask({ attachments: [png] });

    await user.click(await within(section()).findByRole('button', { name: '미리보기: 화면 설계.png' }));
    const dialog = await screen.findByRole('dialog', { name: '화면 설계.png' });
    within(dialog).getByRole('img').dispatchEvent(new Event('error'));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '미리보기를 불러오지 못했습니다. 첨부가 삭제됐거나 볼 권한이 바뀌었을 수 있습니다.',
    );
    expect(within(dialog).getByRole('link', { name: '내려받기' })).toHaveAttribute(
      'href',
      `/api/v1/attachments/${png.id}/download`,
    );
  });

  it('uploads each picked file with its progress, the CSRF token in the header, and lists it afterwards', async () => {
    const { api, uploads, user } = await openTask();
    uploads.hold();

    await user.upload(fileInput(), [file('a.png', 1000), file('b.pdf', 2000, 'application/pdf')]);

    const progressA = await within(section()).findByRole('progressbar', { name: '업로드 진행률: a.png' });
    expect(within(section()).getByRole('progressbar', { name: '업로드 진행률: b.pdf' })).toBeInTheDocument();
    expect(within(section()).getAllByText('보내기 시작하는 중…')).toHaveLength(2);
    await waitFor(() => expect(uploads.requests).toHaveLength(2));
    uploads.progress(0.4);
    await waitFor(() => expect(progressA).toHaveAttribute('aria-valuenow', '40'));
    expect(within(section()).getAllByText('40%')).toHaveLength(2);
    await uploads.release();

    expect(await screen.findByText("파일을 첨부했습니다: 'a.png'")).toBeInTheDocument();
    expect(await screen.findByText("파일을 첨부했습니다: 'b.pdf'")).toBeInTheDocument();
    const table = await within(section()).findByRole('table');
    expect(within(table).getByRole('link', { name: 'a.png' })).toBeInTheDocument();
    expect(within(table).getByRole('link', { name: 'b.pdf' })).toBeInTheDocument();
    expect(within(section()).queryByRole('progressbar')).not.toBeInTheDocument();
    // The token went in the header (D-012a), the one the server issued.
    expect(uploads.requests.map((request) => request.headers.get(CSRF_HEADER_NAME))).toEqual([
      api.lastCsrfToken,
      api.lastCsrfToken,
    ]);
    expect(uploads.requests.map((request) => request.url)).toEqual([
      `/api/v1/tasks/${TASK_ID}/attachments`,
      `/api/v1/tasks/${TASK_ID}/attachments`,
    ]);
  });

  it('cancels an upload on the way: the request is aborted, it says so and the focus returns to "파일 첨부"', async () => {
    const { api, uploads, user } = await openTask();
    uploads.hold();

    await user.upload(fileInput(), file('큰 자료.zip', 5000, 'application/zip'));
    await user.click(await within(section()).findByRole('button', { name: '업로드 취소: 큰 자료.zip' }));

    expect(await screen.findByText("업로드를 취소했습니다: '큰 자료.zip'")).toBeInTheDocument();
    expect(uploads.requests[0]?.aborted).toBe(true);
    expect(within(section()).queryByRole('progressbar')).not.toBeInTheDocument();
    expect(within(section()).getByRole('button', { name: '파일 첨부' })).toHaveFocus();
    await uploads.release();
    expect(api.callsTo('POST', '/tasks/:taskId/attachments')).toHaveLength(0);
  });

  it.each([
    [
      '413 PAYLOAD_TOO_LARGE',
      'big.pdf',
      () => problem(413, 'PAYLOAD_TOO_LARGE'),
      // The last effective limit the screen read (the fake's default — the server's 20 MiB).
      "'big.pdf' 파일을 올리지 못했습니다. 파일 하나는 최대 20 MB까지 올릴 수 있습니다.",
    ],
    [
      '413 from a proxy (no problem body)',
      'big.pdf',
      () => new Response('<html>413</html>', { status: 413, headers: { 'Content-Type': 'text/html' } }),
      "'big.pdf' 파일을 올리지 못했습니다. 파일 하나는 최대 20 MB까지 올릴 수 있습니다.",
    ],
    [
      '415 FILE_TYPE_NOT_ALLOWED',
      'page.html',
      () => problem(415, 'FILE_TYPE_NOT_ALLOWED'),
      "'page.html' 파일을 올리지 못했습니다. 허용되지 않는 파일 형식입니다.",
    ],
    [
      '400 empty file',
      'empty.txt',
      () => problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'file', code: 'REQUIRED', message: 'empty' }] }),
      "'empty.txt' 파일을 올리지 못했습니다. 빈 파일(0바이트)은 올릴 수 없습니다.",
    ],
    [
      '400 unusable name',
      '‮.txt',
      () =>
        problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'file', code: 'INVALID_VALUE', message: 'name' }] }),
      "'‮.txt' 파일을 올리지 못했습니다. 파일 이름에 쓸 수 있는 글자가 없습니다.",
    ],
    [
      '422 LIMIT_EXCEEDED',
      'one-too-many.png',
      () => problem(422, 'LIMIT_EXCEEDED'),
      "'one-too-many.png' 파일을 올리지 못했습니다. 업무 하나의 첨부는 댓글 첨부를 포함해 최대 100개이고, 워크스페이스 하나의 첨부 저장 용량에도 한도가 있습니다. 둘 중 하나에 이르렀습니다.",
    ],
    [
      // D-093: `attachment-upload:user` — the shared text of the code, like every other screen.
      '429 RATE_LIMITED',
      'burst.png',
      () => problem(429, 'RATE_LIMITED'),
      "'burst.png' 파일을 올리지 못했습니다. 요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.",
    ],
  ])('names the file when the server refuses it (%s)', async (_case, name, answer, message) => {
    const { api, user } = await openTask();
    api.on('POST', '/tasks/:taskId/attachments', answer);

    await user.upload(fileInput(), file(name, 10, 'text/plain'));

    const alert = await within(section()).findByRole('alert');
    expect(alert).toHaveTextContent(message);
    await user.click(within(alert).getByRole('button', { name: `안내 닫기: ${name}` }));
    expect(within(section()).queryByRole('alert')).not.toBeInTheDocument();
    expect(within(section()).getByRole('button', { name: '파일 첨부' })).toHaveFocus();
  });

  describe('checks the effective limits before sending (D-149, AC4)', () => {
    type Api = Awaited<ReturnType<typeof openTask>>['api'];

    /** The project's effective limits as the server answers them from now on. */
    function limitsAt(api: Api, overrides: Parameters<typeof attachmentLimits>[0]) {
      api.on('GET', '/projects/:projectId/attachment-limits', json(attachmentLimits(overrides)));
    }

    function limitReads(api: Api) {
      return api.callsTo('GET', '/projects/:projectId/attachment-limits').length;
    }

    it('refuses a file over the effective per-file limit before sending anything, and sends one of exactly that size', async () => {
      const { api, uploads, user } = await openTask({ limits: { maxFileSizeBytes: 5 * MB } });

      await user.upload(fileInput(), sized('huge.zip', 5 * MB + 1));
      const alert = await within(section()).findByRole('alert');
      expect(alert).toHaveTextContent("'huge.zip' 파일을 올리지 못했습니다. 파일 하나는 최대 5 MB까지 올릴 수 있습니다.");
      expect(uploads.requests).toHaveLength(0);
      expect(api.callsTo('POST', '/tasks/:taskId/attachments')).toHaveLength(0);

      await user.upload(fileInput(), sized('exact.zip', 5 * MB));
      await waitFor(() => expect(api.callsTo('POST', '/tasks/:taskId/attachments')).toHaveLength(1));
      expect(uploads.requests.map((request) => request.file?.name)).toEqual(['exact.zip']);
    });

    it('reads the limits fresh for every pick, so a changed limit applies at once', async () => {
      const { api, uploads, user } = await openTask({ limits: { maxFileSizeBytes: 5 * MB } });
      await user.upload(fileInput(), sized('first.zip', 4 * MB));
      await waitFor(() => expect(uploads.requests).toHaveLength(1));
      const reads = limitReads(api);

      limitsAt(api, { maxFileSizeBytes: 3 * MB });
      await user.upload(fileInput(), sized('second.zip', 4 * MB));

      expect(await within(section()).findByRole('alert')).toHaveTextContent(
        "'second.zip' 파일을 올리지 못했습니다. 파일 하나는 최대 3 MB까지 올릴 수 있습니다.",
      );
      expect(limitReads(api)).toBeGreaterThan(reads);
      expect(uploads.requests).toHaveLength(1);
    });

    it('shows the effective per-file limit and the storage left as a hint in the task section', async () => {
      const { api } = await openTask({ limits: { maxFileSizeBytes: 5 * MB, quotaBytes: 100 * MB, usedBytes: 40 * MB } });

      expect(
        await within(section()).findByText(
          '파일 하나는 최대 5 MB까지 올릴 수 있고, 이 워크스페이스에 남은 첨부 저장 용량은 60 MB입니다.',
        ),
      ).toBeInTheDocument();
      expect(within(section()).getByText(/^업무 하나에는 댓글 첨부를 포함해 최대 100개까지/)).toBeInTheDocument();
      // The limits are the task's project's (the default handler answers any id, so the id is checked here).
      const reads = api.callsTo('GET', '/projects/:projectId/attachment-limits');
      expect(reads.length).toBeGreaterThan(0);
      expect(new Set(reads.map((call) => call.path))).toEqual(
        new Set([`/projects/${task().projectId}/attachment-limits`]),
      );
    });

    it('reads the storage left again once an upload is done, so the hint shows what is left now', async () => {
      const { api, uploads, user } = await openTask({ limits: { quotaBytes: 100 * MB, usedBytes: 40 * MB } });
      await within(section()).findByText(/남은 첨부 저장 용량은 60 MB입니다/);
      uploads.hold();

      await user.upload(fileInput(), sized('three.zip', 3 * MB));
      await waitFor(() => expect(uploads.requests).toHaveLength(1));
      // The server stores it: 3 MB more used. The pick's own read came before, so the hint still says 60 MB.
      limitsAt(api, { quotaBytes: 100 * MB, usedBytes: 43 * MB });
      expect(within(section()).getByText(/남은 첨부 저장 용량은 60 MB입니다/)).toBeInTheDocument();
      await uploads.release();

      expect(await within(section()).findByText(/남은 첨부 저장 용량은 57 MB입니다/)).toBeInTheDocument();
    });

    it('reads the storage left again once a file is deleted', async () => {
      const zip = attachment({ fileName: '자료.zip', uploadedBy: ME });
      const { api, user } = await openTask({ attachments: [zip], limits: { quotaBytes: 100 * MB, usedBytes: 40 * MB } });
      await within(section()).findByText(/남은 첨부 저장 용량은 60 MB입니다/);

      await user.click(await within(section()).findByRole('button', { name: '첨부 삭제: 자료.zip' }));
      const dialog = await screen.findByRole('dialog', { name: '첨부 파일 삭제' });
      limitsAt(api, { quotaBytes: 100 * MB, usedBytes: 38 * MB });
      await user.click(within(dialog).getByRole('button', { name: '삭제' }));

      expect(await within(section()).findByText(/남은 첨부 저장 용량은 62 MB입니다/)).toBeInTheDocument();
    });

    it('refuses files the workspace quota has no room left for, counted over the pick (OQ2)', async () => {
      const { api, uploads, user } = await openTask({ limits: { quotaBytes: 10 * MB, usedBytes: 7 * MB } });

      await user.upload(fileInput(), sized('four.zip', 4 * MB));
      expect(await within(section()).findByRole('alert')).toHaveTextContent(
        "'four.zip' 파일을 올리지 못했습니다. 워크스페이스의 첨부 저장 용량이 모자랍니다. 남은 용량은 3 MB입니다.",
      );
      expect(api.callsTo('POST', '/tasks/:taskId/attachments')).toHaveLength(0);

      // Two files of 2 MB in one pick: the first fits the 3 MB left, the second no longer does.
      await user.click(within(section()).getByRole('button', { name: '안내 닫기: four.zip' }));
      await user.upload(fileInput(), [sized('a.zip', 2 * MB), sized('b.zip', 2 * MB)]);
      expect(await within(section()).findByRole('alert')).toHaveTextContent(
        "'b.zip' 파일을 올리지 못했습니다. 워크스페이스의 첨부 저장 용량이 모자랍니다. 남은 용량은 1 MB입니다.",
      );
      await waitFor(() => expect(uploads.requests.map((request) => request.file?.name)).toEqual(['a.zip']));
    });

    it('sends the file when the limits cannot be read: the server decides', async () => {
      const { api, uploads, user } = await openTask({ limits: 'unreadable' });

      await user.upload(fileInput(), sized('huge.zip', 50 * MB));

      await waitFor(() => expect(api.callsTo('POST', '/tasks/:taskId/attachments')).toHaveLength(1));
      expect(uploads.requests.map((request) => request.file?.name)).toEqual(['huge.zip']);
    });

    it('explains a server 413 without a number when no limit could be read, and shows no hint', async () => {
      const { api, user } = await openTask({ limits: 'unreadable' });
      api.on('POST', '/tasks/:taskId/attachments', () => problem(413, 'PAYLOAD_TOO_LARGE'));

      await user.upload(fileInput(), sized('big.zip', 30 * MB));

      expect(await within(section()).findByRole('alert')).toHaveTextContent(
        "'big.zip' 파일을 올리지 못했습니다. 파일이 올릴 수 있는 크기보다 큽니다.",
      );
      // Every read failed (the section's, the pick's and the one after the 413): no limit is named anywhere.
      expect(api.callsTo('GET', '/projects/:projectId/attachment-limits').length).toBeGreaterThanOrEqual(3);
      expect(within(section()).queryByText(/올릴 수 있고/)).not.toBeInTheDocument();
    });

    it.each([
      ['413', () => problem(413, 'PAYLOAD_TOO_LARGE'), "'ten.zip' 파일을 올리지 못했습니다. 파일 하나는 최대 5 MB까지 올릴 수 있습니다."],
      ['422 LIMIT_EXCEEDED', () => problem(422, 'LIMIT_EXCEEDED'), '워크스페이스 하나의 첨부 저장 용량에도 한도가 있습니다.'],
    ])('reads the limits again after a server %s, so the hint and the next check use the new values', async (_case, answer, text) => {
      const { api, user } = await openTask();
      await within(section()).findByText(/파일 하나는 최대 20 MB까지 올릴 수 있고/);
      // Lowered on the server after this screen read the limits (an owner or a system administrator).
      api.on('POST', '/tasks/:taskId/attachments', () => {
        limitsAt(api, { maxFileSizeBytes: 5 * MB });
        return answer();
      });

      await user.upload(fileInput(), sized('ten.zip', 10 * MB));

      // The refusal names the limit read again after the answer — the one that applies now.
      expect(await within(section()).findByRole('alert')).toHaveTextContent(text);
      expect(await within(section()).findByText(/파일 하나는 최대 5 MB까지 올릴 수 있고/)).toBeInTheDocument();
    });

    it('refuses a too-large file on a comment before sending it to the comment, and shows no hint there', async () => {
      const mine = comment({ author: ME, body: '내 의견' });
      const { api, uploads, user } = await openTask({ comments: [mine], limits: { maxFileSizeBytes: 5 * MB } });

      const own = await screen.findByRole('article', { name: /^홍길동 님의 댓글/ });
      await user.upload(fileInput(own), sized('huge.zip', 5 * MB + 1));

      expect(await within(own).findByRole('alert')).toHaveTextContent(
        "'huge.zip' 파일을 올리지 못했습니다. 파일 하나는 최대 5 MB까지 올릴 수 있습니다.",
      );
      expect(api.callsTo('POST', '/comments/:commentId/attachments')).toHaveLength(0);
      expect(uploads.requests).toHaveLength(0);
      // OQ2: the hint is the task section's only, not each comment's.
      expect(within(own).queryByText(/올릴 수 있고/)).not.toBeInTheDocument();
    });
  });

  it('sends a lost session (401) to the sign-in screen, like every other request', async () => {
    const { api, router, user } = await openTask();
    api.on('POST', '/tasks/:taskId/attachments', problem(401, 'AUTHENTICATION_REQUIRED'));
    api.on('GET', '/auth/me', problem(401, 'AUTHENTICATION_REQUIRED'));

    await user.upload(fileInput(), file('a.png'));

    expect(await screen.findByRole('heading', { level: 1, name: '로그인' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/login');
  });

  it('shows a viewer no task upload — files go on their own comments (SCR-15) — but keeps preview and download', async () => {
    const png = attachment({ fileName: '화면 설계.png', uploadedBy: KIM });
    await openTask({ role: 'VIEWER', attachments: [png] });

    const table = await within(section()).findByRole('table');
    expect(within(section()).queryByRole('button', { name: '파일 첨부' })).not.toBeInTheDocument();
    expect(within(section()).queryByLabelText('첨부할 파일 선택')).not.toBeInTheDocument();
    expect(section()).toHaveTextContent('열람자는 업무에 파일을 첨부할 수 없습니다. 내가 쓴 댓글에는 첨부할 수 있습니다.');
    expect(within(table).getByRole('button', { name: '미리보기: 화면 설계.png' })).toBeInTheDocument();
    expect(within(table).getByRole('link', { name: '화면 설계.png' })).toBeInTheDocument();
    expect(within(table).queryByRole('button', { name: '첨부 삭제: 화면 설계.png' })).not.toBeInTheDocument();
  });

  it('lets a member delete only their own files and a manager anyone\'s (FR-228)', async () => {
    const theirs = attachment({ fileName: '김철수 자료.png', uploadedBy: KIM });
    const mine = attachment({ fileName: '내 자료.png', uploadedBy: ME });
    await openTask({ role: 'MEMBER', attachments: [theirs, mine] });

    const table = await within(section()).findByRole('table');
    expect(within(table).queryByRole('button', { name: '첨부 삭제: 김철수 자료.png' })).not.toBeInTheDocument();
    expect(within(table).getByRole('button', { name: '첨부 삭제: 내 자료.png' })).toBeInTheDocument();
  });

  it('deletes a file after confirming and moves the focus to the next one', async () => {
    const first = attachment({ fileName: '첫째.png', uploadedBy: KIM, createdAt: '2026-11-01T03:00:00Z' });
    const second = attachment({ fileName: '둘째.png', uploadedBy: KIM, createdAt: '2026-11-01T02:00:00Z' });
    const { api, user } = await openTask({ attachments: [first, second] });

    await user.click(await within(section()).findByRole('button', { name: '첨부 삭제: 첫째.png' }));
    const dialog = await screen.findByRole('dialog', { name: '첨부 파일 삭제' });
    expect(dialog).toHaveTextContent("'첫째.png' 파일을 삭제할까요?");
    await user.click(within(dialog).getByRole('button', { name: '삭제' }));

    expect(await screen.findByText("첨부 파일을 삭제했습니다: '첫째.png'")).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/attachments/:attachmentId')[0]?.path).toBe(`/attachments/${first.id}`);
    await waitFor(() => expect(within(section()).queryByRole('link', { name: '첫째.png' })).not.toBeInTheDocument());
    await waitFor(() => expect(within(section()).getByRole('link', { name: '둘째.png' })).toHaveFocus());
  });

  it('treats a file deleted meanwhile (404) as gone and reloads the list', async () => {
    const png = attachment({ fileName: '화면 설계.png', uploadedBy: KIM });
    const { server, user } = await openTask({ attachments: [png] });

    await user.click(await within(section()).findByRole('button', { name: '첨부 삭제: 화면 설계.png' }));
    server.attachments = [];
    await user.click(within(await screen.findByRole('dialog', { name: '첨부 파일 삭제' })).getByRole('button', { name: '삭제' }));

    expect(await screen.findByText("첨부 파일이 이미 없습니다: '화면 설계.png'. 목록을 다시 불러왔습니다.")).toBeInTheDocument();
    expect(await within(section()).findByText('첨부 파일이 없습니다.')).toBeInTheDocument();
  });

  it('is read-only on an archived task: no upload, no delete — preview and download stay (FR-229)', async () => {
    const png = attachment({ fileName: '화면 설계.png', uploadedBy: ME });
    await openTask({ archived: true, attachments: [png] });

    const table = await within(section()).findByRole('table');
    expect(within(section()).queryByRole('button', { name: '파일 첨부' })).not.toBeInTheDocument();
    expect(section()).toHaveTextContent('보관된 업무에는 파일을 올리거나 지울 수 없습니다.');
    expect(within(table).queryByRole('button', { name: '첨부 삭제: 화면 설계.png' })).not.toBeInTheDocument();
    expect(within(table).getByRole('button', { name: '미리보기: 화면 설계.png' })).toBeInTheDocument();
    expect(within(table).getByRole('link', { name: '화면 설계.png' })).toHaveAttribute(
      'href',
      `/api/v1/attachments/${png.id}/download`,
    );
  });

  it('lets a viewer attach a file to their own comment, not to someone else\'s (D-044)', async () => {
    const mine = comment({ author: ME, body: '내 의견' });
    const theirs = comment({ author: KIM, body: '남의 의견', createdAt: '2026-11-01T00:30:00Z' });
    const { uploads, user } = await openTask({ role: 'VIEWER', comments: [mine, theirs] });

    const panel = screen.getByRole('tabpanel', { name: '댓글' });
    const other = await within(panel).findByRole('article', { name: /^김철수 님의 댓글/ });
    expect(within(other).queryByRole('button', { name: '이 댓글에 파일 첨부' })).not.toBeInTheDocument();
    const own = within(panel).getByRole('article', { name: /^홍길동 님의 댓글/ });
    await user.upload(fileInput(own), file('스크린샷.png', 500));

    expect(await screen.findByText("파일을 첨부했습니다: '스크린샷.png'")).toBeInTheDocument();
    expect(uploads.requests[0]?.url).toBe(`/api/v1/comments/${mine.id}/attachments`);
    const files = await within(panel).findByRole('list', { name: '이 댓글의 첨부 파일' });
    expect(within(files).getByRole('link', { name: '스크린샷.png' })).toBeInTheDocument();
    // The section lists it too, marked as a comment's file.
    expect(await within(section()).findByText('댓글 첨부')).toBeInTheDocument();
  });

  it.each([
    [
      '422 LIMIT_EXCEEDED — a count cap or the workspace storage (D-092)',
      () => problem(422, 'LIMIT_EXCEEDED'),
      "'열한째.png' 파일을 올리지 못했습니다. 댓글 하나의 첨부는 최대 10개, 업무 하나의 첨부는 댓글 첨부를 포함해 최대 100개이고, 워크스페이스 하나의 첨부 저장 용량에도 한도가 있습니다. 이 중 하나에 이르렀습니다.",
    ],
    [
      '429 RATE_LIMITED — one budget with the task uploads (D-093)',
      () => problem(429, 'RATE_LIMITED'),
      "'열한째.png' 파일을 올리지 못했습니다. 요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.",
    ],
  ])('names the file when the server refuses an upload to a comment (%s)', async (_case, answer, message) => {
    const mine = comment({ author: ME, body: '내 의견' });
    const { api, user } = await openTask({ comments: [mine] });
    api.on('POST', '/comments/:commentId/attachments', answer);

    const own = await screen.findByRole('article', { name: /^홍길동 님의 댓글/ });
    await user.upload(fileInput(own), file('열한째.png', 10));

    expect(await within(own).findByRole('alert')).toHaveTextContent(message);
    expect(api.callsTo('POST', '/comments/:commentId/attachments')).toHaveLength(1);
  });

  it('stops offering uploads to a comment that has its 10 files', async () => {
    const mine = comment({ author: ME, body: '내 의견' });
    const ten = Array.from({ length: 10 }, (_, index) =>
      attachment({ fileName: `파일 ${index + 1}.png`, uploadedBy: ME, commentId: mine.id }),
    );
    await openTask({ comments: [mine], attachments: ten });

    const own = await screen.findByRole('article', { name: /^홍길동 님의 댓글/ });
    expect(within(own).queryByRole('button', { name: '이 댓글에 파일 첨부' })).not.toBeInTheDocument();
    expect(own).toHaveTextContent('댓글 하나의 첨부는 최대 10개입니다.');
  });
});

describe('file names next to the detected type (security-review P6-3 observation 5)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows the whole name in the task\'s table, with the server-detected type in the same row', async () => {
    const zip = attachment({ fileName: SPOOF_NAME, contentType: 'application/zip', previewable: false });
    await openTask({ attachments: [zip] });

    const table = await within(section()).findByRole('table');
    const columns = within(table)
      .getAllByRole('columnheader')
      .map((header) => header.textContent);
    const [row, ...others] = within(table).getAllByRole('row').slice(1);
    if (!row) throw new Error('no row');
    expect(others).toHaveLength(0);
    const name = within(row).getByRole('rowheader');
    expectWholeName(name);
    const type = [name, ...within(row).getAllByRole('cell')][columns.indexOf('형식')];
    expect(type?.textContent).toBe('ZIP 압축 파일');
    expect(type).toBeVisible();
    expect(within(row).queryByText(/PDF/)).not.toBeInTheDocument();
  });

  it('shows the whole name under a comment, with the server-detected type right after it', async () => {
    const note = comment({ author: ME, body: '자료 첨부' });
    const zip = attachment({
      fileName: SPOOF_NAME,
      contentType: 'application/zip',
      previewable: false,
      commentId: note.id,
    });
    await openTask({ comments: [note], attachments: [zip] });

    const panel = screen.getByRole('tabpanel', { name: '댓글' });
    const files = await within(panel).findByRole('list', { name: '이 댓글의 첨부 파일' });
    const [item, ...others] = within(files).getAllByRole('listitem');
    if (!item) throw new Error('no file');
    expect(others).toHaveLength(0);
    const link = expectWholeName(item);
    const facts = within(item).getByText('150 KB · ZIP 압축 파일');
    expect(facts).toBeVisible();
    expect(link.compareDocumentPosition(facts) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(within(item).queryByText(/PDF/)).not.toBeInTheDocument();
  });
});

describe('the upload 422 text names the count caps and the workspace storage in both languages (D-092)', () => {
  afterEach(async () => {
    await changeLanguage('ko');
  });

  // The server answers both with 422 LIMIT_EXCEEDED and the screen never reads `detail`: one text names every limit.
  it.each([
    [
      'ko',
      '업무 하나의 첨부는 댓글 첨부를 포함해 최대 100개이고, 워크스페이스 하나의 첨부 저장 용량에도 한도가 있습니다. 둘 중 하나에 이르렀습니다.',
      '댓글 하나의 첨부는 최대 10개, 업무 하나의 첨부는 댓글 첨부를 포함해 최대 100개이고, 워크스페이스 하나의 첨부 저장 용량에도 한도가 있습니다. 이 중 하나에 이르렀습니다.',
    ],
    [
      'en',
      'A task can have at most 100 attachments, comment attachments included, and the attachments of a workspace share a storage limit. One of these limits has been reached.',
      'A comment can have at most 10 attachments and a task at most 100, comment attachments included, and the attachments of a workspace share a storage limit. One of these limits has been reached.',
    ],
  ] as const)('%s', async (language, taskText, commentText) => {
    await changeLanguage(language);
    const refusal = new ApiError({ status: 422, code: 'LIMIT_EXCEEDED' });
    const reason = (target: 'task' | 'comment') => {
      const key = uploadReasonKey(refusal, target);
      if (key === null) {
        throw new Error(`no reason of its own for a 422 on a ${target} upload`);
      }
      return i18n.t(`attachment:${key}`, LIMITS);
    };

    expect(reason('task')).toBe(taskText);
    expect(reason('comment')).toBe(commentText);
  });
});
