import { useQuery } from '@tanstack/react-query';
import { useEffect, useSyncExternalStore } from 'react';
import { useMatch } from 'react-router';

import { useSignedInUser } from '@/features/auth/session';

import { workspaceListQuery } from './api';

/** The last workspace chosen in this browser (FR-011, A-14). A preference only — validated against my list. */
export const LAST_WORKSPACE_STORAGE_KEY = 'taskflow.lastWorkspaceId';

export function readRememberedWorkspaceId(): string | null {
  try {
    return window.localStorage.getItem(LAST_WORKSPACE_STORAGE_KEY);
  } catch {
    return null;
  }
}

/** Who reads the remembered workspace in this tab — every mounted `useCurrentWorkspace` (D-136). */
const rememberedWorkspaceListeners = new Set<() => void>();

/**
 * Listens for `rememberWorkspaceId` storing another workspace in this tab (the `useSyncExternalStore` subscription of
 * `useCurrentWorkspace`). Other tabs are not followed — no `storage` event listener, so another tab's choice is not
 * pushed to this tab; this tab reads the stored id again whenever it re-renders (as before D-136 — no per-tab store).
 */
export function subscribeRememberedWorkspaceId(listener: () => void): () => void {
  rememberedWorkspaceListeners.add(listener);
  return () => {
    rememberedWorkspaceListeners.delete(listener);
  };
}

/**
 * Remembers the workspace chosen or opened in this browser. When it stores another id than the one stored, every
 * mounted `useCurrentWorkspace` re-renders with it (D-136 — a team project opened in a fresh browser makes the
 * navigation follow its workspace without a reload). Storing the same id notifies nobody.
 */
export function rememberWorkspaceId(workspaceId: string): void {
  try {
    if (window.localStorage.getItem(LAST_WORKSPACE_STORAGE_KEY) === workspaceId) {
      return;
    }
    window.localStorage.setItem(LAST_WORKSPACE_STORAGE_KEY, workspaceId);
  } catch {
    // Without storage the choice simply is not remembered across visits.
    return;
  }
  rememberedWorkspaceListeners.forEach((listener) => listener());
}

/** The workspace segment of `/workspaces/:workspaceId/...`. */
export const WORKSPACE_ROUTE_PATTERN = '/workspaces/:workspaceId/*';

export function workspacePath(workspaceId: string): string {
  return `/workspaces/${workspaceId}`;
}

export function workspaceProjectsPath(workspaceId: string): string {
  return `/workspaces/${workspaceId}/projects`;
}

/**
 * Where switching to another workspace leads: the same section of the other workspace when I am inside one
 * (`/workspaces/A/projects` → `/workspaces/B/projects`), otherwise its page. Workspace-specific search parameters are
 * dropped.
 */
export function switchWorkspacePath(pathname: string, fromWorkspaceId: string | null, toWorkspaceId: string): string {
  const prefix = fromWorkspaceId ? workspacePath(fromWorkspaceId) : null;
  if (prefix && (pathname === prefix || pathname.startsWith(`${prefix}/`))) {
    return `${workspacePath(toWorkspaceId)}${pathname.slice(prefix.length)}`;
  }
  return workspacePath(toWorkspaceId);
}

/**
 * The current workspace (FR-011, A-14): the one in the URL path; elsewhere the last one chosen in this browser if I
 * still belong to it, else my personal workspace. The URL is what makes it survive a reload (AC-013). The remembered
 * workspace is read through `useSyncExternalStore`, so a workspace remembered in this tab after the first render (a
 * project view stores its workspace in an effect) shows at once (D-136).
 */
export function useCurrentWorkspace() {
  const user = useSignedInUser();
  const urlWorkspaceId = useMatch(WORKSPACE_ROUTE_PATTERN)?.params['workspaceId'] ?? null;
  const workspaces = useQuery(workspaceListQuery());
  const remembered = useSyncExternalStore(subscribeRememberedWorkspaceId, readRememberedWorkspaceId);
  const items = workspaces.data;
  const isMember = (workspaceId: string | null) =>
    workspaceId !== null && (items?.some((workspace) => workspace.id === workspaceId) ?? false);

  let currentId: string;
  if (urlWorkspaceId && (items === undefined || isMember(urlWorkspaceId))) {
    currentId = urlWorkspaceId;
  } else {
    currentId = isMember(remembered) && remembered ? remembered : user.personalWorkspaceId;
  }

  const urlIsMine = urlWorkspaceId !== null && isMember(urlWorkspaceId);
  useEffect(() => {
    if (urlWorkspaceId && urlIsMine) {
      rememberWorkspaceId(urlWorkspaceId);
    }
  }, [urlWorkspaceId, urlIsMine]);

  return { currentId, urlWorkspaceId, workspaces };
}
