/**
 * SCR-16 알림 — Phase 6 notification flow (implementation-plan P6-T05; outside the 13 required flows of §5.3):
 * AC-283, AC-284, AC-288 (D-026, D-026a, D-073, D-074, D-075). Korean and English (every flow runs in both since
 * P8-T13).
 *
 * A (the project's manager) acts through the API only; B (a member) uses the browser. A assigns a task to B → B's header
 * shows one unread notification (the badge is polled every 60 s, so B reloads — ADR-006 §3.3) → the list says who did
 * what in words (`TASK_ASSIGNED`) → opening it goes to the task and marks it read, and the badge drops. B comments, A
 * replies → B gets `COMMENT_REPLIED` only (one notification per person per event — the reply would also be a comment on
 * B's task); A, who acted, gets nothing. Someone else cannot mark B's notification read (404). "Unread only" lives in
 * the address; "Mark all as read" empties it. Every list is read back through the API.
 */
import type { Page } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  apiPatch,
  apiWriteProblem,
  type Comment,
  createComment,
  createProject,
  createTask,
  createTeamWorkspace,
  getTask,
  newAccount,
  type Notification,
  notifications,
  register,
  unreadNotificationCount,
} from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { apiResponseTo, shownDateTime } from './support/ui';

/** The header's notification link (the main menu has a link of the same name — D-075). */
function bellOf(page: Page, t: Translate, unread: number) {
  const name = unread > 0 ? t('common:header.notificationsUnread', { unread }) : t('common:header.notifications');
  return page.getByRole('banner').getByRole('link', { name, exact: true });
}

