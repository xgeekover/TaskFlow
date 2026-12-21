import { type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, API_BASE_URL, unwrap } from '@/api/client';
import type { components, paths } from '@/api/generated/schema';
import { type UploadProgress, uploadFile } from '@/api/upload';
import { taskKeys } from '@/features/tasks/keys';
import { refreshAfterRefusal } from '@/features/tasks/refusals';

import { refreshAttachmentLimits } from './limits';

export type Attachment = components['schemas']['Attachment'];

/** Where an upload goes: the task itself (MEMBER or above) or one of my comments on it (its author — D-044). */
export type UploadTarget = { kind: 'task'; taskId: string } | { kind: 'comment'; taskId: string; commentId: string };

export interface UploadVariables {
  file: File;
  signal: AbortSignal;
  onProgress: (progress: UploadProgress) => void;
}

/**
 * Every attachment of a task that is not deleted — its own and its comments' (`commentId` tells them apart), newest
 * first, at most 100 (contract `listTaskAttachments`). Kept under the task's detail key (D-064).
 */
export function attachmentsQuery(taskId: string) {
  return queryOptions({
    queryKey: taskKeys.attachments(taskId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/tasks/{taskId}/attachments', { params: { path: { taskId } }, signal })).items,
  });
}

// The byte endpoints are contract paths too: tsc fails here if one is renamed or removed.
const PREVIEW_PATH = '/attachments/{attachmentId}/preview' satisfies keyof paths;
const DOWNLOAD_PATH = '/attachments/{attachmentId}/download' satisfies keyof paths;

function bytesUrl(template: string, attachmentId: string): string {
  return `${API_BASE_URL}${template.replace('{attachmentId}', encodeURIComponent(attachmentId))}`;
}

/**
 * The inline image of a raster attachment (`previewable` only — anything else is 422 `PREVIEW_NOT_SUPPORTED`). A
 * same-origin relative URL (D-012): the browser sends the session cookie with the `<img>` request, and the server
 * checks access on every request (D-025).
 */
export function attachmentPreviewUrl(attachmentId: string): string {
  return bytesUrl(PREVIEW_PATH, attachmentId);
}

/** The original bytes as a download (`Content-Disposition: attachment` with the original name — FR-226). */
export function attachmentDownloadUrl(attachmentId: string): string {
  return bytesUrl(DOWNLOAD_PATH, attachmentId);
}

/**
 * What an attachment change touches: the task's attachment list, the comments (each comment lists its own files), the
 * activity history (`ATTACHMENT_ADDED` / `ATTACHMENT_DELETED`) and the attachment limits — the workspace's usage, so
 * the "storage left" hint shows what is left now, and after a 413 or a 422 the values that apply now (D-149).
 * Attachments change no task `version` and no view.
 */
export function refreshTaskFiles(queryClient: QueryClient, taskId: string) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: taskKeys.attachments(taskId) }),
    queryClient.invalidateQueries({ queryKey: taskKeys.comments(taskId) }),
    queryClient.invalidateQueries({ queryKey: taskKeys.activities(taskId) }),
    refreshAttachmentLimits(queryClient),
  ]);
}

/**
 * One file to the task or to a comment, with progress and cancellation (`src/api/upload.ts` — XHR, CSRF in the header
 * only). Several uploads can run at once with one hook: each `mutateAsync` call is its own mutation. The lists and the
 * limits are reloaded whatever the outcome — a cancelled upload may still have been stored if the server had it all
 * already — and before `mutateAsync` settles (the mutation awaits `onSettled`), so a refusal is explained with the
 * limits read after it.
 */
export function useUploadAttachment(target: UploadTarget, projectId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ file, signal, onProgress }: UploadVariables): Promise<Attachment> =>
      target.kind === 'task'
        ? uploadFile('/tasks/{taskId}/attachments', { taskId: target.taskId }, file, { signal, onProgress })
        : uploadFile('/comments/{commentId}/attachments', { commentId: target.commentId }, file, {
            signal,
            onProgress,
          }),
    onError: (error) => refreshAfterRefusal(queryClient, { id: target.taskId, projectId }, error),
    onSettled: () => refreshTaskFiles(queryClient, target.taskId),
  });
}

/** `deleteAttachment` (uploader or MANAGER — soft delete; already deleted is 404, unlike a comment — D-048 A-17). */
export function useDeleteAttachment(task: { id: string; projectId: string }) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (attachmentId: string) => {
      await api.DELETE('/attachments/{attachmentId}', { params: { path: { attachmentId } } });
    },
    onError: (error) => refreshAfterRefusal(queryClient, task, error),
    onSettled: () => refreshTaskFiles(queryClient, task.id),
  });
}
