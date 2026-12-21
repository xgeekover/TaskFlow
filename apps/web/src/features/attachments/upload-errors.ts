import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { LIMITS } from '@/lib/limits';

/**
 * Why an upload did not happen, with the value it was judged against (D-149): the screen's own checks before sending —
 * above the effective per-file limit, or more than the workspace quota has left (user decision OQ2) — or what the
 * request threw. For a thrown error, `maxBytes` is the last effective per-file limit the screen knew (`null` when it
 * knew none), so a server 413 can still name it.
 */
export type UploadFailure =
  | { kind: 'tooLarge'; maxBytes: number }
  | { kind: 'overQuota'; remainingBytes: number }
  | { kind: 'error'; error: unknown; maxBytes: number | null };

export interface UploadFailureText {
  message: string;
  /** For unexpected server errors only, so they can be reported (requirements §7.1). */
  traceId: string | null;
}

type ReasonKey =
  | 'upload.errors.typeNotAllowed'
  | 'upload.errors.empty'
  | 'upload.errors.badName'
  | 'upload.errors.malformed'
  | 'upload.errors.taskLimit'
  | 'upload.errors.commentLimit'
  | 'upload.errors.commentDeleted'
  | 'upload.errors.accessDenied'
  | 'upload.errors.notFound';

/**
 * The reason in this screen's words for the refusals SCR-15 names — 415 type, 400 empty file or unusable name, 422
 * count limit or workspace storage (one text names both — the screen does not read `detail`, D-092) — and the other
 * answers an upload can get; `null` leaves the error code's own message (e.g. 429 `RATE_LIMITED`, D-093).
 *
 * A 413 has no key here (`null`): its text names the per-file limit that applies (D-149), which a key alone cannot
 * carry. Callers handle 413 first with `useSizeFailureReason` — "too large" even without a problem body, since a proxy
 * may answer it before the application does (`isTooLargeAnswer`).
 */
export function uploadReasonKey(error: unknown, target: 'task' | 'comment'): ReasonKey | null {
  if (!isApiError(error) || isTooLargeAnswer(error)) {
    return null;
  }
  switch (error.code) {
    case 'FILE_TYPE_NOT_ALLOWED':
      return 'upload.errors.typeNotAllowed';
    case 'VALIDATION_FAILED': {
      const fileError = error.fieldErrors.find((fieldError) => fieldError.field === 'file');
      if (fileError?.code === 'REQUIRED') {
        return 'upload.errors.empty';
      }
      return fileError?.code === 'INVALID_VALUE' ? 'upload.errors.badName' : null;
    }
    case 'MALFORMED_REQUEST':
      return 'upload.errors.malformed';
    case 'LIMIT_EXCEEDED':
      return target === 'task' ? 'upload.errors.taskLimit' : 'upload.errors.commentLimit';
    case 'COMMENT_DELETED':
      return 'upload.errors.commentDeleted';
    case 'ACCESS_DENIED':
      return 'upload.errors.accessDenied';
    case 'RESOURCE_NOT_FOUND':
      return 'upload.errors.notFound';
    default:
      return null;
  }
}

/** A server answer that says the file was too large (413 — also from a proxy, without a problem body). */
export function isTooLargeAnswer(error: unknown): boolean {
  return isApiError(error) && error.status === 413;
}

/**
 * The size refusals in this screen's words, each with the value it was judged against, formatted for the UI language:
 * "too large" names the effective per-file limit (or, when the screen knew none — the limits could not be read — says
 * so without a number), "over the quota" names what the workspace has left. `null` for any other failure.
 */
export function useSizeFailureReason(): (failure: UploadFailure) => string | null {
  const { t } = useTranslation('attachment');
  const { fileSize } = useFormatters();
  return useCallback(
    (failure: UploadFailure) => {
      if (failure.kind === 'overQuota') {
        return t('upload.errors.overQuota', { remaining: fileSize(failure.remainingBytes) });
      }
      if (failure.kind === 'error' && !isTooLargeAnswer(failure.error)) {
        return null;
      }
      return failure.maxBytes === null
        ? t('upload.errors.tooLargeUnknown')
        : t('upload.errors.tooLarge', { size: fileSize(failure.maxBytes) });
    },
    [t, fileSize],
  );
}

/**
 * "'name' could not be uploaded. <reason>" — every refusal names the file, since several files may be on their way at
 * once (SCR-15). Network failures and the remaining codes keep the shared error text.
 */
export function useUploadFailureText(target: 'task' | 'comment') {
  const { t } = useTranslation('attachment');
  const errorText = useErrorText();
  const sizeReason = useSizeFailureReason();
  return useCallback(
    (failure: UploadFailure, fileName: string): UploadFailureText => {
      const size = sizeReason(failure);
      if (size !== null || failure.kind !== 'error') {
        // A size refusal (the screen's own or a 413): its text names the value it was judged against.
        return { message: t('upload.failed', { name: fileName, reason: size ?? '' }), traceId: null };
      }
      const key = uploadReasonKey(failure.error, target);
      const fallback = errorText(failure.error);
      return {
        message: t('upload.failed', { name: fileName, reason: key ? t(key, LIMITS) : fallback.message }),
        traceId: key ? null : fallback.traceId,
      };
    },
    [t, errorText, target, sizeReason],
  );
}
