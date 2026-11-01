import type { Project } from '@/features/projects/api';
import { canWriteTasks } from '@/features/projects/permissions';
import type { Task } from '@/features/tasks/api';

import type { Attachment } from './api';

/**
 * Who may do what with attachments (D-044, FR-221~229). The screen only hides what the server would refuse — the
 * server checks every request again (403 is still handled). An archived task or project takes no uploads or deletions
 * (409 `TASK_ARCHIVED` / `PROJECT_ARCHIVED`), but its files can still be previewed and downloaded (FR-229).
 */
type ProjectAccess = Pick<Project, 'myRole' | 'archived'>;
type TaskAccess = Pick<Task, 'archived'>;

/** Uploading to the task itself: MEMBER or above — a VIEWER sees no upload control (SCR-15). */
export function canUploadTaskAttachment(project: ProjectAccess, task: TaskAccess): boolean {
  return canWriteTasks(project) && !task.archived;
}

/** Deleting: whoever uploaded it, or a MANAGER. */
export function canDeleteAttachment(
  attachment: Pick<Attachment, 'uploadedBy'>,
  meId: string,
  project: ProjectAccess,
  task: TaskAccess,
): boolean {
  return (
    !project.archived && !task.archived && (attachment.uploadedBy.id === meId || project.myRole === 'MANAGER')
  );
}
