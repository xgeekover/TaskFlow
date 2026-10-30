import type { Project, ProjectRole } from './api';

/**
 * Who may do what in a project (D-013, D-013a, requirements §4.1), from the server's `myRole` — the effective role,
 * which already includes the implicit MANAGER of workspace owners and admins. The UI only hides what the server would
 * refuse anyway (403 is still handled); an archived project is read-only for everyone (D-018).
 */
type ProjectAccess = Pick<Project, 'myRole' | 'archived'>;

const TASK_WRITERS: readonly ProjectRole[] = ['MANAGER', 'MEMBER'];

/** Settings, members, archive/restore (MANAGER). Restoring is allowed while archived; everything else is not. */
export function isProjectManager(project: Pick<Project, 'myRole'>): boolean {
  return project.myRole === 'MANAGER';
}

/** Project settings and membership changes: MANAGER, and only while not archived. */
export function canManageProject(project: ProjectAccess): boolean {
  return isProjectManager(project) && !project.archived;
}

/** Creating and editing tasks, archiving and restoring them: MANAGER or MEMBER (D-013a), project not archived. */
export function canWriteTasks(project: ProjectAccess): boolean {
  return TASK_WRITERS.includes(project.myRole) && !project.archived;
}

/** A project of a PERSONAL workspace: its owner is its only member (FR-031), quick add assigns to me (A-18). */
export function isPersonalProject(project: Pick<Project, 'workspace'>): boolean {
  return project.workspace.type === 'PERSONAL';
}
