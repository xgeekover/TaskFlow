import { keepPreviousData, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { refreshAttachmentLimits } from '@/features/attachments/limits';

export type AdminProjectSummary = components['schemas']['AdminProjectSummary'];
export type AdminProjectPage = components['schemas']['AdminProjectPage'];
export type UpdateAdminProjectAttachmentLimitRequest = components['schemas']['UpdateAdminProjectAttachmentLimitRequest'];

/** Rows per page of the admin project list (the contract's default `size`). */
export const ADMIN_PROJECTS_PAGE_SIZE = 20;

/** The system administration area (D-147): its own root, so nothing else's refresh touches it. */
export const adminKeys = {
  all: ['admin'] as const,
  projectPages: () => [...adminKeys.all, 'projects'] as const,
  projects: (page: number) => [...adminKeys.projectPages(), { page }] as const,
};

/**
 * One page of every project in every workspace (contract `listAdminProjects`, read-only — D-147). The order is fixed
 * by the server (workspace name → workspace id → project name → id). `page` is 0-based. A user who is not a system
 * administrator gets 404 — the screen is guarded on the client as well (`RequireSystemAdmin`).
 */
export function adminProjectsQuery(page: number) {
  return queryOptions({
    queryKey: adminKeys.projects(page),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/admin/projects', {
          params: { query: { page, size: ADMIN_PROJECTS_PAGE_SIZE } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  });
}

/** Reloads every admin page on screen (after a conflict, a refused value or a project that is gone). */
export function refreshAdminProjects(queryClient: ReturnType<typeof useQueryClient>) {
  return queryClient.invalidateQueries({ queryKey: adminKeys.all });
}

/**
 * A system administrator's per-file limit for a project's Task and comment uploads (contract
 * `updateAdminProjectAttachmentLimit`, D-148/D-149): `maxFileSizeBytes: null` clears it (the workspace value applies).
 * The returned row replaces the one in every cached page at once; then the admin list and every attachment limit on
 * screen are read again (the value that applies to the project's uploads changed).
 */
export function useUpdateAdminProjectAttachmentLimit() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ projectId, ...body }: UpdateAdminProjectAttachmentLimitRequest & { projectId: string }) =>
      unwrap(
        await api.PUT('/admin/projects/{projectId}/attachment-limits', { params: { path: { projectId } }, body }),
      ),
    onSuccess: (saved) => {
      queryClient.setQueriesData<AdminProjectPage>({ queryKey: adminKeys.projectPages() }, (page) =>
        page ? { ...page, items: page.items.map((item) => (item.id === saved.id ? saved : item)) } : page,
      );
      return Promise.all([refreshAdminProjects(queryClient), refreshAttachmentLimits(queryClient)]);
    },
  });
}