test.describe('SCR-16 notifications', () => {
  test(
    'SCR-16 an assignment and a reply reach the assignee: header badge, notification list, the task, read',
    { tag: ['@SCR-16', '@AC-283', '@AC-284', '@AC-288'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const options = { locale: lang, timeZone } as const;
      const managerA = newAccount('notif', testInfo, '관리자');
      const memberB = newAccount('notif', testInfo, '구성원');
      const aApi = await newApi();
      const a = await register(aApi, managerA, options);
      const b = await register(page.request, memberB, options);
      const workspace = await createTeamWorkspace(aApi, `E2E 알림 ${managerA.suffix}`);
      await addWorkspaceMember(aApi, workspace.id, memberB.email);
      const project = await createProject(aApi, { workspaceId: workspace.id, name: `고객 지원 ${managerA.suffix}` });
      await addProjectMember(aApi, project.id, b.id, 'MEMBER');
      const task = await createTask(aApi, project.id, { title: `환불 문의 답변 ${managerA.suffix}` });
      const list = page.getByRole('list', { name: t('notification:listLabel'), exact: true });
      const assignedText = t('notification:type.TASK_ASSIGNED', { actor: managerA.displayName, task: task.title });
      const repliedText = t('notification:type.COMMENT_REPLIED', { actor: managerA.displayName, task: task.title });
      let assigned: Notification | undefined;

      await test.step('nothing yet: the header says "Notifications" with no number, the list is empty', async () => {
        await page.goto('/notifications');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:notifications.title') })).toBeVisible();
        await expect(bellOf(page, t, 0)).toBeVisible();
        await expect(page.getByText(t('notification:empty'), { exact: true })).toBeVisible();
        await expect(page.getByRole('button', { name: t('notification:markAll'), exact: true })).toBeDisabled();
        await checkScreen(page, 'notifications (none)');
        expect(await unreadNotificationCount(page.request)).toBe(0);
      });

      await test.step('A assigns the task to B: after a reload B\'s header counts one unread notification', async () => {
        await apiPatch(aApi, `/tasks/${task.id}`, { version: task.version, assigneeId: b.id });
        expect((await getTask(aApi, task.id)).assigneeId).toBe(b.id);
        await page.goto('/');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:dashboard.title') })).toBeVisible();
        const bell = bellOf(page, t, 1);
        await expect(bell).toBeVisible();
        // The number is shown, and it is also in the link's name (not told by the badge or its colour alone).
        await expect(bell).toHaveText('1');
        const [only] = await notifications(page.request);
        expect(only).toMatchObject({
          type: 'TASK_ASSIGNED',
          read: false,
          readAt: null,
          actor: { id: a.id },
          task: { id: task.id, title: task.title },
          project: { id: project.id, name: project.name },
          commentId: null,
        });
        assigned = only;
        expect(await unreadNotificationCount(page.request)).toBe(1);
        // The actor is never told about what they did (D-026).
        expect(await notifications(aApi)).toEqual([]);
      });

      await test.step('the list says who assigned which task, unread; nobody else can mark it read', async () => {
        if (!assigned) throw new Error('no notification');
        await bellOf(page, t, 1).click();
        await expect(page).toHaveURL('/notifications');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:notifications.title') })).toBeVisible();
        const item = list.getByRole('listitem').filter({ has: page.getByRole('link', { name: assignedText, exact: true }) });
        await expect(list.getByRole('listitem')).toHaveCount(1);
        await expect(item).toContainText(t('notification:unread'));
        await expect(item).toContainText(t('notification:inProject', { project: project.name }));
        await expect(item).toContainText(await shownDateTime(page, assigned.createdAt, timeZone, lang));
        await expect(
          item.getByRole('button', { name: t('notification:markReadFor', { message: assignedText }), exact: true }),
        ).toBeVisible();
        await checkScreen(page, 'notifications (one unread)');

        // AC-288: A knows the id, and still cannot read B's notification away.
        const refused = await apiWriteProblem(aApi, 'POST', `/notifications/${assigned.id}/read`, undefined, 404);
        expect(refused.code).toBe('RESOURCE_NOT_FOUND');
        expect((await notifications(page.request))[0]).toMatchObject({ id: assigned.id, read: false });
      });

      await test.step('opening it goes to the task and marks it read; the badge drops', async () => {
        if (!assigned) throw new Error('no notification');
        const read = await apiResponseTo(page, 'POST', `/api/v1/notifications/${assigned.id}/read`, () =>
          list.getByRole('link', { name: assignedText, exact: true }).click(),
        );
        expect(read.status()).toBe(204);
        await expect(page).toHaveURL(`/tasks/${task.id}`);
        await expect(page.getByRole('heading', { level: 1, name: task.title })).toBeVisible();
        await expect(bellOf(page, t, 0)).toBeVisible();
        const [now] = await notifications(page.request);
        expect(now).toMatchObject({ id: assigned.id, read: true });
        expect(now?.readAt).not.toBeNull();
        expect(await unreadNotificationCount(page.request)).toBe(0);
      });

      await test.step('B comments, A replies: B is told once, as a reply (COMMENT_REPLIED), and A not at all', async () => {
        const body = `고객에게 보낼 답변 초안입니다 ${managerA.suffix}`;
        const comments = page.getByRole('region', { name: t('comment:sectionTitle'), exact: true });
        await comments.getByRole('textbox', { name: t('comment:form.newLabel'), exact: true }).fill(body);
        const posted = await apiResponseTo(page, 'POST', `/api/v1/tasks/${task.id}/comments`, () =>
          comments.getByRole('button', { name: t('comment:form.submit'), exact: true }).click(),
        );
        expect(posted.status()).toBe(201);
        const commentB = (await posted.json()) as Comment;
        const reply = await createComment(aApi, task.id, `좋습니다. 환불 기한만 덧붙여 주세요 ${managerA.suffix}`, commentB.id);

        await page.reload();
        await expect(bellOf(page, t, 1)).toBeVisible();
        const mine = await notifications(page.request);
        // Newest first; one for the reply, although it is also a comment on B's task (D-026a — no TASK_COMMENTED).
        expect(mine.map((n) => ({ type: n.type, read: n.read }))).toEqual([
          { type: 'COMMENT_REPLIED', read: false },
          { type: 'TASK_ASSIGNED', read: true },
        ]);
        expect(mine[0]).toMatchObject({ actor: { id: a.id }, task: { id: task.id }, commentId: reply.id });
        // B's own comment told nobody: the task has no participants, and B — its assignee — wrote it.
        expect(await notifications(aApi)).toEqual([]);

        await bellOf(page, t, 1).click();
        await expect(list.getByRole('listitem')).toHaveCount(2);
        await expect(list.getByRole('listitem').nth(0)).toContainText(repliedText);
        await expect(list.getByRole('listitem').nth(0)).toContainText(t('notification:unread'));
        await expect(list.getByRole('listitem').nth(1)).toContainText(assignedText);
        await expect(list.getByRole('listitem').nth(1)).toContainText(t('notification:read'));
      });

      await test.step('"unread only" stays in the address; "mark all as read" empties it and the badge', async () => {
        // The box shows what the address says: it is ticked once the address has changed (a router update — so
        // `check()`, which looks right after its click, is not the tool here).
        const unreadOnly = page.getByRole('checkbox', { name: t('notification:unreadOnly'), exact: true });
        await expect(unreadOnly).not.toBeChecked();
        await unreadOnly.click();
        await expect(page).toHaveURL('/notifications?unreadOnly=true');
        await expect(unreadOnly).toBeChecked();
        await expect(list.getByRole('listitem')).toHaveCount(1);
        await expect(list.getByRole('link', { name: repliedText, exact: true })).toBeVisible();
        await page.reload();
        await expect(page.getByRole('checkbox', { name: t('notification:unreadOnly'), exact: true })).toBeChecked();
        await expect(list.getByRole('listitem')).toHaveCount(1);

        const marked = await apiResponseTo(page, 'POST', '/api/v1/notifications/read-all', () =>
          page.getByRole('button', { name: t('notification:markAll'), exact: true }).click(),
        );
        expect(marked.status()).toBe(204);
        await expect(page.getByRole('alert').filter({ hasText: t('notification:markedAll') })).toBeVisible();
        await expect(page.getByText(t('notification:emptyUnread'), { exact: true })).toBeVisible();
        await expect(bellOf(page, t, 0)).toBeVisible();
        await expect(page.getByRole('button', { name: t('notification:markAll'), exact: true })).toBeDisabled();
        await checkScreen(page, 'notifications (unread only, all read)');
        expect(await unreadNotificationCount(page.request)).toBe(0);
        expect((await notifications(page.request)).every((n) => n.read)).toBe(true);

        await page.getByRole('button', { name: t('notification:showAll'), exact: true }).click();
        await expect(page).toHaveURL('/notifications');
        await expect(list.getByRole('listitem')).toHaveCount(2);
      });
    },
  );
});
