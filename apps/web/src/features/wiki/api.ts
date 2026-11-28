import { type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';

import { subtreeIds } from './tree/build-tree';

export type WikiPageSummary = components['schemas']['WikiPageSummary'];
export type WikiPage = components['schemas']['WikiPage'];
export type WikiTrashEntry = components['schemas']['WikiTrashEntry'];
export type CreateWikiPageRequest = components['schemas']['CreateWikiPageRequest'];
export type MoveWikiPageRequest = components['schemas']['MoveWikiPageRequest'];

/**
 * Query keys of the wiki (tag `wiki`). Everything of one workspace's wiki — the tree, the trash and the pages opened
 * in it — sits under {@link wikiKeys.workspace}, so a structural change (create, trash, restore, purge, move) refreshes
 * all of it with one invalidation: a trashed subtree's pages answer 404 from then on (FR-354).
 */
export const wikiKeys = {
  all: ['wiki'] as const,
  workspace: (workspaceId: string) => [...wikiKeys.all, workspaceId] as const,
  pages: (workspaceId: string) => [...wikiKeys.workspace(workspaceId), 'pages'] as const,
  trash: (workspaceId: string) => [...wikiKeys.workspace(workspaceId), 'trash'] as const,
  page: (workspaceId: string, pageId: string) => [...wikiKeys.workspace(workspaceId), 'page', pageId] as const,
};

/**
 * Every live page of the workspace's wiki, without content, flat (`listWikiPages` — ≤ 2,000, parents first, then by
 * `position`, then `id`); the tree is built on the client from `parentId`.
 */
export function wikiPagesQuery(workspaceId: string) {
  return queryOptions({
    queryKey: wikiKeys.pages(workspaceId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/workspaces/{workspaceId}/wiki/pages', { params: { path: { workspaceId } }, signal }))
        .items,
  });
}

/**
 * One page with its stored document (`getWikiPage`). A trashed page, a page I cannot read and an unknown id are all
 * 404 (D-010). The key carries the workspace of the address it was opened from, so the workspace's structural changes
 * refresh it.
 */
export function wikiPageQuery(workspaceId: string, pageId: string) {
  return queryOptions({
    queryKey: wikiKeys.page(workspaceId, pageId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/wiki/pages/{pageId}', { params: { path: { pageId } }, signal })),
  });
}

/** The roots of the trashed groups (`listWikiTrash` — the latest first). */
export function wikiTrashQuery(workspaceId: string) {
  return queryOptions({
    queryKey: wikiKeys.trash(workspaceId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/workspaces/{workspaceId}/wiki/trash', { params: { path: { workspaceId } }, signal }))
        .items,
  });
}

/**
 * After any wiki write: the tree, the trash and the open pages of the workspace. Also after a failure — a 404 (the
 * parent or the page went to the trash meanwhile) or a 409 (a stale `afterPageId` or `version`) means the tree on
 * screen is out of date, and trash and restore are not idempotent (a retry is 404 — README §17.5), so the screen
 * reloads instead of retrying.
 */
export function refreshWiki(queryClient: QueryClient, workspaceId: string) {
  return queryClient.invalidateQueries({ queryKey: wikiKeys.workspace(workspaceId) });
}

/** `createWikiPage`: at the root or under `parentId`; after `afterPageId`, or last when it is omitted (FR-351). */
export function useCreateWikiPage(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateWikiPageRequest) =>
      unwrap(
        await api.POST('/workspaces/{workspaceId}/wiki/pages', { params: { path: { workspaceId } }, body }),
      ),
    onSettled: () => refreshWiki(queryClient, workspaceId),
  });
}

/** `updateWikiPage`: a new title with the `version` the rename started from — stale is 409 and changes nothing. */
export function useRenameWikiPage(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ pageId, version, title }: { pageId: string; version: number; title: string }) =>
      unwrap(
        await api.PATCH('/wiki/pages/{pageId}', { params: { path: { pageId } }, body: { version, title } }),
      ),
    onSettled: () => refreshWiki(queryClient, workspaceId),
  });
}

/**
 * `moveWikiPage`: under `parentId` (null = the root), right after `afterPageId` (null = first). Both are required.
 * The screens that move pages (tree shortcuts, drag and the move dialog) come with card W9.
 */
export function useMoveWikiPage(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ pageId, ...body }: MoveWikiPageRequest & { pageId: string }) =>
      unwrap(await api.POST('/wiki/pages/{pageId}/move', { params: { path: { pageId } }, body })),
    onSettled: () => refreshWiki(queryClient, workspaceId),
  });
}

/**
 * After a successful trash: like {@link refreshWiki}, except the pages that went to the trash. They answer 404 from now
 * on, so they are only marked stale, not fetched again — the open page among them keeps its last data until the screen
 * has moved on (the wiki layout leaves it for its parent), instead of turning into the "not found" screen under the
 * user's own action.
 */
function refreshWikiAfterTrash(queryClient: QueryClient, workspaceId: string, trashedIds: readonly string[]) {
  const trashed = new Set(trashedIds);
  const isTrashedPage = (queryKey: readonly unknown[]) =>
    queryKey[2] === 'page' && typeof queryKey[3] === 'string' && trashed.has(queryKey[3]);
  return Promise.all([
    queryClient.invalidateQueries({
      queryKey: wikiKeys.workspace(workspaceId),
      predicate: (query) => !isTrashedPage(query.queryKey),
    }),
    queryClient.invalidateQueries({
      queryKey: wikiKeys.workspace(workspaceId),
      predicate: (query) => isTrashedPage(query.queryKey),
      refetchType: 'none',
    }),
  ]);
}

/** `trashWikiPage`: the page and its live descendants, as one group, with the page's `version`. */
export function useTrashWikiPage(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ pageId, version }: { pageId: string; version: number }) =>
      unwrap(await api.POST('/wiki/pages/{pageId}/trash', { params: { path: { pageId } }, body: { version } })),
    // The group as the tree on screen knows it, before anything is reloaded.
    onMutate: ({ pageId }) => ({
      trashedIds: subtreeIds(queryClient.getQueryData(wikiPagesQuery(workspaceId).queryKey) ?? [], pageId),
    }),
    onSettled: (_entry, error, _variables, context) =>
      error === null && context
        ? refreshWikiAfterTrash(queryClient, workspaceId, context.trashedIds)
        : refreshWiki(queryClient, workspaceId),
  });
}

/** `restoreWikiPage`: no body — back under the original parent when it is alive and deep enough, else at the root. */
export function useRestoreWikiPage(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (pageId: string) =>
      unwrap(await api.POST('/wiki/trash/{pageId}/restore', { params: { path: { pageId } } })),
    onSettled: () => refreshWiki(queryClient, workspaceId),
  });
}

/** `purgeWikiPage`: the whole group and its files, for good (ADMIN/OWNER only). */
export function usePurgeWikiPage(workspaceId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (pageId: string) => {
      await api.DELETE('/wiki/trash/{pageId}', { params: { path: { pageId } } });
    },
    onSettled: () => refreshWiki(queryClient, workspaceId),
  });
}
