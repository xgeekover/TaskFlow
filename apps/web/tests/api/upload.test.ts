import { afterEach, describe, expect, it, vi } from 'vitest';

import { CSRF_HEADER_NAME, HOST_CSRF_COOKIE_NAME, PLAIN_CSRF_COOKIE_NAME } from '@/api/csrf';
import { describeError } from '@/api/error-messages';
import { ApiError } from '@/api/errors';
import type { components } from '@/api/generated/schema';
import { isUploadCancelled, uploadFile } from '@/api/upload';

import {
  type ApiCall,
  clearCsrfCookies,
  installFakeApi,
  json,
  problem,
  setCsrfCookie as plantCsrfCookie,
} from '../support/fake-api';
import { installFakeUploads } from '../support/fake-upload';
import { USER } from '../support/fixtures';

type Attachment = components['schemas']['Attachment'];

const TASK_ID = '0192f5d0-0000-7000-8000-0000000000f1';
const COMMENT_ID = '0192f5d0-0000-7000-8000-000000000301';

function file(name = '화면 설계.png', size = 2048, type = 'image/png'): File {
  return new File([new Uint8Array(size)], name, { type });
}

/** What the server stores for the uploaded part (contract `Attachment`). */
function stored(call: ApiCall): Attachment {
  const part = (call.body as FormData).get('file') as File;
  return {
    id: '0192f5d0-0000-7000-8000-000000000401',
    taskId: TASK_ID,
    commentId: null,
    fileName: part.name,
    contentType: 'image/png',
    sizeBytes: part.size,
    previewable: true,
    uploadedBy: { id: USER.id, displayName: USER.displayName },
    createdAt: '2026-11-01T03:00:00Z',
  };
}

function setCsrfCookie(value: string) {
  document.cookie = `${PLAIN_CSRF_COOKIE_NAME}=${value}; path=/`;
}

