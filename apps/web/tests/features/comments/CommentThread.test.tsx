import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import {
  attachment,
  comment,
  installCollaboration,
  KIM,
  LEE,
  ME,
  REPLY_PREVIEW_SIZE,
} from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
import {
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  project,
  projectMember,
  task,
  TASK_ID,
  teamWorkspace,
  transitionConfig,
  USER,
  workflowStatuses,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Attachment = components['schemas']['Attachment'];
type Comment = components['schemas']['Comment'];
type CurrentUser = components['schemas']['CurrentUser'];
type ProjectRole = components['schemas']['ProjectRole'];
type UserSummary = components['schemas']['UserSummary'];

interface Setup {
  role?: ProjectRole;
  archived?: boolean;
  projectArchived?: boolean;
  comments?: Comment[];
  /** Files of the task and its comments (each comment shows its own). */
  attachments?: Attachment[];
  path?: string;
  /** The signed-in user (an English account to see the screen in English). */
  user?: CurrentUser;
}

async function openTask({
  role = 'MANAGER',
  archived = false,
  projectArchived = false,
  comments = [],
  attachments = [],
  path,
  user = USER,
}: Setup = {}) {
  const api = installFakeApi({ user, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on(
    'GET',
    '/tasks/:taskId',
    json(task({ archived, archivedAt: archived ? '2026-10-31T00:00:00Z' : null })),
  );
  installNoDependencies(api);
  api.on('GET', '/projects/:projectId', json(project({ myRole: role, archived: projectArchived })));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember(), projectMember()] }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const server = installCollaboration(api, { role, archived, comments, attachments });
  const view = renderRoute(path ?? `/tasks/${TASK_ID}`);
  await screen.findByRole('heading', { level: 1, name: task().title });
  return { api, server, ...view, user: userEvent.setup() };
}

function commentsPanel() {
  return screen.getByRole('tabpanel', { name: '댓글' });
}

function article(name: string | RegExp) {
  return within(commentsPanel()).findByRole('article', { name });
}

/** The action buttons of a comment (not its file controls), by their names. */
function actions(item: HTMLElement): string[] {
  return within(item)
    .queryAllByRole('button')
    .map((button) => button.textContent ?? '')
    .filter((name) => ['답글', '수정', '삭제'].includes(name));
}

describe('comment threads (SCR-15, TS-11)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows the text as text — markup in a comment never becomes an element (D-024, NFR-014)', async () => {
    const script = '<script>window.__commentPwned = true</script>';
    const image = '<img src="x" onerror="window.__commentPwned = true">';
    await openTask({ comments: [comment({ body: `${script}\n${image}\n**굵게** <b>굵게</b>` })] });

    const item = await article(/^김철수 님의 댓글/);
    expect(item.textContent).toContain(script);
    expect(item.textContent).toContain(image);
    expect(item.textContent).toContain('**굵게** <b>굵게</b>');
    expect(item.querySelector('script, img, b, strong')).toBeNull();
    expect(document.querySelector('img[onerror], script[src], [onerror]')).toBeNull();
    expect((window as { __commentPwned?: boolean }).__commentPwned).toBeUndefined();
  });

  it('lists top-level comments oldest first with their replies one level down, author and time in my zone', async () => {
    const first = comment({ body: '부모 의견', author: KIM, createdAt: '2026-11-01T01:00:00Z' });
    const second = comment({ body: '두 번째 의견', author: LEE, createdAt: '2026-11-01T02:00:00Z' });
    const replyA = comment({ body: '첫 답글', author: ME, parentCommentId: first.id, createdAt: '2026-11-01T01:30:00Z' });
    const replyB = comment({ body: '둘째 답글', author: LEE, parentCommentId: first.id, createdAt: '2026-11-01T01:40:00Z' });
    await openTask({ comments: [second, replyB, first, replyA] });

    await article(/^김철수 님의 댓글/);
    const list = within(commentsPanel()).getByRole('list', { name: '댓글 목록(오래된 순)' });
    // Asia/Seoul (the account's zone): 01:00Z is 10:00 in the morning.
    expect(within(list).getAllByRole('article').map((item) => normalizeSpaces(item.getAttribute('aria-label')))).toEqual([
      '김철수 님의 댓글, 2026. 11. 1. 오전 10:00',
      '홍길동 님의 답글, 2026. 11. 1. 오전 10:30',
      '이영희 님의 답글, 2026. 11. 1. 오전 10:40',
      '이영희 님의 댓글, 2026. 11. 1. 오전 11:00',
    ]);
    const replies = within(list).getByRole('list', { name: '김철수 님 댓글의 답글' });
    expect(within(replies).getAllByRole('article')).toHaveLength(2);
    expect(replies).toHaveTextContent('첫 답글');
    expect(replies).toHaveTextContent('둘째 답글');
    // One level only: replies offer no "Reply" (TS-11, E2E-10 "답글에 답글 UI 없음").
    for (const reply of within(replies).getAllByRole('article')) {
      expect(within(reply).queryByRole('button', { name: '답글' })).not.toBeInTheDocument();
    }
    const parent = await article(/^김철수 님의 댓글/);
    expect(within(parent).getByRole('button', { name: '답글' })).toBeInTheDocument();
    expect(parent.querySelector('time')).toHaveAttribute('datetime', '2026-11-01T01:00:00Z');
    expect(within(commentsPanel()).getByText('댓글 2개(답글 제외)')).toBeInTheDocument();
  });

  it('keeps a deleted comment as "deleted comment" with its replies, without its text or actions', async () => {
    const gone = comment({ author: KIM, body: '지워질 비밀', deleted: true, deletedAt: '2026-11-01T04:00:00Z' });
    const reply = comment({ body: '남는 답글', author: LEE, parentCommentId: gone.id, createdAt: '2026-11-01T02:00:00Z' });
    await openTask({ comments: [gone, reply] });

    const placeholder = await article('삭제된 댓글');
    expect(placeholder).toHaveTextContent('삭제된 댓글입니다.');
    expect(commentsPanel()).not.toHaveTextContent('지워질 비밀');
    expect(within(placeholder).queryAllByRole('button')).toHaveLength(0);
    expect(within(commentsPanel()).getByRole('list', { name: '삭제된 댓글의 답글' })).toHaveTextContent('남는 답글');
  });

  it('says "edited" with the time of the last edit (FR-204, FR-207)', async () => {
    await openTask({
      comments: [comment({ author: ME, body: '고친 의견', editedAt: '2026-11-01T03:15:00Z', version: 1 })],
    });

    const item = await article(/^홍길동 님의 댓글/);
    expect(normalizeSpaces(item.textContent)).toContain('수정됨 (2026. 11. 1. 오후 12:15)');
  });

  it('starts empty with "첫 댓글을 남겨 보세요" and posts the text exactly as typed (author = me, FR-202)', async () => {
    const { api, user } = await openTask();

    expect(await within(commentsPanel()).findByText('첫 댓글을 남겨 보세요')).toBeInTheDocument();
    const box = within(commentsPanel()).getByRole('textbox', { name: '댓글 작성' });
    await user.type(box, '  첫 줄{Enter}둘째 줄 <b>그대로</b>');
    await user.click(within(commentsPanel()).getByRole('button', { name: '댓글 등록' }));

    expect(await screen.findByText('댓글을 등록했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/tasks/:taskId/comments')[0]?.body).toEqual({ body: '  첫 줄\n둘째 줄 <b>그대로</b>' });
    const created = await article(/^홍길동 님의 댓글/);
    expect(created.textContent).toContain('둘째 줄 <b>그대로</b>');
    expect(created.querySelector('b')).toBeNull();
    await waitFor(() => expect(created).toHaveFocus());
    expect(within(commentsPanel()).getByRole('textbox', { name: '댓글 작성' })).toHaveValue('');
  });

  it('refuses a blank or too long comment before sending it (contract 1–10,000 characters, `\\S`)', async () => {
    const { api, user } = await openTask();
    const box = await within(commentsPanel()).findByRole('textbox', { name: '댓글 작성' });

    await user.type(box, '   ');
    await user.click(within(commentsPanel()).getByRole('button', { name: '댓글 등록' }));
    expect(await within(commentsPanel()).findByText('내용을 입력하세요.')).toBeInTheDocument();

    await user.clear(box);
    await user.click(box);
    await user.paste('가'.repeat(10_001));
    await user.click(within(commentsPanel()).getByRole('button', { name: '댓글 등록' }));
    expect(await within(commentsPanel()).findByText('댓글은 10000자 이하여야 합니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/tasks/:taskId/comments')).toHaveLength(0);
  });

  it('replies to a top-level comment with its id as the parent', async () => {
    const parent = comment({ body: '부모 의견', author: KIM });
    const { api, user } = await openTask({ comments: [parent] });

    await user.click(within(await article(/^김철수 님의 댓글/)).getByRole('button', { name: '답글' }));
    const box = await within(commentsPanel()).findByRole('textbox', { name: '답글 작성' });
    await waitFor(() => expect(box).toHaveFocus());
    await user.type(box, '동의합니다');
    await user.click(within(commentsPanel()).getByRole('button', { name: '답글 등록' }));

    expect(await screen.findByText('답글을 등록했습니다.')).toBeInTheDocument();
    expect(api.callsTo('POST', '/tasks/:taskId/comments')[0]?.body).toEqual({
      body: '동의합니다',
      parentCommentId: parent.id,
    });
    const replies = await within(commentsPanel()).findByRole('list', { name: '김철수 님 댓글의 답글' });
    const reply = within(replies).getByRole('article', { name: /^홍길동 님의 답글/ });
    expect(reply).toHaveTextContent('동의합니다');
    expect(within(reply).queryByRole('button', { name: '답글' })).not.toBeInTheDocument();
    expect(within(commentsPanel()).queryByRole('textbox', { name: '답글 작성' })).not.toBeInTheDocument();
  });

  it('tells when the comment being replied to was deleted meanwhile (409 COMMENT_DELETED)', async () => {
    const parent = comment({ body: '부모 의견', author: KIM });
    const { server, user } = await openTask({ comments: [parent] });

    await user.click(within(await article(/^김철수 님의 댓글/)).getByRole('button', { name: '답글' }));
    await user.type(await within(commentsPanel()).findByRole('textbox', { name: '답글 작성' }), '늦은 답글');
    server.comments = server.comments.map((item) => ({ ...item, deleted: true, deletedAt: '2026-11-01T04:00:00Z' }));
    await user.click(within(commentsPanel()).getByRole('button', { name: '답글 등록' }));

    expect(
      await screen.findByText('답글을 달려던 댓글이 삭제되었습니다. 목록을 다시 불러왔습니다.'),
    ).toBeInTheDocument();
    expect(await article('삭제된 댓글')).toBeInTheDocument();
  });

  it.each([
    ['MANAGER', ['답글', '삭제'], ['답글', '수정', '삭제']],
    ['MEMBER', ['답글'], ['답글', '수정', '삭제']],
    ['VIEWER', ['답글'], ['답글', '수정', '삭제']],
  ] as const)(
    'as %s: no edit on someone else\'s comment, delete only own (or anyone\'s as MANAGER — FR-204, FR-205)',
    async (role, others, own) => {
      await openTask({
        role,
        comments: [
          comment({ body: '남의 의견', author: KIM, createdAt: '2026-11-01T01:00:00Z' }),
          comment({ body: '내 의견', author: ME, createdAt: '2026-11-01T02:00:00Z' }),
        ],
      });

      expect(actions(await article(/^김철수 님의 댓글/))).toEqual([...others]);
      expect(actions(await article(/^홍길동 님의 댓글/))).toEqual([...own]);
      // Everyone in the project writes comments, viewers too (FR-202).
      expect(within(commentsPanel()).getByRole('textbox', { name: '댓글 작성' })).toBeInTheDocument();
    },
  );

  it('edits my comment with its version and keeps the latest one on a conflict (409 → reapply, D-009)', async () => {
    const mine = comment({ author: ME, body: '원래 의견' });
    const { api, server, user } = await openTask({ comments: [mine] });

    const item = await article(/^홍길동 님의 댓글/);
    await user.click(within(item).getByRole('button', { name: '수정' }));
    const box = within(item).getByRole('textbox', { name: '댓글 수정' });
    expect(box).toHaveValue('원래 의견');
    await waitFor(() => expect(box).toHaveFocus());
    server.touch(mine.id, { body: '다른 탭에서 고침' });
    await user.clear(box);
    await user.type(box, '내가 고친 의견');
    await user.click(within(item).getByRole('button', { name: '저장' }));

    const dialog = await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' });
    await user.click(within(dialog).getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('댓글을 수정했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/comments/:commentId').map((call) => call.body)).toEqual([
      { version: 0, body: '내가 고친 의견' },
      { version: 1, body: '내가 고친 의견' },
    ]);
    const saved = await article(/^홍길동 님의 댓글/);
    await waitFor(() => expect(saved).toHaveTextContent('내가 고친 의견'));
    expect(saved).toHaveTextContent('수정됨');
    await waitFor(() => expect(within(saved).getByRole('button', { name: '수정' })).toHaveFocus());
  });

  it('drops my edit on a conflict when I choose "버리기" and shows the latest text', async () => {
    const mine = comment({ author: ME, body: '원래 의견' });
    const { server, user } = await openTask({ comments: [mine] });

    const item = await article(/^홍길동 님의 댓글/);
    await user.click(within(item).getByRole('button', { name: '수정' }));
    server.touch(mine.id, { body: '다른 탭에서 고침' });
    await user.type(within(item).getByRole('textbox', { name: '댓글 수정' }), ' 덧붙임');
    await user.click(within(item).getByRole('button', { name: '저장' }));
    await user.click(
      within(await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' })).getByRole('button', {
        name: '버리기',
      }),
    );

    const latest = await article(/^홍길동 님의 댓글/);
    await waitFor(() => expect(latest).toHaveTextContent('다른 탭에서 고침'));
    expect(within(latest).queryByRole('textbox')).not.toBeInTheDocument();
  });

  it('deletes my comment with ?version= after confirming; the placeholder keeps the replies and takes the focus', async () => {
    const mine = comment({ author: ME, body: '지울 의견' });
    const reply = comment({ author: KIM, body: '답글은 남는다', parentCommentId: mine.id, createdAt: '2026-11-01T02:00:00Z' });
    const { api, user } = await openTask({ comments: [mine, reply] });

    await user.click(within(await article(/^홍길동 님의 댓글/)).getByRole('button', { name: '삭제' }));
    const dialog = await screen.findByRole('dialog', { name: '댓글 삭제' });
    expect(dialog).toHaveTextContent('답글은 그대로 남습니다.');
    await user.click(within(dialog).getByRole('button', { name: '삭제' }));

    expect(await screen.findByText('댓글을 삭제했습니다.')).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/comments/:commentId')[0]?.query.get('version')).toBe('0');
    const placeholder = await article('삭제된 댓글');
    await waitFor(() => expect(placeholder).toHaveFocus());
    expect(within(commentsPanel()).getByRole('list', { name: '삭제된 댓글의 답글' })).toHaveTextContent('답글은 남는다');
  });

  it('says so when the comment changed before the deletion (409) and deletes it with the latest version on retry', async () => {
    const mine = comment({ author: ME, body: '지울 의견' });
    const { api, server, user } = await openTask({ comments: [mine] });

    await user.click(within(await article(/^홍길동 님의 댓글/)).getByRole('button', { name: '삭제' }));
    const dialog = await screen.findByRole('dialog', { name: '댓글 삭제' });
    server.touch(mine.id, { body: '그사이 고친 의견' });
    await user.click(within(dialog).getByRole('button', { name: '삭제' }));

    expect(
      await within(dialog).findByText('다른 곳에서 먼저 변경되었습니다. 최신 내용을 확인한 뒤 다시 시도해 주세요.'),
    ).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: '삭제' }));

    expect(await screen.findByText('댓글을 삭제했습니다.')).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/comments/:commentId').map((call) => call.query.get('version'))).toEqual(['0', '1']);
  });

  it.each([
    ['an archived task', { archived: true }, '보관된 업무에는 댓글을 쓰거나 고칠 수 없습니다.'],
    ['an archived project', { projectArchived: true }, '보관된 프로젝트의 업무에는 댓글을 쓰거나 고칠 수 없습니다.'],
  ])('is read-only on %s (FR-206)', async (_case, setup, note) => {
    await openTask({ ...setup, comments: [comment({ author: ME, body: '내 의견' })] });

    const item = await article(/^홍길동 님의 댓글/);
    expect(within(item).queryAllByRole('button')).toHaveLength(0);
    expect(within(commentsPanel()).queryByRole('textbox')).not.toBeInTheDocument();
    expect(within(commentsPanel()).getByText(note)).toBeInTheDocument();
  });

  it('says "댓글이 없습니다." instead of inviting a comment that cannot be written', async () => {
    await openTask({ archived: true });

    expect(await within(commentsPanel()).findByText('댓글이 없습니다.')).toBeInTheDocument();
    expect(within(commentsPanel()).queryByText('첫 댓글을 남겨 보세요')).not.toBeInTheDocument();
  });

  it('shows a failed load with a retry', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
    api.on('GET', '/tasks/:taskId', json(task()));
    installNoDependencies(api);
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
    api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
    api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
    api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
    installCollaboration(api);
    api.on('GET', '/tasks/:taskId/comments', problem(500, 'INTERNAL_ERROR', { traceId: 'trace-comments' }));
    renderRoute(`/tasks/${TASK_ID}`);
    const user = userEvent.setup();

    expect(await within(await screen.findByRole('tabpanel', { name: '댓글' })).findByText(
      '서버에서 예상하지 못한 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.',
    )).toBeInTheDocument();
    expect(commentsPanel()).toHaveTextContent('오류 추적 ID: trace-comments');
    installCollaboration(api, { comments: [comment({ body: '이제 보인다' })] });
    await user.click(within(commentsPanel()).getByRole('button', { name: '다시 시도' }));

    expect(await within(commentsPanel()).findByText('이제 보인다')).toBeInTheDocument();
  });

  it('pages through top-level comments with the page in the URL (commentPage)', async () => {
    const many = Array.from({ length: 21 }, (_, index) =>
      comment({ body: `의견 ${index + 1}`, createdAt: `2026-11-01T01:${String(index).padStart(2, '0')}:00Z` }),
    );
    const { api, router, user } = await openTask({ comments: many });

    expect(await within(commentsPanel()).findByText('의견 1')).toBeInTheDocument();
    expect(within(commentsPanel()).queryByText('의견 21')).not.toBeInTheDocument();
    const pages = within(commentsPanel()).getByRole('navigation', { name: '댓글 페이지' });
    await user.click(within(pages).getByRole('button', { name: '2 페이지' }));

    expect(await within(commentsPanel()).findByText('의견 21')).toBeInTheDocument();
    expect(router.state.location.search).toBe('?commentPage=2');
    expect(api.callsTo('GET', '/tasks/:taskId/comments').at(-1)?.query.get('page')).toBe('1');
  });

  it('shows the page with a new comment — the last one — and focuses it', async () => {
    const twenty = Array.from({ length: 20 }, (_, index) =>
      comment({ body: `의견 ${index + 1}`, createdAt: `2026-11-01T01:${String(index).padStart(2, '0')}:00Z` }),
    );
    const { router, user } = await openTask({ comments: twenty });

    await user.type(await within(commentsPanel()).findByRole('textbox', { name: '댓글 작성' }), '스물한 번째');
    await user.click(within(commentsPanel()).getByRole('button', { name: '댓글 등록' }));

    const created = await article(/^홍길동 님의 댓글/);
    expect(created).toHaveTextContent('스물한 번째');
    expect(router.state.location.search).toBe('?commentPage=2');
    await waitFor(() => expect(created).toHaveFocus());
  });
});

