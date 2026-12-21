import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';

export type AdminProjectSummary = components['schemas']['AdminProjectSummary'];
export type AdminProjectPage = components['schemas']['AdminProjectPage'];

/** Rows per page of the admin project list (the contract's default `size`). */
export const ADMIN_PROJECTS_PAGE_SIZE = 20;

/** The system administration area (D-147): its own root, so nothing else's refresh touches it. */
export const adminKeys = {
  all: ['admin'] as const,
  projects: (page: number) => [...adminKeys.all, 'projects', { page }] as const,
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
