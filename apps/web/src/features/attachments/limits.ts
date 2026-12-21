import { type QueryClient, queryOptions } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';

import type { UploadFailure } from './upload-errors';

/**
 * The attachment limits that apply now (D-148): the per-file limit, the workspace quota, what the workspace uses and the
 * server values. The project endpoint gives the Task/comment per-file value (a system administrator's project override
 * included); the workspace endpoint gives the wiki value, which ignores project overrides.
 */
export type AttachmentLimits = components['schemas']['AttachmentLimits'];

/** 1 MB on screen is 1 MiB — the server's `DataSize` megabyte and the unit of the contract's `AttachmentLimitBytes`. */
export const BYTES_PER_MB = 1024 * 1024;

/** 1 GB = 1024 MB = 1 GiB (user decision OQ1, 2026-12-21). */
export const BYTES_PER_GB = 1024 * BYTES_PER_MB;

/** The units a limit is typed in: the per-file limit in MB only, the quota in MB or GB. */
export type SizeUnit = 'MB' | 'GB';

export const SIZE_UNITS: readonly SizeUnit[] = ['MB', 'GB'];

const UNIT_BYTES: Record<SizeUnit, number> = { MB: BYTES_PER_MB, GB: BYTES_PER_GB };

/**
 * A key root of their own, so one call refreshes every limit on screen (after a save, a 413 or a 422). Not nested under
 * a workspace or project key: an administrator's override changes a project's value without touching the project.
 */
export const attachmentLimitKeys = {
  all: ['attachment-limits'] as const,
  project: (projectId: string) => [...attachmentLimitKeys.all, 'project', projectId] as const,
  workspace: (workspaceId: string) => [...attachmentLimitKeys.all, 'workspace', workspaceId] as const,
};

/**
 * The limits for Task and comment uploads of a project (contract `getProjectAttachmentLimits`). `staleTime: 0`: the
 * server does not cache them, and an upload check must use the value that applies now.
 */
export function projectAttachmentLimitsQuery(projectId: string) {
  return queryOptions({
    queryKey: attachmentLimitKeys.project(projectId),
    queryFn: async ({ signal }) =>
      unwrap(await api.GET('/projects/{projectId}/attachment-limits', { params: { path: { projectId } }, signal })),
    staleTime: 0,
  });
}

/**
 * The limits of a workspace (contract `getWorkspaceAttachmentLimits`): the wiki's per-file value — never a project
 * override (D-148 decision 5) — the quota and the usage. Readable by every member; `staleTime: 0` as above.
 */
export function workspaceAttachmentLimitsQuery(workspaceId: string) {
  return queryOptions({
    queryKey: attachmentLimitKeys.workspace(workspaceId),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/workspaces/{workspaceId}/attachment-limits', { params: { path: { workspaceId } }, signal }),
      ),
    staleTime: 0,
  });
}

/** After a save or a refused upload: every limit on screen is read again before it is used. */
export function refreshAttachmentLimits(queryClient: QueryClient) {
  return queryClient.invalidateQueries({ queryKey: attachmentLimitKeys.all });
}

/** `value` units in bytes — `3` MB → 3,145,728, `3` GB → 3,221,225,472. */
export function unitToBytes(value: number, unit: SizeUnit): number {
  return value * UNIT_BYTES[unit];
}

/**
 * A stored limit as the form shows it: a whole number of GB in GB, anything else in MB (OQ1); `null` (not set — the
 * server value applies) as an empty input in `fallbackUnit`.
 */
export function limitToInput(bytes: number | null, fallbackUnit: SizeUnit = 'MB'): { value: string; unit: SizeUnit } {
  if (bytes === null) {
    return { value: '', unit: fallbackUnit };
  }
  if (bytes > 0 && bytes % BYTES_PER_GB === 0) {
    return { value: String(bytes / BYTES_PER_GB), unit: 'GB' };
  }
  return { value: String(bytes / BYTES_PER_MB), unit: 'MB' };
}

/**
 * A typed limit: `null` for an empty input, the whole number for digits only (`'007'` → 7), `NaN` for anything else
 * (`1.5`, `-1`, `1e3`, `3 MB`). Surrounding spaces are ignored.
 */
export function parseWholeNumber(text: string): number | null {
  const trimmed = text.trim();
  if (trimmed === '') {
    return null;
  }
  return /^\d+$/.test(trimmed) ? Number(trimmed) : Number.NaN;
}

/** What is left of the quota (never below zero — the quota may have been lowered below the usage). */
export function remainingQuotaBytes(limits: Pick<AttachmentLimits, 'quotaBytes' | 'usedBytes'>): number {
  return Math.max(0, limits.quotaBytes - limits.usedBytes);
}

/** The pre-send verdict on one file: refused with the value it was judged against, or `null` (send it). */
export type UploadPreCheck = Extract<UploadFailure, { kind: 'tooLarge' | 'overQuota' }> | null;

/**
 * Judges the files of one pick, drop or paste in order (user decision OQ2): a file above the per-file limit is refused
 * (exactly the limit is allowed, like the server); a file that no longer fits the remaining quota — counted over the
 * files of this action that were accepted before it — is refused too. Without limits (the read failed) every file is
 * sent and the server decides. The server still judges every upload (413/422); this only spares sending a file that
 * would be refused.
 */
export function preCheckUploads(sizes: readonly number[], limits: AttachmentLimits | null): UploadPreCheck[] {
  if (limits === null) {
    return sizes.map(() => null);
  }
  let remaining = remainingQuotaBytes(limits);
  return sizes.map((size) => {
    if (size > limits.maxFileSizeBytes) {
      return { kind: 'tooLarge', maxBytes: limits.maxFileSizeBytes };
    }
    if (size > remaining) {
      return { kind: 'overQuota', remainingBytes: remaining };
    }
    remaining -= size;
    return null;
  });
}