/** `at` + `minutes`, as the server writes times (`…:00Z`). */
function minutesAfter(at: string, minutes: number): string {
  return new Date(Date.parse(at) + minutes * 60_000).toISOString().replace('.000Z', 'Z');
}

/** 김철수's comment and `count` replies to it a minute apart, oldest first: "답글 1" …, by 이영희 unless `by` says. */
function longThread(count: number, by: (index: number) => UserSummary = () => LEE) {
  const parent = comment({ body: '부모 의견', author: KIM, createdAt: '2026-11-01T01:00:00Z' });
  const replies = Array.from({ length: count }, (_, index) =>
    comment({
      body: `답글 ${index + 1}`,
      author: by(index),
      parentCommentId: parent.id,
      createdAt: minutesAfter('2026-11-01T02:00:00Z', index),
    }),
  );
  return { parent, replies, comments: [parent, ...replies] };
}

function repliesList(name = '김철수 님 댓글의 답글') {
  return within(commentsPanel()).getByRole('list', { name });
}

/** The texts of the replies a list shows, in order ("답글 N" — deleted ones show none). */
function shownReplies(list: HTMLElement): string[] {
  return within(list)
    .queryAllByText(/^답글 \d+$/)
    .map((item) => item.textContent ?? '');
}

function texts(from: number, to: number): string[] {
  return Array.from({ length: to - from + 1 }, (_, index) => `답글 ${from + index}`);
}