describe('uploadFile — the multipart transport (XHR, D-012a)', () => {
  it('posts the file as the only `file` part to the relative /api/v1 path, the CSRF token in the header', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    setCsrfCookie('token-from-cookie');
    api.on('POST', '/tasks/:taskId/attachments', (call) => json(stored(call), 201));

    const saved = await uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file());

    expect(saved.fileName).toBe('화면 설계.png');
    expect(uploads.requests).toHaveLength(1);
    const [request] = uploads.requests;
    expect(request?.method).toBe('POST');
    expect(request?.url).toBe(`/api/v1/tasks/${TASK_ID}/attachments`);
    expect(request?.headers.get(CSRF_HEADER_NAME)).toBe('token-from-cookie');
    // The token travels in the header only: no `_csrf` form field, no query parameter (D-012a).
    expect([...(request?.body?.keys() ?? [])]).toEqual(['file']);
    expect(api.callsTo('POST', '/tasks/:taskId/attachments')[0]?.query.toString()).toBe('');
    expect(request?.file?.name).toBe('화면 설계.png');
    expect(request?.file?.size).toBe(2048);
    // A token already existed: none was fetched.
    expect(api.callsTo('GET', '/auth/csrf')).toHaveLength(0);
  });

  it('fetches a CSRF token first when the cookie holds none', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    api.on('POST', '/comments/:commentId/attachments', (call) => json({ ...stored(call), commentId: COMMENT_ID }, 201));

    const saved = await uploadFile('/comments/{commentId}/attachments', { commentId: COMMENT_ID }, file('메모.txt'));

    expect(saved.commentId).toBe(COMMENT_ID);
    expect(api.callsTo('GET', '/auth/csrf')).toHaveLength(1);
    expect(uploads.requests[0]?.url).toBe(`/api/v1/comments/${COMMENT_ID}/attachments`);
    expect(uploads.requests[0]?.headers.get(CSRF_HEADER_NAME)).toBe(api.lastCsrfToken);
  });

  it('after 403 CSRF_INVALID gets a new token and sends the file once more', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    setCsrfCookie('stale-token');
    api.on('POST', '/tasks/:taskId/attachments', (call) =>
      call.headers.get(CSRF_HEADER_NAME) === 'stale-token'
        ? problem(403, 'CSRF_INVALID')
        : json(stored(call), 201),
    );

    const saved = await uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file());

    expect(saved.fileName).toBe('화면 설계.png');
    expect(uploads.requests.map((request) => request.headers.get(CSRF_HEADER_NAME))).toEqual([
      'stale-token',
      api.lastCsrfToken,
    ]);
    expect(uploads.requests[1]?.file?.size).toBe(2048);
  });

  it('gives up after the second CSRF_INVALID — exactly one retry, never a loop', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    setCsrfCookie('stale-token');
    api.on('POST', '/tasks/:taskId/attachments', problem(403, 'CSRF_INVALID'));

    const failure = await uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file()).catch(
      (error: unknown) => error,
    );

    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('CSRF_INVALID');
    expect(uploads.requests).toHaveLength(2);
    expect(api.callsTo('GET', '/auth/csrf')).toHaveLength(1);
  });

  it('reports the bytes sent as the upload goes', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    setCsrfCookie('token');
    api.on('POST', '/tasks/:taskId/attachments', (call) => json(stored(call), 201));
    uploads.hold();
    const seen: string[] = [];

    const pending = uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file('a.png', 1000), {
      onProgress: ({ loaded, total }) => seen.push(`${loaded}/${total}`),
    });
    await waitForRequest(uploads);
    uploads.progress(0.25);
    uploads.progress(0.5);
    await uploads.release();
    await pending;

    expect(seen).toEqual(['250/1000', '500/1000', '1000/1000']);
  });

  it('cancels: aborts the request, rejects with UploadCancelledError and ignores the answer', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    setCsrfCookie('token');
    api.on('POST', '/tasks/:taskId/attachments', (call) => json(stored(call), 201));
    uploads.hold();
    const controller = new AbortController();

    const pending = uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file(), {
      signal: controller.signal,
    }).catch((error: unknown) => error);
    await waitForRequest(uploads);
    controller.abort();
    const failure = await pending;
    await uploads.release();

    expect(isUploadCancelled(failure)).toBe(true);
    expect(uploads.requests[0]?.aborted).toBe(true);
    // The held answer was never asked for: the server saw no upload.
    expect(api.callsTo('POST', '/tasks/:taskId/attachments')).toHaveLength(0);
  });

  it('sends nothing when the signal is aborted already', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    setCsrfCookie('token');
    const controller = new AbortController();
    controller.abort();

    const failure = await uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file(), {
      signal: controller.signal,
    }).catch((error: unknown) => error);

    expect(isUploadCancelled(failure)).toBe(true);
    expect(uploads.requests).toHaveLength(0);
  });

  it('turns a problem answer into ApiError like the API client (code, field errors, trace id)', async () => {
    const api = installFakeApi();
    installFakeUploads(api);
    setCsrfCookie('token');
    api.on(
      'POST',
      '/tasks/:taskId/attachments',
      problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: 'file', code: 'REQUIRED', message: 'file is empty' }],
        traceId: 'trace-upload-1',
      }),
    );

    const failure = await uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file('빈 파일.txt', 0)).catch(
      (error: unknown) => error,
    );

    expect(failure).toBeInstanceOf(ApiError);
    expect(failure).toMatchObject({
      status: 400,
      code: 'VALIDATION_FAILED',
      fieldErrors: [{ field: 'file', code: 'REQUIRED', message: 'file is empty' }],
      traceId: 'trace-upload-1',
    });
  });

  it('keeps the status of an error answer that is not a problem (a proxy page for 413)', async () => {
    const api = installFakeApi();
    installFakeUploads(api);
    setCsrfCookie('token');
    api.on(
      'POST',
      '/tasks/:taskId/attachments',
      () => new Response('<html>413 Request Entity Too Large</html>', { status: 413, headers: { 'Content-Type': 'text/html' } }),
    );

    const failure = await uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file()).catch(
      (error: unknown) => error,
    );

    expect(failure).toBeInstanceOf(ApiError);
    expect(failure).toMatchObject({ status: 413, code: null });
  });

  it('rejects like fetch (TypeError → "network") when no HTTP answer arrives', async () => {
    const api = installFakeApi();
    installFakeUploads(api);
    setCsrfCookie('token');
    api.on('POST', '/tasks/:taskId/attachments', () => {
      throw new TypeError('connection reset');
    });

    const failure = await uploadFile('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file()).catch(
      (error: unknown) => error,
    );

    expect(failure).toBeInstanceOf(TypeError);
    expect(describeError(failure).message).toBe('apiErrors:network');
  });

  it('encodes path parameters', async () => {
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    setCsrfCookie('token');
    api.on('POST', '/tasks/:taskId/attachments', problem(404, 'RESOURCE_NOT_FOUND'));

    await uploadFile('/tasks/{taskId}/attachments', { taskId: 'a/b?c' }, file()).catch(() => undefined);

    expect(uploads.requests[0]?.url).toBe('/api/v1/tasks/a%2Fb%3Fc/attachments');
  });
});

/** The transport opens the XHR after an `await` (the CSRF token check): wait until the request exists. */

