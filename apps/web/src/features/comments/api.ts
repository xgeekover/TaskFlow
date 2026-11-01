import { keepPreviousData, type QueryClient, queryOptions, useMutation, useQueryClient } from '@tanstack/react-query';

import { api, unwrap } from '@/api/client';
import type { components } from '@/api/generated/schema';
import { taskKeys } from '@/features/tasks/keys';
import { refreshAfterRefusal } from '@/features/tasks/refusals';

export type Comment = components['schemas']['Comment'];
export type CommentThread = components['schemas']['CommentThread'];
export type CommentThreadPage = components['schemas']['CommentThreadPage'];
export type CreateCommentRequest = components['schemas']['CreateCommentRequest'];

/** Top-level comments per page (the contract's default `size`). */
export const COMMENTS_PAGE_SIZE = 20;

/**
 * One page of a task's top-level comments, oldest first (the contract default), each with all its replies — one level
 * (D-024); deleted comments keep their place as `deleted=true`, `body=null` (contract `listComments`). `page` is
 * 0-based. Kept under the task's detail key (D-064).
 */
export function commentsQuery(taskId: string, page: number) {
  return queryOptions({
    queryKey: taskKeys.commentPage(taskId, page),
    queryFn: async ({ signal }) =>
      unwrap(
        await api.GET('/tasks/{taskId}/comments', {
          params: { path: { taskId }, query: { page, size: COMMENTS_PAGE_SIZE } },
          signal,
        }),
      ),
    placeholderData: keepPreviousData,
  });
}

export function refreshComments(queryClient: QueryClient, taskId: string) {
  return queryClient.invalidateQueries({ queryKey: taskKeys.comments(taskId) });
}

type TaskRefs = { id: string; projectId: string };

/**
 * `createComment` — a top-level comment, or a reply with `parentCommentId` (a top-level comment of the same task). The
 * author is whoever is signed in (the server decides — D-013). The thread list is reloaded whatever the answer, so a
 * refusal (parent deleted meanwhile, limit) shows the comments as they are now.
 */
export function useCreateComment(task: TaskRefs) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: CreateCommentRequest) =>
      unwrap(await api.POST('/tasks/{taskId}/comments', { params: { path: { taskId: task.id } }, body })),
    onError: (error) => refreshAfterRefusal(queryClient, task, error),
    onSettled: () => refreshComments(queryClient, task.id),
  });
}

/**
 * `updateComment` with the `version` the edit started from (D-009) — a newer one is 409 `VERSION_CONFLICT`, never
 * overwritten. The list is reloaded before the caller hears the answer, so a conflict is resolved against the latest
 * text and `version`.
 */
export function useUpdateComment(task: TaskRefs) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ commentId, body, version }: { commentId: string; body: string; version: number }) =>
      unwrap(await api.PATCH('/comments/{commentId}', { params: { path: { commentId } }, body: { version, body } })),
    onError: (error) => refreshAfterRefusal(queryClient, task, error),
    onSettled: () => refreshComments(queryClient, task.id),
  });
}

/**
 * `deleteComment` (author or MANAGER) with `?version=` — a soft delete that keeps the place and the replies, removes the
 * text and the comment's attachments (FR-205). Deleting an already deleted comment is 204 (D-048 A-17). The
 * attachment list and the history change with it.
 */
export function useDeleteComment(task: TaskRefs) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ commentId, version }: { commentId: string; version: number }) => {
      await api.DELETE('/comments/{commentId}', { params: { path: { commentId }, query: { version } } });
    },
    onError: (error) => refreshAfterRefusal(queryClient, task, error),
    onSettled: () =>
      Promise.all([
        refreshComments(queryClient, task.id),
        queryClient.invalidateQueries({ queryKey: taskKeys.attachments(task.id) }),
        queryClient.invalidateQueries({ queryKey: taskKeys.activities(task.id) }),
      ]),
  });
}

/** A comment of the page, top-level or reply, by id. */
export function findComment(page: CommentThreadPage | undefined, commentId: string): Comment | undefined {
  for (const thread of page?.items ?? []) {
    if (thread.id === commentId) {
      return thread;
    }
    const reply = thread.replies.find((item) => item.id === commentId);
    if (reply) {
      return reply;
    }
  }
  return undefined;
}
