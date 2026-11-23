import { Box, Button, Group, Loader, Paper, Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import type { ErrorMessageOverrides } from '@/api/error-messages';
import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { LabelledPagination } from '@/components/LabelledPagination';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { AttachmentListing } from '@/features/attachments/AttachmentListing';
import { AttachmentUploader } from '@/features/attachments/AttachmentUploader';
import { useSignedInUser } from '@/features/auth/session';
import type { Project } from '@/features/projects/api';
import type { Task } from '@/features/tasks/api';
import { taskKeys } from '@/features/tasks/keys';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';
import { readPage, withParam } from '@/lib/search-params';

import {
  type Comment,
  commentRepliesQuery,
  COMMENTS_PAGE_SIZE,
  type CommentThread,
  type CommentThreadPage,
  commentsQuery,
  findComment,
  useCreateComment,
  useDeleteComment,
  useUpdateComment,
} from './api';
import { CommentForm, type CommentFormControls } from './CommentForm';
import { canAttachToComment, canComment, canDeleteComment, canEditComment, canReply } from './permissions';

/** The comment list's page in the URL (1-based — the task screen has a second paged list, the history). */
export const COMMENT_PAGE_PARAM = 'commentPage';

const NEW_COMMENT_ID = 'task-comment-new';

function commentArticleId(commentId: string): string {
  return `comment-${commentId}`;
}

function controlId(commentId: string, control: 'reply' | 'edit' | 'upload' | 'files' | 'more'): string {
  return `comment-${commentId}-${control}`;
}

/**
 * What gets the focus after a write or a load, once the screen shows it: an element by id, or — when the id is only
 * known then (the first reply "show more" brought) — a function giving it.
 */
interface FocusRequest {
  target: string | (() => string | undefined);
  /** The comment page the element is on. */
  page: number;
  /**
   * A thread whose replies are being read: wait for them. If they bring no such element, the focus stays on the
   * thread — its "show more" (now "retry") button, else its comment. Someone who moved the focus on meanwhile keeps it.
   */
  thread?: string;
}

/** Refusals of a reply or an edit in this section's words (FR-203~205); the rest keep the error code's text. */
const FORM_ERRORS: ErrorMessageOverrides = {
  INVALID_PARENT_COMMENT: 'comment:errors.invalidParent',
  LIMIT_EXCEEDED: 'comment:errors.repliesLimit',
  COMMENT_DELETED: 'comment:errors.deleted',
};

interface TaskCommentsProps {
  task: Task;
  project: Project;
}

/**
 * SCR-15 comment threads (FR-201~207): top-level comments oldest first by page, each with its replies one level down
 * (a reply has no "Reply"), a deleted comment kept as "deleted comment" so its replies stay. A page carries only the
 * first few replies of a thread (D-080): "show N more replies" reads the rest, which then take their place. The text
 * is plain text, shown as text — markup in it never becomes elements (D-024, NFR-014). Everyone in the project writes
 * and replies (viewers too); only the author edits ("edited" with the time), the author or a manager deletes. Edits
 * and deletions carry the comment's `version`: a newer one is a conflict, never overwritten (D-009).
 */
export function TaskComments({ task, project }: TaskCommentsProps) {
  const { t } = useTranslation('comment');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const me = useSignedInUser();
  const [searchParams, setSearchParams] = useSearchParams();
  const page = readPage(searchParams, COMMENT_PAGE_PARAM);
  const comments = useQuery(commentsQuery(task.id, page - 1));
  const create = useCreateComment(task);
  const update = useUpdateComment(task);
  const remove = useDeleteComment(task);
  const [replyTo, setReplyTo] = useState<string | null>(null);
  const [editing, setEditing] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<Comment | null>(null);
  const [conflict, setConflict] = useState<{ commentId: string; body: string } | null>(null);
  const [formError, setFormError] = useState<{ form: string; error: unknown } | null>(null);
  // Threads someone opened ("show more", or a reply past the first few): every reply of those on this page is read
  // (`listCommentReplies`) and shown instead of the page's first few, and reloaded with the page after each write.
  const [opened, setOpened] = useState<ReadonlySet<string>>(() => new Set());
  // After a write or a load the list re-renders: the comment (or control) it concerns gets the focus once the page that
  // holds it is on screen — a new comment may be on another page, reached through the URL (a router transition), a
  // new reply in a thread whose replies are still coming.
  const focusAfter = useRef<FocusRequest | null>(null);
  const [focusRequest, setFocusRequest] = useState(0);
  const data = comments.data;
  const writable = canComment(project, task);
  const openedOnPage = (data?.items ?? []).filter((thread) => opened.has(thread.id)).map((thread) => thread.id);
  const openedReplies = useQueries({
    queries: openedOnPage.map((threadId) => commentRepliesQuery(task.id, threadId)),
  });

  /** All the replies of an opened thread on this page (its query), or `undefined` for a thread showing the page's few. */
  const repliesOf = (threadId: string) => openedReplies[openedOnPage.indexOf(threadId)];

  const requestFocus = (target: FocusRequest['target'], where: { page?: number; thread?: string } = {}) => {
    focusAfter.current = { target, page: where.page ?? page, thread: where.thread };
    setFocusRequest((count) => count + 1);
  };

  useEffect(() => {
    const pending = focusAfter.current;
    if (!pending || pending.page !== page || comments.isPlaceholderData || comments.isFetching) {
      return;
    }
    const thread = pending.thread;
    if (thread !== undefined && openedReplies[openedOnPage.indexOf(thread)]?.isFetching) {
      return;
    }
    focusAfter.current = null;
    if (thread !== undefined) {
      const focused = document.activeElement;
      if (focused && focused !== document.body && focused.id !== controlId(thread, 'more')) {
        return;
      }
    }
    const id = typeof pending.target === 'string' ? pending.target : pending.target();
    const candidates = thread === undefined ? [id] : [id, controlId(thread, 'more'), commentArticleId(thread)];
    for (const candidate of candidates) {
      const element = candidate === undefined ? null : document.getElementById(candidate);
      if (element) {
        element.focus();
        return;
      }
    }
  }, [
    focusRequest,
    data,
    editing,
    replyTo,
    page,
    comments.isPlaceholderData,
    comments.isFetching,
    openedOnPage,
    openedReplies,
  ]);

  const goToPage = (next: number) =>
    setSearchParams((current) => withParam(current, COMMENT_PAGE_PARAM, next > 1 ? String(next) : null), {
      replace: true,
    });

  /** The page as the server sent it last — already reloaded when a write's own callbacks run. */
  const latestPage = () => queryClient.getQueryData<CommentThreadPage>(taskKeys.commentPage(task.id, page - 1));

  /** A comment as the server sent it last: in an opened thread's replies (reloaded with the page) or on the page. */
  const latestComment = (commentId: string) =>
    findComment(
      latestPage(),
      commentId,
      openedOnPage.map((threadId) => queryClient.getQueryData(commentRepliesQuery(task.id, threadId).queryKey)),
    );

  /** Opens a thread — every reply read, in place of the page's first few; already open, reads it again. */
  const openThread = (threadId: string) => {
    const replies = repliesOf(threadId);
    if (replies) {
      void replies.refetch();
    } else {
      setOpened((current) => new Set(current).add(threadId));
    }
  };

  /** "Show N more replies" (or "retry"): the first reply the screen did not show yet gets the focus once it is there. */
  const showMore = (threadId: string, shown: number) => {
    openThread(threadId);
    requestFocus(
      () => {
        const reply = queryClient.getQueryData(commentRepliesQuery(task.id, threadId).queryKey)?.[shown];
        return reply ? commentArticleId(reply.id) : undefined;
      },
      { thread: threadId },
    );
  };

  const refusedOutright = (error: unknown) =>
    isApiError(error, 'TASK_ARCHIVED') || isApiError(error, 'PROJECT_ARCHIVED') || isApiError(error, 'ACCESS_DENIED');

  const submitNew = (body: string, form: CommentFormControls) => {
    setFormError(null);
    create.mutate(
      { body },
      {
        onSuccess: (saved) => {
          form.reset();
          notifySuccess(t('created'));
          // New comments come last (oldest first): show the page that has it and give it the focus.
          const total = Math.max(latestPage()?.totalElements ?? 0, 1);
          const last = Math.ceil(total / COMMENTS_PAGE_SIZE);
          requestFocus(commentArticleId(saved.id), { page: last });
          if (last !== page) {
            goToPage(last);
          }
        },
        onError: (error) => {
          if (!form.placeAtField(error)) {
            setFormError({ form: NEW_COMMENT_ID, error });
          }
        },
      },
    );
  };

  const submitReply = (thread: CommentThread, body: string, form: CommentFormControls) => {
    setFormError(null);
    create.mutate(
      { body, parentCommentId: thread.id },
      {
        onSuccess: (saved) => {
          setReplyTo(null);
          notifySuccess(t('replied'));
          // New replies come last: past the thread's first few the page does not carry it, so the thread opens (every
          // reply read) and the new one gets the focus when it is there — like a new comment on a later page.
          const latest = latestPage()?.items.find((item) => item.id === thread.id);
          if (latest && !latest.replies.some((reply) => reply.id === saved.id) && !repliesOf(thread.id)) {
            openThread(thread.id);
          }
          requestFocus(commentArticleId(saved.id), { thread: thread.id });
        },
        onError: (error) => {
          if (isApiError(error, 'COMMENT_DELETED') || refusedOutright(error)) {
            setReplyTo(null);
            notifyError(isApiError(error, 'COMMENT_DELETED') ? t('errors.parentDeleted') : errorText(error).message);
            requestFocus(commentArticleId(thread.id));
            return;
          }
          if (!form.placeAtField(error)) {
            setFormError({ form: controlId(thread.id, 'reply'), error });
          }
        },
      },
    );
  };

  const submitEdit = (comment: Comment, body: string, version: number, form: CommentFormControls | null) => {
    setFormError(null);
    update.mutate(
      { commentId: comment.id, body, version },
      {
        onSuccess: () => {
          setEditing(null);
          setConflict(null);
          notifySuccess(t('updated'));
          requestFocus(controlId(comment.id, 'edit'));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            // The list is already the latest: choose between my text on top of it and the latest text (FR-345).
            setConflict({ commentId: comment.id, body });
            return;
          }
          setConflict(null);
          if (isApiError(error, 'COMMENT_DELETED') || isApiError(error, 'RESOURCE_NOT_FOUND') || refusedOutright(error)) {
            setEditing(null);
            notifyError(
              isApiError(error, 'COMMENT_DELETED')
                ? t('errors.deleted')
                : isApiError(error, 'RESOURCE_NOT_FOUND')
                  ? t('errors.gone')
                  : errorText(error).message,
            );
            requestFocus(commentArticleId(comment.id));
            return;
          }
          if (!form?.placeAtField(error)) {
            setFormError({ form: controlId(comment.id, 'edit'), error });
          }
        },
      },
    );
  };

  const reapply = () => {
    if (!conflict) {
      return;
    }
    const latest = latestComment(conflict.commentId);
    if (!latest || latest.deleted) {
      setConflict(null);
      setEditing(null);
      notifyError(t('errors.deleted'));
      return;
    }
    submitEdit(latest, conflict.body, latest.version, null);
  };

  const confirmDelete = async (target: Comment) => {
    // The latest version the screen knows: after a conflict the list was reloaded, so a second try can succeed.
    const latest = latestComment(target.id) ?? target;
    await remove.mutateAsync({ commentId: target.id, version: latest.version });
    setDeleting(null);
    notifySuccess(t('removed'));
  };

  if (comments.isPending) {
    return (
      <Stack gap="sm" role="status">
        <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
        {[0, 1, 2].map((index) => (
          <Skeleton key={index} height={64} aria-hidden="true" />
        ))}
      </Stack>
    );
  }
  if (!data) {
    return <ErrorAlert error={comments.error} onRetry={() => void comments.refetch()} />;
  }

  const viewProps = {
    task,
    project,
    meId: me.id,
    editing,
    formError,
    updating: update.isPending,
    onReply: (thread: Comment) => {
      setFormError(null);
      setReplyTo(thread.id);
    },
    onEdit: (comment: Comment) => {
      setFormError(null);
      setConflict(null);
      setEditing(comment.id);
    },
    onCancelEdit: (comment: Comment) => {
      setEditing(null);
      setFormError(null);
      requestFocus(controlId(comment.id, 'edit'));
    },
    onSubmitEdit: (comment: Comment, body: string, form: CommentFormControls) =>
      submitEdit(comment, body, comment.version, form),
    onDelete: (comment: Comment) => setDeleting(comment),
  };

  return (
    <Stack gap="md">
      {comments.isError ? <ErrorAlert error={comments.error} onRetry={() => void comments.refetch()} /> : null}
      {data.totalElements > 0 ? <Text size="sm">{t('list.total', { count: data.totalElements })}</Text> : null}
      {data.totalElements === 0 ? (
        <Text size="sm" fw={500}>
          {writable ? t('list.empty') : t('list.emptyReadOnly')}
        </Text>
      ) : data.items.length === 0 ? (
        <Group gap="sm">
          <Text size="sm">{t('list.pageEmpty')}</Text>
          <Button size="compact-sm" variant="default" onClick={() => goToPage(1)}>
            {t('list.firstPage')}
          </Button>
        </Group>
      ) : (
        <Stack component="ol" gap="md" aria-label={t('list.label')} m={0} p={0} style={{ listStyle: 'none' }}>
          {data.items.map((thread) => {
            const all = repliesOf(thread.id);
            // An opened thread shows every reply once they are read; until then (or if reading failed) the first few.
            const replies = all?.data ?? thread.replies;
            const loading = all?.isFetching ?? false;
            // Reading them failed. A retry is a new attempt: without replies shown it starts over as loading.
            const failed = all?.isError === true;
            const hidden = thread.replyCount - replies.length;
            return (
              <li key={thread.id}>
                <Stack gap="xs">
                  <CommentView comment={thread} isReply={false} {...viewProps} />
                  {replies.length > 0 ? (
                    <Stack
                      component="ol"
                      gap="xs"
                      aria-label={
                        thread.deleted
                          ? t('list.deletedRepliesLabel')
                          : t('list.repliesLabel', { author: thread.author.displayName })
                      }
                      m={0}
                      ml={{ base: 'sm', sm: 'xl' }}
                      pl="md"
                      style={{ listStyle: 'none', borderLeft: '2px solid var(--mantine-color-default-border)' }}
                    >
                      {replies.map((reply) => (
                        <li key={reply.id}>
                          <CommentView comment={reply} isReply {...viewProps} />
                        </li>
                      ))}
                    </Stack>
                  ) : null}
                  {/* Not while an opened thread reloads the replies it shows (the page may already count a new one). */}
                  {failed || (hidden > 0 && !(loading && all?.data)) ? (
                    <MoreReplies
                      id={controlId(thread.id, 'more')}
                      count={hidden}
                      loading={loading}
                      error={failed ? all.error : null}
                      onShow={() => showMore(thread.id, replies.length)}
                    />
                  ) : null}
                  {replyTo === thread.id && canReply(thread, project, task) ? (
                    <Box ml={{ base: 'sm', sm: 'xl' }} pl="md">
                      <CommentForm
                        id={`${controlId(thread.id, 'reply')}-text`}
                        label={t('form.replyLabel')}
                        submitLabel={t('form.replySubmit')}
                        pending={create.isPending}
                        error={formError?.form === controlId(thread.id, 'reply') ? formError.error : null}
                        errorOverrides={FORM_ERRORS}
                        focusOnMount
                        onCancel={() => {
                          setReplyTo(null);
                          setFormError(null);
                          requestFocus(controlId(thread.id, 'reply'));
                        }}
                        onSubmit={(body, form) => submitReply(thread, body, form)}
                      />
                    </Box>
                  ) : null}
                </Stack>
              </li>
            );
          })}
        </Stack>
      )}
      <LabelledPagination label={t('list.pagination')} page={page} totalPages={data.totalPages} onChange={goToPage} />
      {writable ? (
        <CommentForm
          id={NEW_COMMENT_ID}
          label={t('form.newLabel')}
          description={t('form.newHint', LIMITS)}
          submitLabel={t('form.submit')}
          pending={create.isPending && !create.variables?.parentCommentId}
          error={formError?.form === NEW_COMMENT_ID ? formError.error : null}
          errorOverrides={FORM_ERRORS}
          onSubmit={submitNew}
        />
      ) : (
        <Text size="sm">{project.archived ? t('readOnly.projectArchived') : t('readOnly.taskArchived')}</Text>
      )}
      <ConfirmDialog
        opened={deleting !== null}
        targetKey={deleting?.id ?? ''}
        title={t('delete.title')}
        confirmLabel={t('delete.confirm')}
        danger
        onConfirm={() => (deleting ? confirmDelete(deleting) : Promise.resolve())}
        onClose={() => setDeleting(null)}
        // The deleted comment keeps its place as a placeholder: the focus goes there.
        focusAfterSuccess={() => (deleting ? document.getElementById(commentArticleId(deleting.id)) : null)}
        errorOverrides={{ RESOURCE_NOT_FOUND: 'comment:errors.gone' }}
      >
        <Text size="sm">{t('delete.description')}</Text>
      </ConfirmDialog>
      <ConflictDialog
        opened={conflict !== null}
        reapplying={update.isPending}
        onReapply={reapply}
        onDiscard={() => {
          const commentId = conflict?.commentId;
          setConflict(null);
          setEditing(null);
          if (commentId) {
            requestFocus(commentArticleId(commentId));
          }
        }}
        onClose={() => setConflict(null)}
      />
    </Stack>
  );
}