describe("uploadFile — the CSRF cookie name follows the API client's rule (P8-T26)", () => {
  afterEach(clearCsrfCookies);

  /** A page load: fresh modules, so the upload's client has learned no cookie name yet. */
  async function pageLoad() {
    vi.resetModules();
    return (await import('@/api/upload')).uploadFile;
  }

  function acceptOnlyTheIssuedToken(api: ReturnType<typeof installFakeApi>) {
    api.on('POST', '/tasks/:taskId/attachments', (call) =>
      call.headers.get(CSRF_HEADER_NAME) === api.lastCsrfToken ? json(stored(call), 201) : problem(403, 'CSRF_INVALID'),
    );
  }

  it('sends the `__Host-XSRF-TOKEN` value when only that cookie exists (production)', async () => {
    const upload = await pageLoad();
    const api = installFakeApi();
    api.csrfCookieName = HOST_CSRF_COOKIE_NAME;
    const uploads = installFakeUploads(api);
    plantCsrfCookie(HOST_CSRF_COOKIE_NAME, 'host-token');
    api.on('POST', '/tasks/:taskId/attachments', (call) => json(stored(call), 201));

    await upload('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file());

    expect(uploads.requests.map((request) => request.headers.get(CSRF_HEADER_NAME))).toEqual(['host-token']);
    expect(api.callsTo('GET', '/auth/csrf')).toHaveLength(0);
  });

  it('beside a stale `__Host-` cookie (development) retries with the refreshed `XSRF-TOKEN`', async () => {
    const upload = await pageLoad();
    const api = installFakeApi();
    const uploads = installFakeUploads(api);
    plantCsrfCookie(HOST_CSRF_COOKIE_NAME, 'stale-host-token');
    acceptOnlyTheIssuedToken(api);

    await upload('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file());

    expect(uploads.requests.map((request) => request.headers.get(CSRF_HEADER_NAME))).toEqual([
      'stale-host-token',
      'csrf-token-1',
    ]);
  });

  // P8-FIX-B10 (review R5): a stale `__Host-` cookie is read before a planted plain one even with nothing learned —
  // this case proves the read order and the retry, not the learned name (the next case does).
  it('beside a planted `XSRF-TOKEN` and a stale `__Host-` cookie (production) reads `__Host-` first and retries with the refreshed `__Host-` token', async () => {
    const upload = await pageLoad();
    const api = installFakeApi();
    api.csrfCookieName = HOST_CSRF_COOKIE_NAME;
    const uploads = installFakeUploads(api);
    plantCsrfCookie(HOST_CSRF_COOKIE_NAME, 'stale-host-token');
    plantCsrfCookie(PLAIN_CSRF_COOKIE_NAME, 'planted-token');
    acceptOnlyTheIssuedToken(api);

    await upload('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file());

    expect(uploads.requests.map((request) => request.headers.get(CSRF_HEADER_NAME))).toEqual([
      'stale-host-token',
      'csrf-token-1',
    ]);
  });

  it('never sends a planted `XSRF-TOKEN` once the refresh matched `__Host-`, even after the `__Host-` cookie was emptied (production)', async () => {
    const upload = await pageLoad();
    const api = installFakeApi();
    api.csrfCookieName = HOST_CSRF_COOKIE_NAME;
    const uploads = installFakeUploads(api);
    plantCsrfCookie(HOST_CSRF_COOKIE_NAME, 'stale-host-token');
    plantCsrfCookie(PLAIN_CSRF_COOKIE_NAME, 'planted-token');
    acceptOnlyTheIssuedToken(api);

    // The retry's refresh answers the token the `__Host-` cookie now holds: that name is learned.
    await upload('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file());
    // Spring empties the cookie when it clears the token: the planted plain cookie must not stand in for it.
    plantCsrfCookie(HOST_CSRF_COOKIE_NAME, '');
    await upload('/tasks/{taskId}/attachments', { taskId: TASK_ID }, file());

    expect(uploads.requests.map((request) => request.headers.get(CSRF_HEADER_NAME))).toEqual([
      'stale-host-token',
      'csrf-token-1',
      'csrf-token-2',
    ]);
    expect(api.callsTo('GET', '/auth/csrf')).toHaveLength(2);
  });
});

async function waitForRequest(uploads: ReturnType<typeof installFakeUploads>): Promise<void> {
  for (let attempt = 0; attempt < 50 && uploads.requests.length === 0; attempt += 1) {
    await new Promise((resolve) => setTimeout(resolve, 0));
  }
  expect(uploads.requests.length).toBeGreaterThan(0);
}
