import type { Project } from '@/features/projects/api';
import type { Task } from '@/features/tasks/api';

import type { Comment } from './api';

/**
 * Who may do what with comments (D-013, D-044, FR-202~206). The screen only hides what the server would refuse; the
 * server decides every request again. An archived task or project takes no comment writes (409 `TASK_ARCHIVED` /
 * `PROJECT_ARCHIVED`).
 */
type ProjectAccess = Pick<Project, 'myRole' | 'archived'>;
type TaskAccess = Pick<Task, 'archived'>;

/** Writing a comment or a reply: every project member, viewers included (FR-202). */
export function canComment(project: ProjectAccess, task: TaskAccess): boolean {
  return !project.archived && !task.archived;
}

/** Replying: to a top-level comment that is not deleted — a reply gets no reply (one level, D-024). */
export function canReply(comment: Pick<Comment, 'deleted' | 'parentCommentId'>, project: ProjectAccess, task: TaskAccess) {
  return canComment(project, task) && !comment.deleted && comment.parentCommentId === null;
}

/** Editing: the author only — a MANAGER may delete someone else's comment but never edit it (FR-204). */
export function canEditComment(
  comment: Pick<Comment, 'deleted' | 'author'>,
  meId: string,
  project: ProjectAccess,
  task: TaskAccess,
): boolean {
  return canComment(project, task) && !comment.deleted && comment.author.id === meId;
}

/** Attaching files to a comment: its author, a viewer included (part of writing the comment — D-044). */
export const canAttachToComment = canEditComment;

/** Deleting: the author or a MANAGER (FR-205). */
export function canDeleteComment(
  comment: Pick<Comment, 'deleted' | 'author'>,
  meId: string,
  project: ProjectAccess,
  task: TaskAccess,
): boolean {
  return canComment(project, task) && !comment.deleted && (comment.author.id === meId || project.myRole === 'MANAGER');
}
