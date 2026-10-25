import type { Middleware } from 'openapi-fetch';

import type { components } from './generated/schema';

/** Stable error codes; the contract's `ErrorCode` enum is the source of truth (decision-log D-010, D-028). */
export type ErrorCode = components['schemas']['ErrorCode'];

/** Stable per-field codes (`fieldErrors[].code`), also from the contract. */
export type FieldErrorCode = components['schemas']['FieldErrorCode'];

/** `field` is `null` for an error about the whole request body rather than one field. */
export type ApiFieldError = components['schemas']['FieldError'];

export interface ApiErrorInit {
  status: number;
  code?: ErrorCode | null;
  title?: string | null;
  detail?: string | null;
  fieldErrors?: readonly ApiFieldError[];
  traceId?: string | null;
  currentVersion?: number | null;
  retryAfterSeconds?: number | null;
  /** When the response arrived; anchors {@link ApiError.retryAt}. Defaults to now. */
  receivedAt?: number;
}

/**
 * Every non-2xx API response, normalised from an RFC 9457 problem body with the
 * TaskFlow extensions `code`, `fieldErrors`, `traceId` and `currentVersion` (D-010).
 *
 * UI text comes from translating `code` / `fieldErrors[].code`. `title`, `detail` and
 * `fieldErrors[].message` are developer-facing (contract `Problem`) and are kept for logs only.
 */
export class ApiError extends Error {
  override readonly name = 'ApiError';
  readonly status: number;
  /**
   * `null` when the body is not a TaskFlow problem (e.g. an HTML error page from a proxy).
   * The backend enum is kept equal to the contract by tests (D-028); during a deploy a
   * newer server could still send an unknown code, so UI lookups need a fallback message.
   */
  readonly code: ErrorCode | null;
  /** Developer-facing summary (English); not for display. */
  readonly title: string | null;
  /** Developer-facing detail; not for display. */
  readonly detail: string | null;
  readonly fieldErrors: readonly ApiFieldError[];
  readonly traceId: string | null;
  /** Server-side `version` reported with 409 `VERSION_CONFLICT` (D-009). */
  readonly currentVersion: number | null;
  /** Seconds until a retry is allowed, from the `Retry-After` header of 429 `RATE_LIMITED` (D-012, D-031). */
  readonly retryAfterSeconds: number | null;
  /**
   * The moment a retry is allowed, fixed when the response arrived — so a message naming it does not drift each
   * time the screen re-renders.
   */
  readonly retryAt: Date | null;

  constructor(init: ApiErrorInit) {
    super(init.detail ?? init.title ?? `HTTP ${init.status}`);
    this.status = init.status;
    this.code = init.code ?? null;
    this.title = init.title ?? null;
    this.detail = init.detail ?? null;
    this.fieldErrors = init.fieldErrors ?? [];
    this.traceId = init.traceId ?? null;
    this.currentVersion = init.currentVersion ?? null;
    this.retryAfterSeconds = init.retryAfterSeconds ?? null;
    this.retryAt =
      this.retryAfterSeconds === null
        ? null
        : new Date((init.receivedAt ?? Date.now()) + this.retryAfterSeconds * 1000);
  }
}

/** Narrows an unknown thrown value to an API error, optionally with a specific code. */
export function isApiError(error: unknown, code?: ErrorCode): error is ApiError {
  return error instanceof ApiError && (code === undefined || error.code === code);
}

/**
 * The session is missing or expired: any 401 except a failed sign-in (`INVALID_CREDENTIALS`), which is an answer
 * about the submitted credentials, not about the session (contract `Unauthorized`).
 */
export function isAuthenticationRequired(error: unknown): boolean {
  return error instanceof ApiError && error.status === 401 && error.code !== 'INVALID_CREDENTIALS';
}

/**
 * RFC 9110 `Retry-After`: delay-seconds (what TaskFlow sends) or an HTTP-date. Whole seconds from `now`, or `null`
 * when the header is absent or unreadable.
 */
export function parseRetryAfter(value: string | null, now: number = Date.now()): number | null {
  if (value === null) {
    return null;
  }
  const trimmed = value.trim();
  if (/^\d+$/.test(trimmed)) {
    return Number(trimmed);
  }
  // Every HTTP-date form names the day and month in letters; `Date.parse` alone also accepts junk such as "-5".
  if (!/[A-Za-z]{3}/.test(trimmed)) {
    return null;
  }
  const at = Date.parse(trimmed);
  return Number.isNaN(at) ? null : Math.max(0, Math.ceil((at - now) / 1000));
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function stringOrNull(value: unknown): string | null {
  return typeof value === 'string' ? value : null;
}

/** Keeps well-formed entries only; a malformed entry must not break the error screen. */
function toFieldErrors(value: unknown): ApiFieldError[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.flatMap((item: unknown): ApiFieldError[] => {
    if (!isRecord(item)) {
      return [];
    }
    const { field, code, message } = item;
    if ((typeof field !== 'string' && field !== null) || typeof code !== 'string' || typeof message !== 'string') {
      return [];
    }
    // Same caveat as `ApiError.code`: an unknown code from a newer server needs a fallback message.
    return [{ field, code: code as FieldErrorCode, message }];
  });
}

async function readJsonBody(response: Response): Promise<unknown> {
  const contentType = response.headers.get('Content-Type') ?? '';
  if (!/[/+]json\b/i.test(contentType)) {
    return null;
  }
  try {
    return JSON.parse(await response.clone().text()) as unknown;
  } catch {
    return null;
  }
}

/** Builds an {@link ApiError} from any error response; never throws itself. */
export async function toApiError(response: Response, receivedAt: number = Date.now()): Promise<ApiError> {
  const retryAfterSeconds = parseRetryAfter(response.headers.get('Retry-After'), receivedAt);
  const body = await readJsonBody(response);
  if (!isRecord(body)) {
    return new ApiError({
      status: response.status,
      title: response.statusText || null,
      retryAfterSeconds,
      receivedAt,
    });
  }
  return new ApiError({
    // The HTTP status is authoritative even if the body disagrees.
    status: response.status,
    code: typeof body['code'] === 'string' ? (body['code'] as ErrorCode) : null,
    title: stringOrNull(body['title']),
    detail: stringOrNull(body['detail']),
    fieldErrors: toFieldErrors(body['fieldErrors']),
    traceId: stringOrNull(body['traceId']),
    currentVersion: typeof body['currentVersion'] === 'number' ? body['currentVersion'] : null,
    retryAfterSeconds,
    receivedAt,
  });
}

/**
 * Turns every non-2xx response into a thrown {@link ApiError}, so callers (and
 * TanStack Query) get a rejected promise instead of openapi-fetch's `{ error }` object.
 */
export const problemMiddleware: Middleware = {
  async onResponse({ response }) {
    if (!response.ok) {
      throw await toApiError(response);
    }
    return undefined;
  },
};
