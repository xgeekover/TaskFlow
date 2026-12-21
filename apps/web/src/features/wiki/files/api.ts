import { queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, API_BASE_URL, unwrap } from '@/api/client';
import { isApiError } from '@/api/errors';
import type { components, paths } from '@/api/generated/schema';
import { type UploadProgress, uploadFile } from '@/api/upload';
import { refreshAttachmentLimits } from '@/features/attachments/limits';

import { wikiKeys } from '../api';

export type WikiFile = components['schemas']['WikiFile'];

export interface WikiUploadVariables {
  file: File;
  signal: AbortSignal;
  onProgress: (progress: UploadProgress) => void;
}

/**
 * The page's live files (`listWikiPageFiles` — at most 100, the newest first). A trashed page and a page I cannot read
 * are 404, like the page itself.
 */
export function wikiFilesQuery(workspaceId: string, pageId: string) {
  return queryOptions({
    queryKey: wikiKeys.files(workspaceId, pageId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/wiki/pages/{pageId}/files', { params: { path: { pageId } }, signal })).items,
  });
}

// The byte endpoints are contract paths too: tsc fails here if one is renamed or removed.
const PREVIEW_PATH = '/wiki/files/{fileId}/preview' satisfies keyof paths;
const DOWNLOAD_PATH = '/wiki/files/{fileId}/download' satisfies keyof paths;

function bytesUrl(template: string, fileId: string): string {
  return `${API_BASE_URL}${template.replace('{fileId}', encodeURIComponent(fileId))}`;
}

/**
 * The image `src` of a previewable (raster) wiki file — `/api/v1/wiki/files/{id}/preview`, the one form the §3.7 image
 * rule takes (`isAllowedImageSrc`). Same-origin and relative like a task attachment's preview (D-012): the session
 * cookie goes with the `<img>` request and the server checks access on every request.
 */
export function wikiFilePreviewUrl(fileId: string): string {
  return bytesUrl(PREVIEW_PATH, fileId);
}

/** A link `href` to the file's bytes as a download — `/api/v1/wiki/files/{id}/download` (§3.7, `isAllowedHref`). */
export function wikiFileDownloadUrl(fileId: string): string {
  return bytesUrl(DOWNLOAD_PATH, fileId);
}

/**
 * One file to the page (`uploadWikiPageFile` — XHR with progress and cancellation, the CSRF token in the header only:
 * `src/api/upload.ts`). The page's file list and the attachment limits (the workspace's usage — the "storage left"
 * hint, D-149) are reloaded whatever the outcome (a cancelled upload may still have been stored), before `mutateAsync`
 * settles (the mutation awaits `onSettled`), so a 413 or a 422 is explained with the limits read after it. A 404 means
 * the page went to the trash meanwhile: the tree is reloaded too.
 */
export function useUploadWikiFile(workspaceId: string, pageId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ file, signal, onProgress }: WikiUploadVariables): Promise<WikiFile> =>
      uploadFile('/wiki/pages/{pageId}/files', { pageId }, file, { signal, onProgress }),
    onError: (error) =>
      isApiError(error, 'RESOURCE_NOT_FOUND')
        ? queryClient.invalidateQueries({ queryKey: wikiKeys.pages(workspaceId) })
        : undefined,
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: wikiKeys.files(workspaceId, pageId) }),
        refreshAttachmentLimits(queryClient),
      ]),
  });
}

/**
 * `deleteWikiFile` — the uploader or ADMIN/OWNER (soft delete; already deleted is 404). Links and images in the page
 * that point to the file stay and become dead (404) — the confirmation says so.
 */
export function useDeleteWikiFile(workspaceId: string, pageId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (fileId: string) => {
      await api.DELETE('/wiki/files/{fileId}', { params: { path: { fileId } } });
    },
    // A deleted file frees workspace storage: the "storage left" hint is read again (D-149).
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: wikiKeys.files(workspaceId, pageId) }),
        refreshAttachmentLimits(queryClient),
      ]),
  });
}
