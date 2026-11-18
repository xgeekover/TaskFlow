import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { useErrorText } from '@/components/use-error-text';
import { LIMITS } from '@/lib/limits';

/** Why an upload did not happen: the screen's own size check, or what the request threw. */
export type UploadFailure = { kind: 'tooLarge' } | { kind: 'error'; error: unknown };

export interface UploadFailureText {
  message: string;
  /** For unexpected server errors only, so they can be reported (requirements §7.1). */
  traceId: string | null;
}

type ReasonKey =
  | 'upload.errors.tooLarge'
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
 * The reason in this screen's words for the refusals SCR-15 names — 413 size, 415 type, 400 empty file or unusable
 * name, 422 count limit or workspace storage (one text names both — the screen does not read `detail`, D-092) — and the
 * other answers an upload can get; `null` leaves the error code's own message (e.g. 429 `RATE_LIMITED`, D-093).
 * A 413 is "too large" even without a problem body (a proxy may answer it before the application does).
 */
export function uploadReasonKey(error: unknown, target: 'task' | 'comment'): ReasonKey | null {
  if (!isApiError(error)) {
    return null;
  }
  if (error.status === 413) {
    return 'upload.errors.tooLarge';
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

/**
 * "'name' could not be uploaded. <reason>" — every refusal names the file, since several files may be on their way at
 * once (SCR-15). Network failures and the remaining codes keep the shared error text.
 */
export function useUploadFailureText(target: 'task' | 'comment') {
  const { t } = useTranslation('attachment');
  const errorText = useErrorText();
  return useCallback(
    (failure: UploadFailure, fileName: string): UploadFailureText => {
      if (failure.kind === 'tooLarge') {
        return {
          message: t('upload.failed', { name: fileName, reason: t('upload.errors.tooLarge', LIMITS) }),
          traceId: null,
        };
      }
      const key = uploadReasonKey(failure.error, target);
      const fallback = errorText(failure.error);
      return {
        message: t('upload.failed', { name: fileName, reason: key ? t(key, LIMITS) : fallback.message }),
        traceId: key ? null : fallback.traceId,
      };
    },
    [t, errorText, target],
  );
}
