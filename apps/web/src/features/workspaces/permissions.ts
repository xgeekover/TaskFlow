import type { TFunction } from 'i18next';

import type { Workspace, WorkspaceRole } from './api';

/**
 * Who may do what in a workspace (D-013, requirements §4.1, contract `addWorkspaceMember`/`updateWorkspaceMember`).
 * The UI only hides what the server would refuse anyway; the server still checks every request.
 */
const MANAGER_ROLES: readonly WorkspaceRole[] = ['OWNER', 'ADMIN'];

/** Roles that can be given when adding a member — never OWNER (granted later, by an owner only). */
export const ADDABLE_ROLES = ['MEMBER', 'ADMIN'] as const satisfies readonly WorkspaceRole[];

/** Member management exists only in TEAM workspaces (PERSONAL → 422 `PERSONAL_WORKSPACE_RESTRICTED`). */
export function canManageMembers(workspace: Pick<Workspace, 'type' | 'myRole'>): boolean {
  return workspace.type === 'TEAM' && MANAGER_ROLES.includes(workspace.myRole);
}

/**
 * Removing another member (FR-008, A-02): owners and admins of a TEAM workspace, and only an owner removes an owner.
 * Leaving (removing myself) is open to every member of a TEAM workspace and is not covered here.
 */
export function canRemoveMember(workspace: Pick<Workspace, 'type' | 'myRole'>, targetRole: WorkspaceRole): boolean {
  return canManageMembers(workspace) && (targetRole !== 'OWNER' || workspace.myRole === 'OWNER');
}

/**
 * Renaming is offered for TEAM workspaces to owners and admins (FR-005). A PERSONAL workspace is shown with its
 * translated type name rather than its stored name, so renaming it would have no visible effect.
 */
export function canEditDetails(workspace: Pick<Workspace, 'type' | 'myRole'>): boolean {
  return canManageMembers(workspace);
}

/**
 * The attachment limits (D-148/D-149): owners and admins of any workspace, TEAM and PERSONAL alike (contract
 * `updateWorkspace`). Members do not see the limits section at all (user decision OQ4, 2026-12-21).
 */
export function canEditAttachmentLimits(workspace: Pick<Workspace, 'myRole'>): boolean {
  return MANAGER_ROLES.includes(workspace.myRole);
}

/**
 * Roles I may set on a member: owners may set any role on anyone; admins switch MEMBER ↔ ADMIN and cannot touch an
 * owner. An empty list means the role is shown as plain text.
 */
export function assignableRoles(myRole: WorkspaceRole, targetRole: WorkspaceRole): WorkspaceRole[] {
  if (myRole === 'OWNER') {
    return ['OWNER', 'ADMIN', 'MEMBER'];
  }
  if (myRole === 'ADMIN' && targetRole !== 'OWNER') {
    return ['ADMIN', 'MEMBER'];
  }
  return [];
}

/** PERSONAL workspaces are labelled by type in the current language (contract `Workspace.name`). */
export function workspaceDisplayName(
  workspace: Pick<Workspace, 'type' | 'name'>,
  t: TFunction<'workspace'>,
): string {
  return workspace.type === 'PERSONAL' ? t('personalName') : workspace.name;
}