interface MoreRepliesProps {
  /** The button's id (focused after a failed load, the first reply it brings otherwise). */
  id: string;
  /** Replies of the thread the screen does not show. */
  count: number;
  /** Its replies are being read. */
  loading: boolean;
  /** Why the last attempt to read them failed (the button then tries again), or `null`. */
  error: unknown;
  onShow: () => void;
}

/**
 * "Show N more replies" under the replies of a thread whose page carried only its first few (D-080). One button through
 * every state, so the focus never drops: busy while the replies come (`aria-disabled` and a spinner — a native
 * `disabled`, as Mantine's `loading` sets, would throw the focus out), "Retry" under the reason when they did not come.
 * Its name is its visible text (WCAG 2.5.3 — no `aria-label`); the loading note is a status, the failure an alert.
 */
function MoreReplies({ id, count, loading, error, onShow }: MoreRepliesProps) {
  const { t } = useTranslation('comment');
  const { t: tCommon } = useTranslation();
  const failed = error !== null;

  return (
    <Stack gap="xs" ml={{ base: 'sm', sm: 'xl' }} pl="md">
      {failed && !loading ? <ErrorAlert error={error} title={t('list.repliesFailed')} /> : null}
      <Group gap="xs">
        <Button
          id={id}
          size="compact-sm"
          variant="subtle"
          aria-disabled={loading || undefined}
          rightSection={loading ? <Loader size={12} aria-hidden="true" /> : undefined}
          onClick={loading ? undefined : onShow}
        >
          {failed ? tCommon('actions.retry') : t('list.moreReplies', { count })}
        </Button>
        <Text size="xs" role="status">
          {loading ? t('list.repliesLoading') : null}
        </Text>
      </Group>
    </Stack>
  );
}

