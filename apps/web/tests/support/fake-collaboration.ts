import type { components } from '@/api/generated/schema';

import { type ApiCall, type FakeApi, json, noContent, problem } from './fake-api';
import { TASK_ID, USER } from './fixtures';

type Comment = components['schemas']['Comment'];
type CommentThread = components['schemas']['CommentThread'];
type Attachment = components['schemas']['Attachment'];
type TaskActivity = components['schemas']['TaskActivity'];
type UserSummary = components['schemas']['UserSummary'];
type ProjectRole = components['schemas']['ProjectRole'];
type FieldErrorCode = components['schemas']['FieldErrorCode'];

const EMPTY_PAGE = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };

/**
 * Replies a comment page carries in each thread: the server setting `taskflow.collaboration.reply-preview-size`, 5 by
 * default (D-080). The rest come from `listCommentReplies`.
 */
export const REPLY_PREVIEW_SIZE = 5;

/**
 * The task screen loads its comments and attachments (SCR-15, P6-T04), and the history when its tab opens. Tests about
 * other parts of the screen answer with none — the requests are still made and answered, so no test reaches an
 * unmocked endpoint.
 */
export function installNoCollaboration(api: FakeApi): void {
  api.on('GET', '/tasks/:taskId/comments', json(EMPTY_PAGE));
  api.on('GET', '/tasks/:taskId/attachments', json({ items: [] }));
  api.on('GET', '/tasks/:taskId/activities', json(EMPTY_PAGE));
}

export const ME: UserSummary = { id: USER.id, displayName: USER.displayName };
export const KIM: UserSummary = { id: '0192f5d0-0000-7000-8000-0000000000a2', displayName: '김철수' };
export const LEE: UserSummary = { id: '0192f5d0-0000-7000-8000-0000000000a3', displayName: '이영희' };

let sequence = 0;

/** Ids of comments and attachments made by tests and the fake server (distinct from the fixtures' ids). */
export function collaborationId(): string {
  sequence += 1;
  return `0192f5d0-0000-7000-8000-${String(0x300000 + sequence).padStart(12, '0')}`;
}

/** A comment as the server stores it — a top-level comment unless `parentCommentId` is set. */
export function comment(overrides: Partial<Comment> = {}): Comment {
  return {
    id: collaborationId(),
    taskId: TASK_ID,
    parentCommentId: null,
    author: KIM,
    body: '첫 번째 의견입니다.',
    deleted: false,
    deletedAt: null,
    editedAt: null,
    attachments: [],
    version: 0,
    createdAt: '2026-11-01T01:00:00Z',
    updatedAt: '2026-11-01T01:00:00Z',
    ...overrides,
  };
}

export function attachment(overrides: Partial<Attachment> = {}): Attachment {
  return {
    id: collaborationId(),
    taskId: TASK_ID,
    commentId: null,
    fileName: '화면 설계.png',
    contentType: 'image/png',
    sizeBytes: 153_600,
    previewable: true,
    uploadedBy: KIM,
    createdAt: '2026-11-01T02:00:00Z',
    ...overrides,
  };
}

export function activity(overrides: Partial<TaskActivity> = {}): TaskActivity {
  return {
    id: collaborationId(),
    taskId: TASK_ID,
    type: 'CREATED',
    cause: 'USER',
    field: null,
    customFieldId: null,
    oldValue: null,
    newValue: null,
    actor: ME,
    createdAt: '2026-11-01T00:00:00Z',
    ...overrides,
  };
}

export interface FakeCollaborationOptions {
  taskId?: string;
  /** Who is signed in, as the server sees them: the author of new comments, the uploader of new files. */
  me?: UserSummary;
  /** My role in the task's project. */
  role?: ProjectRole;
  /** The task is archived: every write is 409 `TASK_ARCHIVED`. */
  archived?: boolean;
  /** Comments and replies (flat, any order), deleted ones included. Their `attachments` are filled by the server. */
  comments?: Comment[];
  /** The task's and its comments' attachments that are not deleted. */
  attachments?: Attachment[];
  /** The history, newest first. */
  activities?: TaskActivity[];
}

export interface FakeCollaboration {
  comments: Comment[];
  attachments: Attachment[];
  activities: TaskActivity[];
  byBody(body: string): Comment;
  /** Someone else saved the comment meanwhile: its `version` moves on (and the changes apply). */
  touch(commentId: string, changes?: Partial<Comment>): void;
}

function invalid(field: string, code: FieldErrorCode): Response {
  return problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field, code, message: code }] });
}

/** `body` of `CreateCommentRequest`/`UpdateCommentRequest`: a string of 1–10,000 code points with a non-blank one. */
function checkBody(body: unknown): Response | null {
  if (typeof body !== 'string') {
    return invalid('body', 'REQUIRED');
  }
  if (Array.from(body).length > 10_000) {
    return invalid('body', 'TOO_LONG');
  }
  return /\S/.test(body) ? null : invalid('body', 'INVALID_FORMAT');
}

