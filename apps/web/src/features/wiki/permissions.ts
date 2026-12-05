import type { WorkspaceRole } from '@/features/workspaces/api';

import type { WikiPageSummary, WikiTrashEntry } from './api';
import type { WikiFile } from './files/api';

/**
 * Who may do what in the wiki (FR-364 — workspace roles, D-013). Every member reads the tree, the pages and the trash
 * list, and creates, renames and moves pages. The screen only hides what the server would refuse; the server checks
 * every request again (403 `ACCESS_DENIED` is still shown).
 */
const MANAGER_ROLES: readonly WorkspaceRole[] = ['OWNER', 'ADMIN'];

function isManager(role: WorkspaceRole): boolean {
  return MANAGER_ROLES.includes(role);
}

/** Moving a page (and its subtree) to the trash: whoever created the page, or ADMIN/OWNER. */
export function canTrashWikiPage(page: Pick<WikiPageSummary, 'createdBy'>, meId: string, role: WorkspaceRole): boolean {
  return page.createdBy.id === meId || isManager(role);
}

/** Restoring a trashed group: whoever moved it to the trash, or ADMIN/OWNER. */
export function canRestoreWikiTrash(entry: Pick<WikiTrashEntry, 'deletedBy'>, meId: string, role: WorkspaceRole): boolean {
  return entry.deletedBy.id === meId || isManager(role);
}

/** Purging a trashed group for good: ADMIN/OWNER only. */
export function canPurgeWikiTrash(role: WorkspaceRole): boolean {
  return isManager(role);
}

/** Deleting a page's file: whoever uploaded it, or ADMIN/OWNER (ADR-013 §3.4 — another MEMBER is 403). */
export function canDeleteWikiFile(file: Pick<WikiFile, 'uploadedBy'>, meId: string, role: WorkspaceRole): boolean {
  return file.uploadedBy.id === meId || isManager(role);
}
