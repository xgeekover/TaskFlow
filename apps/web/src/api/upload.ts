import { api, API_BASE_URL } from './client';
import { CSRF_COOKIE_NAME, CSRF_HEADER_NAME, readCookie } from './csrf';
import { type ApiError, toApiError } from './errors';
import type { paths } from './generated/schema';

/**
 * File uploads (contract `uploadTaskAttachment`, `uploadCommentAttachment` — `multipart/form-data` with one `file`
 * part). `fetch` reports no upload progress, so these few requests go through `XMLHttpRequest` instead of the
 * openapi-fetch client — with the same rules as that client (`./client.ts`, `./csrf.ts`):
 * - the same-origin relative path `/api/v1/…` only (D-012), cookies sent as for any same-origin request;
 * - the CSRF token in the `X-XSRF-TOKEN` **header** only, never a form field or the query (D-012a — the server ignores
 *   `_csrf` in a multipart body); a token is fetched first when the cookie has none, and a 403 `CSRF_INVALID` gets a
 *   new token and **one** more attempt;
 * - every error status becomes an {@link ApiError} built from the problem body exactly like the client does, so a 401
 *   ends the session through the global mutation error handler (the upload runs inside a TanStack mutation).
 */

type MultipartPost = { requestBody: { content: { 'multipart/form-data': unknown } } };

/** The contract operations that take a `multipart/form-data` body — the two attachment uploads. */
export type UploadPath = {
  [P in keyof paths]: paths[P]['post'] extends MultipartPost ? P : never;
}[keyof paths];

/** The path parameters of an upload, e.g. `{ taskId }`. */
export type UploadPathParams<P extends UploadPath> = paths[P]['post'] extends { parameters: { path: infer Params } }
  ? Params
  : never;

/** What a successful (201) upload returns — the stored attachment. */
export type UploadResult<P extends UploadPath> = paths[P]['post'] extends {
  responses: { 201: { content: { 'application/json': infer Body } } };
}
  ? Body
  : never;

export interface UploadProgress {
  /** Bytes of the request body sent so far (the multipart envelope included, so a little more than the file). */
  loaded: number;
  total: number;
}

export interface UploadOptions {
  /** Aborting it cancels the upload; the promise then rejects with {@link UploadCancelledError}. */
  signal?: AbortSignal;
  /** Called as the browser sends the body; a retried attempt (new CSRF token) starts from zero again. */
  onProgress?: (progress: UploadProgress) => void;
}

/** The upload was cancelled before an answer arrived. Not an error of the server, so no message names a reason. */
export class UploadCancelledError extends Error {
  override readonly name = 'UploadCancelledError';

  constructor() {
    super('The upload was cancelled.');
  }
}

export function isUploadCancelled(error: unknown): error is UploadCancelledError {
  return error instanceof UploadCancelledError;
}

interface Answer {
  status: number;
  statusText: string;
  headers: Headers;
  body: string;
}

/** `getAllResponseHeaders()` → `Headers`; a malformed line is skipped rather than failing the whole answer. */
function parseHeaders(raw: string): Headers {
  const headers = new Headers();
  for (const line of raw.split(/\r?\n/)) {
    const separator = line.indexOf(':');
    if (separator > 0) {
      try {
        headers.append(line.slice(0, separator).trim(), line.slice(separator + 1).trim());
      } catch {
        // An invalid header name or value: not one this client reads.
      }
    }
  }
  return headers;
}

function csrfToken(): string | null {
  // An empty value is what Spring writes when it clears the cookie; it is not a token.
  return readCookie(CSRF_COOKIE_NAME) || null;
}

function substitute(template: string, params: Record<string, string>): string {
  return template.replace(/\{(\w+)\}/g, (_, name: string) => {
    const value = params[name];
    if (value === undefined) {
      throw new Error(`Missing path parameter "${name}" for ${template}`);
    }
    return encodeURIComponent(value);
  });
}

/** One attempt: the file as the `file` part (its own name), the token in the header. */
function send(url: string, file: File, token: string | null, { signal, onProgress }: UploadOptions): Promise<Answer> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new UploadCancelledError());
      return;
    }
    const xhr = new XMLHttpRequest();
    const cancel = () => xhr.abort();
    xhr.open('POST', url);
    xhr.setRequestHeader('Accept', 'application/json');
    if (token) {
      xhr.setRequestHeader(CSRF_HEADER_NAME, token);
    }
    // Upload listeners must exist before `send()`, or the browser reports no progress.
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) {
        onProgress?.({ loaded: event.loaded, total: event.total });
      }
    };
    xhr.onload = () =>
      resolve({
        status: xhr.status,
        statusText: xhr.statusText,
        headers: parseHeaders(xhr.getAllResponseHeaders()),
        body: xhr.responseText,
      });
    // Like a rejected `fetch`: no HTTP answer at all (the error messages call it a network failure).
    xhr.onerror = () => reject(new TypeError('Failed to upload (network error)'));
    xhr.onabort = () => reject(new UploadCancelledError());
    xhr.onloadend = () => signal?.removeEventListener('abort', cancel);
    signal?.addEventListener('abort', cancel, { once: true });
    const body = new FormData();
    body.append('file', file, file.name);
    xhr.send(body);
  });
}

function toResponse(answer: Answer): Response {
  return new Response(answer.body === '' ? null : answer.body, {
    status: answer.status,
    statusText: answer.statusText,
    headers: answer.headers,
  });
}

function isSuccess(answer: Answer): boolean {
  return answer.status >= 200 && answer.status < 300;
}

/**
 * Uploads one file to a multipart operation of the contract, e.g.
 * `uploadFile('/tasks/{taskId}/attachments', { taskId }, file, { signal, onProgress })`.
 *
 * @throws {ApiError} for every error status (problem body as the API client reads it)
 * @throws {UploadCancelledError} when `signal` aborted it
 * @throws {TypeError} when no HTTP answer arrived (network failure)
 */
export async function uploadFile<P extends UploadPath>(
  path: P,
  params: UploadPathParams<P>,
  file: File,
  options: UploadOptions = {},
): Promise<UploadResult<P>> {
  const url = `${API_BASE_URL}${substitute(path, params as Record<string, string>)}`;
  // A token cookie must exist before a state-changing request (start-up bootstrap still running or failed).
  if (!csrfToken()) {
    await api.csrf.ensure().catch(() => undefined);
  }
  let answer = await send(url, file, csrfToken(), options);
  let error: ApiError | null = isSuccess(answer) ? null : await toApiError(toResponse(answer));
  if (error?.status === 403 && error.code === 'CSRF_INVALID') {
    // Exactly one more attempt with a new token; whatever it answers is final (no loop).
    const refreshed = await api.csrf.refresh().then(
      () => true,
      () => false,
    );
    const token = csrfToken();
    if (refreshed && token) {
      answer = await send(url, file, token, options);
      error = isSuccess(answer) ? null : await toApiError(toResponse(answer));
    }
  }
  if (error) {
    throw error;
  }
  try {
    return JSON.parse(answer.body) as UploadResult<P>;
  } catch {
    throw new Error('The API returned no response body where the contract promises one.');
  }
}