interface CommentViewProps {
  comment: Comment;
  isReply: boolean;
  task: Task;
  project: Project;
  meId: string;
  editing: string | null;
  formError: { form: string; error: unknown } | null;
  updating: boolean;
  onReply: (comment: Comment) => void;
  onEdit: (comment: Comment) => void;
  onCancelEdit: (comment: Comment) => void;
  onSubmitEdit: (comment: Comment, body: string, form: CommentFormControls) => void;
  onDelete: (comment: Comment) => void;
}

/**
 * One comment as an article named by its author and time: the author's display name, when it was written and — if
 * edited — when it was edited, in my time zone (FR-207); the text as text; its files; and the actions I may take.
 */
function CommentView({
  comment,
  isReply,
  task,
  project,
  meId,
  editing,
  formError,
  updating,
  onReply,
  onEdit,
  onCancelEdit,
  onSubmitEdit,
  onDelete,
}: CommentViewProps) {
  const { t } = useTranslation('comment');
  const { t: tAttachment } = useTranslation('attachment');
  const { dateTime } = useFormatters();

  if (comment.deleted) {
    return (
      <Paper
        component="article"
        id={commentArticleId(comment.id)}
        tabIndex={-1}
        aria-label={t('item.deletedLabel')}
        withBorder
        p="sm"
        bg="var(--tf-surface-muted)"
      >
        <Text size="sm" fs="italic">
          {t('item.deleted')}
        </Text>
      </Paper>
    );
  }

  const time = dateTime(comment.createdAt);
  const isEditing = editing === comment.id;
  const replyable = !isReply && canReply(comment, project, task);
  const editable = canEditComment(comment, meId, project, task);
  const deletable = canDeleteComment(comment, meId, project, task);
  const attachable = canAttachToComment(comment, meId, project, task);

  return (
    <Paper
      component="article"
      id={commentArticleId(comment.id)}
      tabIndex={-1}
      aria-label={t(isReply ? 'item.replyLabel' : 'item.label', { author: comment.author.displayName, time })}
      withBorder
      p="sm"
    >
      <Stack gap="xs">
        <Group gap="xs" wrap="wrap">
          <Text size="sm" fw={700}>
            {comment.author.displayName}
          </Text>
          <Text size="xs">
            <time dateTime={comment.createdAt}>{time}</time>
          </Text>
          {comment.editedAt ? (
            <Text size="xs">
              {t('item.editedAt', { time: dateTime(comment.editedAt) })}
            </Text>
          ) : null}
        </Group>
        {isEditing ? (
          <CommentForm
            id={`${controlId(comment.id, 'edit')}-text`}
            label={t('form.editLabel')}
            submitLabel={t('form.save')}
            defaultBody={comment.body ?? ''}
            pending={updating}
            error={formError?.form === controlId(comment.id, 'edit') ? formError.error : null}
            errorOverrides={FORM_ERRORS}
            focusOnMount
            onCancel={() => onCancelEdit(comment)}
            onSubmit={(body, form) => onSubmitEdit(comment, body, form)}
          />
        ) : (
          // Plain text as a text node — never HTML (D-024): line breaks kept, long words wrapped.
          <Text component="div" size="sm" style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
            {comment.body}
          </Text>
        )}
        {comment.attachments.length > 0 ? (
          <AttachmentListing
            attachments={comment.attachments}
            task={task}
            project={project}
            variant="compact"
            label={t('item.attachmentsLabel')}
            idPrefix={controlId(comment.id, 'files')}
            fallbackFocusId={commentArticleId(comment.id)}
          />
        ) : null}
        {attachable && !isEditing ? (
          comment.attachments.length >= LIMITS.commentAttachmentsMax ? (
            <Text size="xs">{tAttachment('upload.commentLimitReached', LIMITS)}</Text>
          ) : (
            <AttachmentUploader
              id={controlId(comment.id, 'upload')}
              target={{ kind: 'comment', taskId: task.id, commentId: comment.id }}
              projectId={project.id}
              label={tAttachment('upload.commentButton')}
            />
          )
        ) : null}
        {!isEditing && (replyable || editable || deletable) ? (
          <Group gap="xs">
            {replyable ? (
              <Button id={controlId(comment.id, 'reply')} size="compact-sm" variant="subtle" onClick={() => onReply(comment)}>
                {t('item.reply')}
              </Button>
            ) : null}
            {editable ? (
              <Button id={controlId(comment.id, 'edit')} size="compact-sm" variant="subtle" onClick={() => onEdit(comment)}>
                {t('item.edit')}
              </Button>
            ) : null}
            {deletable ? (
              <Button size="compact-sm" variant="subtle" onClick={() => onDelete(comment)}>
                {t('item.delete')}
              </Button>
            ) : null}
          </Group>
        ) : null}
      </Stack>
    </Paper>
  );
}
