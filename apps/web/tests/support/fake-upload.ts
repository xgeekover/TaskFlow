import { vi } from 'vitest';

import type { ApiCall, FakeApi } from './fake-api';

const API_PREFIX = '/api/v1';

/** One request the app sent through `XMLHttpRequest` (the upload transport — `src/api/upload.ts`). */
export interface UploadRequest {
  method: string;
  /** As the app passed it to `open()` — relative, e.g. `/api/v1/tasks/…/attachments`. */
  url: string;
  headers: Headers;
  body: FormData | null;
  /** The `file` part of the body. */
  file: File | null;
  /** `abort()` was called before the answer arrived. */
  aborted: boolean;
  /** The answer (or a network failure) was delivered. */
  settled: boolean;
}

export interface FakeUploads {
  /** Every request, oldest first. */
  readonly requests: UploadRequest[];
  /** Keeps every answer back until {@link release} — to look at the progress and the cancel button meanwhile. */
  hold(): void;
  /** Lets the held requests (and later ones) get their answers; resolves once they are delivered. */
  release(): Promise<void>;
  /** Reports upload progress on every request still waiting: `fraction` (0–1) of its file's size sent. */
  progress(fraction: number): void;
}

type Handler<E extends Event = Event> = ((event: E) => void) | null;

/**
 * `XMLHttpRequest` as far as the upload transport uses it, answered by the FakeApi's routes (`api.handle`), so an
 * upload is registered and asserted like any other request (`api.on('POST', '/tasks/:taskId/attachments', …)`,
 * `api.callsTo(…)`). Events are delivered asynchronously, as a browser does. A handler that throws is a network
 * failure (`onerror`).
 */
export function installFakeUploads(api: FakeApi): FakeUploads {
  const requests: UploadRequest[] = [];
  const live = new Set<FakeXMLHttpRequest>();
  let gate: Promise<void> | null = null;
  let open: (() => void) | null = null;
  const delivered: Promise<void>[] = [];

  class FakeXMLHttpRequest {
    static readonly UNSENT = 0;
    static readonly OPENED = 1;
    static readonly DONE = 4;

    readyState = 0;
    status = 0;
    statusText = '';
    responseText = '';
    onload: Handler = null;
    onerror: Handler = null;
    onabort: Handler = null;
    onloadend: Handler = null;
    readonly upload: { onprogress: Handler<ProgressEvent> } = { onprogress: null };

    private method = '';
    private url = '';
    private readonly requestHeaders = new Headers();
    private responseHeaders = new Headers();
    private record: UploadRequest | null = null;

    open(method: string, url: string): void {
      this.method = method.toUpperCase();
      this.url = url;
      this.readyState = FakeXMLHttpRequest.OPENED;
    }

    setRequestHeader(name: string, value: string): void {
      this.requestHeaders.append(name, value);
    }

    getAllResponseHeaders(): string {
      return [...this.responseHeaders].map(([name, value]) => `${name}: ${value}\r\n`).join('');
    }

    getResponseHeader(name: string): string | null {
      return this.responseHeaders.get(name);
    }

    send(body: unknown = null): void {
      const form = body instanceof FormData ? body : null;
      const part = form?.get('file');
      const record: UploadRequest = {
        method: this.method,
        url: this.url,
        headers: new Headers(this.requestHeaders),
        body: form,
        file: part instanceof File ? part : null,
        aborted: false,
        settled: false,
      };
      this.record = record;
      requests.push(record);
      live.add(this);
      delivered.push(this.answer(record));
    }

    abort(): void {
      const record = this.record;
      if (!record || record.settled || record.aborted) {
        return;
      }
      record.aborted = true;
      live.delete(this);
      this.readyState = FakeXMLHttpRequest.DONE;
      this.status = 0;
      this.onabort?.(new ProgressEvent('abort'));
      this.onloadend?.(new ProgressEvent('loadend'));
    }

    /** Reports `fraction` of the file as sent (what a browser does while the body goes out). */
    report(fraction: number): void {
      const total = this.record?.file?.size ?? 0;
      this.upload.onprogress?.(
        new ProgressEvent('progress', { lengthComputable: true, loaded: Math.round(total * fraction), total }),
      );
    }

    private async answer(record: UploadRequest): Promise<void> {
      // Nothing is delivered synchronously from `send()`.
      await Promise.resolve();
      if (gate) {
        await gate;
      }
      if (record.aborted) {
        return;
      }
      this.report(1);
      const url = new URL(this.url, window.location.href);
      const call: ApiCall = {
        method: this.method,
        path: url.pathname.startsWith(API_PREFIX) ? url.pathname.slice(API_PREFIX.length) : url.pathname,
        query: url.searchParams,
        headers: new Headers(this.requestHeaders),
        body: record.body,
      };
      let response: Response;
      try {
        response = await api.handle(call);
      } catch {
        if (record.aborted) {
          return;
        }
        record.settled = true;
        live.delete(this);
        this.readyState = FakeXMLHttpRequest.DONE;
        this.onerror?.(new ProgressEvent('error'));
        this.onloadend?.(new ProgressEvent('loadend'));
        return;
      }
      const text = await response.text();
      if (record.aborted) {
        return;
      }
      record.settled = true;
      live.delete(this);
      this.status = response.status;
      this.statusText = response.statusText;
      this.responseHeaders = new Headers(response.headers);
      this.responseText = text;
      this.readyState = FakeXMLHttpRequest.DONE;
      this.onload?.(new ProgressEvent('load'));
      this.onloadend?.(new ProgressEvent('loadend'));
    }
  }

  vi.stubGlobal('XMLHttpRequest', FakeXMLHttpRequest);

  return {
    requests,
    hold() {
      gate ??= new Promise<void>((resolve) => {
        open = resolve;
      });
    },
    async release() {
      open?.();
      open = null;
      gate = null;
      await Promise.all(delivered);
    },
    progress(fraction) {
      for (const xhr of live) {
        xhr.report(fraction);
      }
    },
  };
}
