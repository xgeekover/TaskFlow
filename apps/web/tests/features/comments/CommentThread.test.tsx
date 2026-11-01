import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { comment, installCollaboration, KIM, LEE, ME } from '../../support/fake-collaboration';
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
  workflowStatuses,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute } from '../../test-utils';

type Comment = components['schemas']['Comment'];
type ProjectRole = components['schemas']['ProjectRole'];

interface Setup {
  role?: ProjectRole;
  archived?: boolean;
  projectArchived?: boolean;
  comments?: Comment[];
  path?: string;
}

async function openTask({ role = 'MANAGER', archived = false, projectArchived = false, comments = [], path }: Setup = {}) {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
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
  const server = installCollaboration(api, { role, archived, comments });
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
    await user.click(within(pages).getByRole('button', { name: '2페이지' }));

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