function replyCalls(api: FakeApi): string[] {
  return api
    .callsTo('GET', '/comments/:commentId/replies')
    .map((call) => `${call.path}?page=${call.query.get('page')}&size=${call.query.get('size')}`);
}

/** A response the test lets go when it wants: the replies of the thread, all on one page. */
function heldReplies(replies: Comment[]) {
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  const respond = async () => {
    await held;
    return json({ items: replies, page: 0, size: 100, totalElements: replies.length, totalPages: 1 });
  };
  return { respond, release: () => release() };
}

describe('long threads: the first replies and "답글 N개 더 보기" (D-080, P6-S-04)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows the first five replies and a button naming the rest; Tab reaches it, Enter reads them in place', async () => {
    const { parent, comments } = longThread(8);
    const { api, user } = await openTask({ comments });

    await article(/^김철수 님의 댓글/);
    const list = repliesList();
    expect(shownReplies(list)).toEqual(texts(1, REPLY_PREVIEW_SIZE));
    const more = within(commentsPanel()).getByRole('button', { name: '답글 3개 더 보기' });
    // Its name is the text on it and nothing else (WCAG 2.5.3 — the mistake of DEF-20261102-01).
    expect(more).not.toHaveAttribute('aria-label');
    expect(more).toHaveAccessibleName(more.textContent);
    // It is not a reply: the list of replies still holds the five replies only.
    expect(within(list).queryByRole('button', { name: '답글 3개 더 보기' })).not.toBeInTheDocument();
    expect(replyCalls(api)).toEqual([]);

    // Keyboard only: from the last reply shown (as MANAGER its only control is "삭제"), Tab, then Enter.
    const fifth = within(list).getAllByRole('article')[REPLY_PREVIEW_SIZE - 1];
    if (!fifth) throw new Error('no fifth reply');
    within(fifth).getByRole('button', { name: '삭제' }).focus();
    await user.tab();
    expect(more).toHaveFocus();
    await user.keyboard('{Enter}');

    await waitFor(() => expect(shownReplies(repliesList())).toEqual(texts(1, 8)));
    expect(within(commentsPanel()).queryByRole('button', { name: /더 보기/ })).not.toBeInTheDocument();
    // The first reply that was not shown before takes the focus; nothing moved on the page.
    const sixth = within(repliesList()).getAllByRole('article')[REPLY_PREVIEW_SIZE];
    await waitFor(() => expect(sixth).toHaveFocus());
    expect(sixth).toHaveTextContent('답글 6');
    expect(replyCalls(api)).toEqual([`/comments/${parent.id}/replies?page=0&size=100`]);
  });

  it('shows deleted, edited and attached replies past the first five as it shows the first ones', async () => {
    const { parent, replies } = longThread(8);
    const [r1, r2, r3, r4, r5, r6, r7, r8] = replies;
    if (!r1 || !r2 || !r3 || !r4 || !r5 || !r6 || !r7 || !r8) throw new Error('eight replies');
    const edited = { ...r6, editedAt: '2026-11-01T03:15:00Z', version: 1 };
    const gone = { ...r7, body: '지워진 답글의 비밀', deleted: true, deletedAt: '2026-11-01T04:00:00Z', version: 1 };
    const file = attachment({ commentId: r8.id, fileName: '회의록.pdf', contentType: 'application/pdf', previewable: false });
    const { user } = await openTask({
      comments: [parent, r1, r2, r3, r4, r5, edited, gone, r8],
      attachments: [file],
    });

    await user.click(await within(commentsPanel()).findByRole('button', { name: '답글 3개 더 보기' }));

    const list = repliesList();
    await waitFor(() => expect(within(list).getAllByRole('article')).toHaveLength(8));
    const all = within(list).getAllByRole('article');
    expect(normalizeSpaces(all[5]?.textContent)).toContain('수정됨 (2026. 11. 1. 오후 12:15)');
    expect(all[6]).toHaveAccessibleName('삭제된 댓글');
    expect(all[6]).toHaveTextContent('삭제된 댓글입니다.');
    expect(commentsPanel()).not.toHaveTextContent('지워진 답글의 비밀');
    expect(within(all[6] as HTMLElement).queryAllByRole('button')).toHaveLength(0);
    const files = within(all[7] as HTMLElement).getByRole('list', { name: '이 댓글의 첨부 파일' });
    expect(within(files).getByRole('link', { name: /회의록\.pdf/ })).toBeInTheDocument();
  });

  it('keeps the button, busy, and the focus on it while the replies come — pressing it again asks nothing more', async () => {
    const { comments, replies } = longThread(7);
    const { api, user } = await openTask({ comments });
    const held = heldReplies(replies);
    api.on('GET', '/comments/:commentId/replies', held.respond);

    const more = await within(commentsPanel()).findByRole('button', { name: '답글 2개 더 보기' });
    more.focus();
    await user.keyboard('{Enter}');

    expect(await within(commentsPanel()).findByText('답글을 불러오는 중…')).toBeInTheDocument();
    expect(more).toHaveAttribute('aria-disabled', 'true');
    expect(more).toHaveFocus();
    expect(more).toHaveAccessibleName('답글 2개 더 보기');
    await user.keyboard('{Enter}');
    await user.click(more);
    expect(replyCalls(api)).toHaveLength(1);

    held.release();
    await waitFor(() => expect(shownReplies(repliesList())).toEqual(texts(1, 7)));
    await waitFor(() => expect(within(repliesList()).getAllByRole('article')[5]).toHaveFocus());
    expect(within(commentsPanel()).queryByText('답글을 불러오는 중…')).not.toBeInTheDocument();
  });

  it('says why the replies did not come and tries again from the same button, which keeps the focus', async () => {
    const { comments, replies } = longThread(8);
    const { api, user } = await openTask({ comments });
    api.on('GET', '/comments/:commentId/replies', problem(500, 'INTERNAL_ERROR', { traceId: 'trace-replies' }));

    const more = await within(commentsPanel()).findByRole('button', { name: '답글 3개 더 보기' });
    more.focus();
    await user.keyboard('{Enter}');

    expect(await within(commentsPanel()).findByText('답글을 불러오지 못했습니다.')).toBeInTheDocument();
    expect(commentsPanel()).toHaveTextContent('서버에서 예상하지 못한 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.');
    expect(commentsPanel()).toHaveTextContent('오류 추적 ID: trace-replies');
    // The same element, now "다시 시도": the focus never dropped to the page.
    const retry = within(commentsPanel()).getByRole('button', { name: '다시 시도' });
    expect(retry).toBe(more);
    expect(retry).toHaveFocus();
    expect(retry).not.toHaveAttribute('aria-label');
    // The page's first five stay meanwhile.
    expect(shownReplies(repliesList())).toEqual(texts(1, REPLY_PREVIEW_SIZE));

    const held = heldReplies(replies);
    api.on('GET', '/comments/:commentId/replies', held.respond);
    await user.keyboard('{Enter}');

    // Retrying is a new attempt: the same button, busy again as the first time, the reason gone until the answer.
    expect(await within(commentsPanel()).findByText('답글을 불러오는 중…')).toBeInTheDocument();
    expect(retry).toHaveAccessibleName('답글 3개 더 보기');
    expect(retry).toHaveAttribute('aria-disabled', 'true');
    expect(retry).toHaveFocus();
    expect(within(commentsPanel()).queryByText('답글을 불러오지 못했습니다.')).not.toBeInTheDocument();
    held.release();

    await waitFor(() => expect(shownReplies(repliesList())).toEqual(texts(1, 8)));
    expect(within(commentsPanel()).queryByText('답글을 불러오지 못했습니다.')).not.toBeInTheDocument();
    expect(within(commentsPanel()).queryByRole('button', { name: '다시 시도' })).not.toBeInTheDocument();
    await waitFor(() => expect(within(repliesList()).getAllByRole('article')[5]).toHaveFocus());
  });

  it('keeps an opened thread\'s replies when reloading them fails, and retries once however often the busy button is pressed', async () => {
    const { comments, replies } = longThread(7);
    const { api, user } = await openTask({ comments });
    await user.click(await within(commentsPanel()).findByRole('button', { name: '답글 2개 더 보기' }));
    await waitFor(() => expect(shownReplies(repliesList())).toEqual(texts(1, 7)));

    // A later write reloads the opened thread with the page — and reading its replies fails this time.
    api.on('GET', '/comments/:commentId/replies', problem(500, 'INTERNAL_ERROR'));
    await user.type(within(commentsPanel()).getByRole('textbox', { name: '댓글 작성' }), '새 의견');
    await user.click(within(commentsPanel()).getByRole('button', { name: '댓글 등록' }));

    expect(await within(commentsPanel()).findByText('답글을 불러오지 못했습니다.')).toBeInTheDocument();
    expect(shownReplies(repliesList())).toEqual(texts(1, 7));
    const retry = within(commentsPanel()).getByRole('button', { name: '다시 시도' });
    expect(replyCalls(api)).toHaveLength(2);

    // While it retries, more presses ask nothing more (with replies on screen a second request would cancel the
    // first and start over).
    const held = heldReplies(replies);
    api.on('GET', '/comments/:commentId/replies', held.respond);
    await user.click(retry);
    expect(await within(commentsPanel()).findByText('답글을 불러오는 중…')).toBeInTheDocument();
    expect(retry).toHaveAttribute('aria-disabled', 'true');
    expect(retry).toHaveAccessibleName('다시 시도');
    await user.click(retry);
    await user.keyboard('{Enter}');
    expect(replyCalls(api)).toHaveLength(3);

    held.release();
    await waitFor(() =>
      expect(within(commentsPanel()).queryByRole('button', { name: '다시 시도' })).not.toBeInTheDocument(),
    );
    expect(within(commentsPanel()).queryByText('답글을 불러오지 못했습니다.')).not.toBeInTheDocument();
    expect(shownReplies(repliesList())).toEqual(texts(1, 7));
    expect(replyCalls(api)).toHaveLength(3);
  });

  it.each([
    ['five replies — mine is the sixth', 5],
    ['seven replies — already cut', 7],
  ])('opens a thread when my reply does not fit its first five (%s) and focuses the new reply', async (_case, count) => {
    const { parent, comments } = longThread(count);
    const { api, user } = await openTask({ comments });

    await user.click(within(await article(/^김철수 님의 댓글/)).getByRole('button', { name: '답글' }));
    await user.type(await within(commentsPanel()).findByRole('textbox', { name: '답글 작성' }), '마지막 답글');
    await user.click(within(commentsPanel()).getByRole('button', { name: '답글 등록' }));

    expect(await screen.findByText('답글을 등록했습니다.')).toBeInTheDocument();
    const created = await within(repliesList()).findByRole('article', { name: /^홍길동 님의 답글/ });
    expect(created).toHaveTextContent('마지막 답글');
    await waitFor(() => expect(created).toHaveFocus());
    expect(shownReplies(repliesList())).toEqual(texts(1, count));
    expect(within(repliesList()).getAllByRole('article')).toHaveLength(count + 1);
    expect(within(commentsPanel()).queryByRole('button', { name: /더 보기/ })).not.toBeInTheDocument();
    expect(replyCalls(api)).toEqual([`/comments/${parent.id}/replies?page=0&size=100`]);
  });

  it('shows no button for five replies or fewer, and asks for no replies: such threads look as before', async () => {
    const five = longThread(REPLY_PREVIEW_SIZE);
    const alone = comment({ body: '답글 없는 의견', author: LEE, createdAt: '2026-11-01T05:00:00Z' });
    const { api, user } = await openTask({ comments: [...five.comments, alone] });

    await article(/^이영희 님의 댓글/);
    expect(shownReplies(repliesList())).toEqual(texts(1, REPLY_PREVIEW_SIZE));
    expect(within(commentsPanel()).queryByRole('button', { name: /더 보기/ })).not.toBeInTheDocument();
    expect(within(commentsPanel()).queryByRole('status')).not.toBeInTheDocument();
    // Only the thread list and the five's replies are lists (the attachments of a comment would be one too).
    expect(within(commentsPanel()).getAllByRole('list')).toHaveLength(2);

    // A reply that still fits the first five does not open anything either.
    await user.click(within(await article(/^이영희 님의 댓글/)).getByRole('button', { name: '답글' }));
    await user.type(await within(commentsPanel()).findByRole('textbox', { name: '답글 작성' }), '첫 답글');
    await user.click(within(commentsPanel()).getByRole('button', { name: '답글 등록' }));
    const created = await within(repliesList('이영희 님 댓글의 답글')).findByRole('article', { name: /^홍길동 님의 답글/ });
    await waitFor(() => expect(created).toHaveFocus());
    expect(replyCalls(api)).toEqual([]);
  });

  it('edits a reply past the first five with its version; a conflict reapplies on the opened thread\'s latest (D-009)', async () => {
    const { comments, replies } = longThread(7, (index) => (index === 6 ? ME : LEE));
    const mine = replies[6];
    if (!mine) throw new Error('no seventh reply');
    const { api, server, user } = await openTask({ comments });

    await user.click(await within(commentsPanel()).findByRole('button', { name: '답글 2개 더 보기' }));
    const item = await within(repliesList()).findByRole('article', { name: /^홍길동 님의 답글/ });
    await user.click(within(item).getByRole('button', { name: '수정' }));
    server.touch(mine.id, { body: '다른 탭에서 고침' });
    const box = within(item).getByRole('textbox', { name: '댓글 수정' });
    await user.clear(box);
    await user.type(box, '내가 고친 답글');
    await user.click(within(item).getByRole('button', { name: '저장' }));
    const dialog = await screen.findByRole('dialog', { name: '다른 곳에서 먼저 변경되었습니다' });
    await user.click(within(dialog).getByRole('button', { name: '내 변경 다시 적용' }));

    expect(await screen.findByText('댓글을 수정했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/comments/:commentId').map((call) => call.body)).toEqual([
      { version: 0, body: '내가 고친 답글' },
      { version: 1, body: '내가 고친 답글' },
    ]);
    const saved = await within(repliesList()).findByRole('article', { name: /^홍길동 님의 답글/ });
    await waitFor(() => expect(saved).toHaveTextContent('내가 고친 답글'));
    expect(saved).toHaveTextContent('수정됨');
    // Every write reloads the opened thread with the page (its key is below the task's comments).
    expect(replyCalls(api).length).toBeGreaterThanOrEqual(3);
  });

  it('deletes a reply past the first five with the latest version after a conflict; its placeholder takes the focus', async () => {
    const { comments, replies } = longThread(7, (index) => (index === 6 ? ME : LEE));
    const mine = replies[6];
    if (!mine) throw new Error('no seventh reply');
    const { api, server, user } = await openTask({ comments });

    await user.click(await within(commentsPanel()).findByRole('button', { name: '답글 2개 더 보기' }));
    const item = await within(repliesList()).findByRole('article', { name: /^홍길동 님의 답글/ });
    await user.click(within(item).getByRole('button', { name: '삭제' }));
    const dialog = await screen.findByRole('dialog', { name: '댓글 삭제' });
    server.touch(mine.id, { body: '그사이 고친 답글' });
    await user.click(within(dialog).getByRole('button', { name: '삭제' }));
    expect(
      await within(dialog).findByText('다른 곳에서 먼저 변경되었습니다. 최신 내용을 확인한 뒤 다시 시도해 주세요.'),
    ).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: '삭제' }));

    expect(await screen.findByText('댓글을 삭제했습니다.')).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/comments/:commentId').map((call) => call.query.get('version'))).toEqual(['0', '1']);
    await waitFor(() =>
      expect(within(repliesList()).getAllByRole('article')[6]).toHaveAccessibleName('삭제된 댓글'),
    );
    await waitFor(() => expect(within(repliesList()).getAllByRole('article')[6]).toHaveFocus());
  });

  it('leaves the focus where I moved it while the replies came', async () => {
    const { comments, replies } = longThread(6);
    const { api, user } = await openTask({ comments });
    const held = heldReplies(replies);
    api.on('GET', '/comments/:commentId/replies', held.respond);

    await user.click(await within(commentsPanel()).findByRole('button', { name: '답글 1개 더 보기' }));
    await within(commentsPanel()).findByText('답글을 불러오는 중…');
    const box = within(commentsPanel()).getByRole('textbox', { name: '댓글 작성' });
    await user.click(box);
    held.release();

    await waitFor(() => expect(shownReplies(repliesList())).toEqual(texts(1, 6)));
    expect(box).toHaveFocus();
  });

  it('speaks English: "Show N more replies", one "reply", and the failure', async () => {
    await changeLanguage('en');
    const one = longThread(6);
    const three = longThread(8);
    const { api, user } = await openTask({ comments: [...one.comments, ...three.comments], user: { ...USER, locale: 'en' } });
    const panel = () => screen.getByRole('tabpanel', { name: 'Comments' });

    const single = await within(panel()).findByRole('button', { name: 'Show 1 more reply' });
    const several = within(panel()).getByRole('button', { name: 'Show 3 more replies' });
    expect(single).toHaveAccessibleName(single.textContent);
    expect(several).toHaveAccessibleName(several.textContent);

    api.on('GET', '/comments/:commentId/replies', problem(500, 'INTERNAL_ERROR'));
    await user.click(several);
    expect(await within(panel()).findByText("Couldn't load the replies.")).toBeInTheDocument();
    expect(within(panel()).getByRole('button', { name: 'Try again' })).toBe(several);
  });
});