const RASTER = new Set(['image/png', 'image/jpeg', 'image/gif', 'image/webp']);

/**
 * Comments (`listComments`, `listCommentReplies`, `createComment`, `updateComment`, `deleteComment`) and attachments
 * (`listTaskAttachments`, `uploadTaskAttachment`, `uploadCommentAttachment`, `deleteAttachment`) and the history
 * (`listTaskActivities`) of one task, with the contract's rules: one level of replies — a comment page carries the
 * first {@link REPLY_PREVIEW_SIZE} of each thread and `replyCount`, the rest are paged by `listCommentReplies` (oldest
 * first, a reply's id → an empty page, an unknown id → 404 — D-080) — deleted comments kept as placeholders
 * (`body=null`, `attachments=[]`) whose deletion is 204 again, the author alone edits, the author or a MANAGER
 * deletes, `version` on both, VIEWERs comment and attach to their own comments but not to the task, uploader or
 * MANAGER deletes a file (gone → 404), 100 files per task and 10 per comment, archived tasks refuse every write. A
 * page `size` outside 1–100 is 400, as the contract's `Size` says.
 */
export function installCollaboration(api: FakeApi, options: FakeCollaborationOptions = {}): FakeCollaboration {
  const taskId = options.taskId ?? TASK_ID;
  const me = options.me ?? ME;
  const role = options.role ?? 'MANAGER';
  const archived = options.archived ?? false;
  let clock = Date.parse('2026-11-01T05:00:00Z');
  const now = () => {
    clock += 1000;
    return new Date(clock).toISOString().replace('.000Z', 'Z');
  };
  const state: FakeCollaboration = {
    comments: [...(options.comments ?? [])],
    attachments: [...(options.attachments ?? [])],
    activities: [...(options.activities ?? [])],
    byBody(body) {
      const found = state.comments.find((item) => item.body === body);
      if (!found) {
        throw new Error(`No comment with the text "${body}"`);
      }
      return found;
    },
    touch(commentId, changes = {}) {
      state.comments = state.comments.map((item) =>
        item.id === commentId ? { ...item, ...changes, version: item.version + 1 } : item,
      );
    },
  };

  const byCreation = (a: { createdAt: string; id: string }, b: { createdAt: string; id: string }) =>
    a.createdAt.localeCompare(b.createdAt) || a.id.localeCompare(b.id);
  const filesOf = (commentId: string) =>
    state.attachments.filter((file) => file.commentId === commentId).sort(byCreation);
  const shown = (item: Comment): Comment =>
    item.deleted ? { ...item, body: null, attachments: [] } : { ...item, attachments: filesOf(item.id) };
  const findComment = (id: string) => state.comments.find((item) => item.id === id);
  const repliesOf = (threadId: string) =>
    state.comments.filter((item) => item.parentCommentId === threadId).sort(byCreation);
  const pageOf = (query: URLSearchParams) => ({
    page: Number(query.get('page') ?? '0'),
    size: Number(query.get('size') ?? '20'),
  });
  /** One page of `all` as the contract's `PageMeta` + `items`. */
  const paged = <T>(all: T[], page: number, size: number) => ({
    items: all.slice(page * size, page * size + size),
    page,
    size,
    totalElements: all.length,
    totalPages: Math.ceil(all.length / size),
  });

  api.on('GET', '/tasks/:taskId/comments', (call: ApiCall, params) => {
    if (params['taskId'] !== taskId) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const { page, size } = pageOf(call.query);
    if (size < 1 || size > 100) {
      return invalid('size', 'OUT_OF_RANGE');
    }
    const top = state.comments.filter((item) => item.parentCommentId === null).sort(byCreation);
    const threads: CommentThread[] = top.map((thread) => {
      const replies = repliesOf(thread.id);
      return { ...shown(thread), replies: replies.slice(0, REPLY_PREVIEW_SIZE).map(shown), replyCount: replies.length };
    });
    return json(paged(threads, page, size));
  });

  api.on('GET', '/comments/:commentId/replies', (call: ApiCall, params) => {
    const target = findComment(params['commentId'] ?? '');
    if (!target) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const { page, size } = pageOf(call.query);
    if (size < 1 || size > 100) {
      return invalid('size', 'OUT_OF_RANGE');
    }
    // A reply has no replies (one level — D-024): its id is an empty page, not an error.
    const replies = target.parentCommentId === null ? repliesOf(target.id).map(shown) : [];
    return json(paged(replies, page, size));
  });

  api.on('POST', '/tasks/:taskId/comments', (call: ApiCall, params) => {
    if (params['taskId'] !== taskId) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const request = call.body as { body?: unknown; parentCommentId?: string | null };
    const refused = checkBody(request.body);
    if (refused) {
      return refused;
    }
    if (archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    const parentId = request.parentCommentId ?? null;
    if (parentId !== null) {
      const parent = findComment(parentId);
      if (!parent || parent.parentCommentId !== null) {
        return problem(422, 'INVALID_PARENT_COMMENT');
      }
      if (parent.deleted) {
        return problem(409, 'COMMENT_DELETED');
      }
      if (state.comments.filter((item) => item.parentCommentId === parentId).length >= 500) {
        return problem(422, 'LIMIT_EXCEEDED');
      }
    }
    const at = now();
    const created = comment({
      taskId,
      parentCommentId: parentId,
      author: me,
      body: request.body as string,
      createdAt: at,
      updatedAt: at,
    });
    state.comments.push(created);
    return json(shown(created), 201);
  });

  api.on('PATCH', '/comments/:commentId', (call: ApiCall, params) => {
    const target = findComment(params['commentId'] ?? '');
    if (!target) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const request = call.body as { body?: unknown; version?: number };
    const refused = checkBody(request.body);
    if (refused) {
      return refused;
    }
    if (target.author.id !== me.id) {
      return problem(403, 'ACCESS_DENIED');
    }
    if (target.deleted) {
      return problem(409, 'COMMENT_DELETED');
    }
    if (archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    if (request.version !== target.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: target.version });
    }
    const at = now();
    const saved = { ...target, body: request.body as string, editedAt: at, updatedAt: at, version: target.version + 1 };
    state.comments = state.comments.map((item) => (item.id === saved.id ? saved : item));
    return json(shown(saved));
  });

  api.on('DELETE', '/comments/:commentId', (call: ApiCall, params) => {
    const target = findComment(params['commentId'] ?? '');
    if (!target) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (target.deleted) {
      return noContent();
    }
    if (target.author.id !== me.id && role !== 'MANAGER') {
      return problem(403, 'ACCESS_DENIED');
    }
    if (archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    if (Number(call.query.get('version')) !== target.version || call.query.get('version') === null) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: target.version });
    }
    const at = now();
    state.comments = state.comments.map((item) =>
      item.id === target.id
        ? { ...item, deleted: true, deletedAt: at, body: null, updatedAt: at, version: item.version + 1 }
        : item,
    );
    state.attachments = state.attachments.filter((file) => file.commentId !== target.id);
    return noContent();
  });

  api.on('GET', '/tasks/:taskId/attachments', (_call: ApiCall, params) => {
    if (params['taskId'] !== taskId) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    return json({ items: [...state.attachments].sort((a, b) => byCreation(b, a)) });
  });

  /** The upload checks of `uploadTaskAttachment` the fake knows: the part, an empty file, the count. */
  const store = (call: ApiCall, commentId: string | null): Response => {
    const part = call.body instanceof FormData ? call.body.get('file') : null;
    if (!(part instanceof File) || part.size === 0) {
      return invalid('file', 'REQUIRED');
    }
    if (state.attachments.length >= 100) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    if (commentId !== null && state.attachments.filter((file) => file.commentId === commentId).length >= 10) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    const contentType = part.type || 'application/octet-stream';
    const saved = attachment({
      taskId,
      commentId,
      fileName: part.name,
      contentType,
      sizeBytes: part.size,
      previewable: RASTER.has(contentType),
      uploadedBy: me,
      createdAt: now(),
    });
    state.attachments.push(saved);
    return json(saved, 201);
  };

  api.on('POST', '/tasks/:taskId/attachments', (call: ApiCall, params) => {
    if (params['taskId'] !== taskId) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (role === 'VIEWER') {
      return problem(403, 'ACCESS_DENIED');
    }
    if (archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    return store(call, null);
  });

  api.on('POST', '/comments/:commentId/attachments', (call: ApiCall, params) => {
    const target = findComment(params['commentId'] ?? '');
    if (!target) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (target.author.id !== me.id) {
      return problem(403, 'ACCESS_DENIED');
    }
    if (target.deleted) {
      return problem(409, 'COMMENT_DELETED');
    }
    if (archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    return store(call, target.id);
  });

  api.on('DELETE', '/attachments/:attachmentId', (_call: ApiCall, params) => {
    const target = state.attachments.find((file) => file.id === params['attachmentId']);
    if (!target) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (target.uploadedBy.id !== me.id && role !== 'MANAGER') {
      return problem(403, 'ACCESS_DENIED');
    }
    if (archived) {
      return problem(409, 'TASK_ARCHIVED');
    }
    state.attachments = state.attachments.filter((file) => file !== target);
    return noContent();
  });

  api.on('GET', '/tasks/:taskId/activities', (call: ApiCall, params) => {
    if (params['taskId'] !== taskId) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const { page, size } = pageOf(call.query);
    return json(paged(state.activities, page, size));
  });

  return state;
}
