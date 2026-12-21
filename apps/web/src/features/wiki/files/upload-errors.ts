import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import {
  type UploadFailure,
  type UploadFailureText,
  uploadReasonKey,
  useSizeFailureReason,
} from '@/features/attachments/upload-errors';
import { useErrorText } from '@/components/use-error-text';
import { LIMITS } from '@/lib/limits';

/**
 * The reason a wiki upload was refused, in the task attachments' words where the rule is the same (ADR-013 §3.8 — the
 * file rules belong to attachment): 415 type with the format guidance, 400 empty file or unusable name, a broken
 * request. A 413 is not mapped here (`null`): `useSizeFailureReason` names the per-file limit for it (D-149). Two answers mean something else on a wiki page and get the wiki's own text: 422 `LIMIT_EXCEEDED` (100
 * files per page or the workspace storage shared with task attachments — one text names both, the screen does not
 * read `detail`, D-092) and 404 (the page went to the trash meanwhile). `null` leaves the error code's own message.
 */
export type WikiUploadReason =
  | { ns: 'wiki'; key: 'files.errors.limit' | 'files.errors.pageGone' }
  | { ns: 'attachment'; key: NonNullable<ReturnType<typeof uploadReasonKey>> };

/**
 * The two codes whose attachments text names a task or a comment are intercepted here, before the attachments mapping
 * sees them: `LIMIT_EXCEEDED` (its text depends on the target) and `RESOURCE_NOT_FOUND` ("task or comment not found").
 * Only then is the fixed `'task'` target below harmless — every code the mapping is left with reads the same for any
 * target. A unit test pins this (W12 review R10): if the attachments mapping gains another target-dependent code, the
 * test fails until the wiki intercepts that code too.
 */
export function wikiUploadReason(error: unknown): WikiUploadReason | null {
  if (isApiError(error, 'LIMIT_EXCEEDED')) {
    return { ns: 'wiki', key: 'files.errors.limit' };
  }
  if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
    return { ns: 'wiki', key: 'files.errors.pageGone' };
  }
  const key = uploadReasonKey(error, 'task');
  return key ? { ns: 'attachment', key } : null;
}

/**
 * "'name' could not be uploaded. <reason>" — the attachments' sentence, so every refusal names its file. A size refusal
 * (the editor's own check or a 413) names the workspace's effective per-file limit, an over-quota refusal what is left
 * (D-149).
 */
export function useWikiUploadFailureText() {
  const { t } = useTranslation('attachment');
  const { t: tWiki } = useTranslation('wiki');
  const errorText = useErrorText();
  const sizeReason = useSizeFailureReason();
  return useCallback(
    (failure: UploadFailure, fileName: string): UploadFailureText => {
      const size = sizeReason(failure);
      if (size !== null || failure.kind !== 'error') {
        return { message: t('upload.failed', { name: fileName, reason: size ?? '' }), traceId: null };
      }
      const reason = wikiUploadReason(failure.error);
      if (reason === null) {
        const fallback = errorText(failure.error);
        return { message: t('upload.failed', { name: fileName, reason: fallback.message }), traceId: fallback.traceId };
      }
      const text = reason.ns === 'wiki' ? tWiki(reason.key, LIMITS) : t(reason.key, LIMITS);
      return { message: t('upload.failed', { name: fileName, reason: text }), traceId: null };
    },
    [t, tWiki, errorText, sizeReason],
  );
}
