/**
 * E2E-12 권한 없는 리소스 접근 시도 (testing-strategy §5.4) — AC-341, AC-344 (FR-347, FR-310, V-15, D-010, D-013a).
 * Korean and, tagged `@en`, English. Phase 3 part (projects and tasks); the attachment download step is Phase 6.
 */
import { randomUUID } from 'node:crypto';

import type { Page } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  apiGetProblem,
  apiPatch,
  apiWriteProblem,
  createProject,
  createTask,
  createTeamWorkspace,
  getTask,
  newAccount,
  type Problem,
  projectMembers,
  projectTasks,
  register,
  type TestAccount,
  workspaceProjects,
  workspaces,
} from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { apiResponseTo } from './support/ui';

/** Any project or task address: the provoked 404s of this flow (declared to the automatic checks). */
const PROJECT_OR_TASK = /^\/api\/v1\/(projects|tasks)\/[^/]+$/;

/** What a "not found" body says, without the per-request parts (trace id, path). */
function comparable(problem: Problem): Record<string, unknown> {
  return Object.fromEntries(Object.entries(problem).filter(([key]) => key !== 'traceId' && key !== 'instance'));
}

async function signIn(page: Page, t: Translate, account: TestAccount): Promise<void> {
  await page.getByRole('textbox', { name: t('auth:fields.email'), exact: true }).fill(account.email);
  await page.getByRole('textbox', { name: t('auth:fields.password'), exact: true }).fill(account.password);
  await page.getByRole('button', { name: t('auth:login.submit'), exact: true }).click();
}

/** The "not found or no access" screen's visible text and title — the same for anything not readable (FR-347). */
async function inaccessibleScreen(page: Page, t: Translate) {
  await expect(page.getByRole('heading', { level: 1, name: t('common:inaccessible.title') })).toBeVisible();
  return { main: await page.getByRole('main').innerText(), title: await page.title() };
}

test.describe('E2E-12 unauthorized access', () => {
  test(
    'E2E-12 hides projects and tasks from non-members, returns after sign-in, refuses outside returnTo and viewer edits',
    { tag: ['@E2E-12', '@en', '@AC-341', '@AC-344'] },
    async ({ page, openPage, newApi, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const options = { locale: lang, timeZone } as const;
      const ownerA = newAccount('12', testInfo, lang === 'ko' ? '소유자' : 'Owner');
      const outsiderB = newAccount('12', testInfo, lang === 'ko' ? '외부인' : 'Outsider');
      const nonMemberN = newAccount('12', testInfo, lang === 'ko' ? '비구성원' : 'Bystander');
      const viewerV = newAccount('12', testInfo, lang === 'ko' ? '열람자' : 'Viewer');
      // A only prepares data (no browser); B uses this browser; N gets a browser of their own; V signs in later.
      const ownerApi = await newApi();
      await register(ownerApi, ownerA, options);
      await register(page.request, outsiderB, options);
      const nonMemberPage = await openPage();
      await register(nonMemberPage.request, nonMemberN, options);
      const v = await register(await newApi(), viewerV, options);

      const workspace = await createTeamWorkspace(ownerApi, `E2E-12 ${ownerA.suffix}`);
      await addWorkspaceMember(ownerApi, workspace.id, nonMemberN.email);
      await addWorkspaceMember(ownerApi, workspace.id, viewerV.email);
      const projectName = `${lang === 'ko' ? '비공개 기획' : 'Private plan'} ${ownerA.suffix}`;
      const taskTitle = `${lang === 'ko' ? '보안 점검 일정' : 'Security review schedule'} ${ownerA.suffix}`;
      const project = await createProject(ownerApi, { workspaceId: workspace.id, name: projectName });
      // V starts as a member, so the page can be open with edit controls when the role is lowered (step 4).
      await addProjectMember(ownerApi, project.id, v.id, 'MEMBER');
      const task = await createTask(ownerApi, project.id, { title: taskTitle });
      watch.allowApiError('GET', PROJECT_OR_TASK, 404);

      const notFound = await test.step('another workspace\'s user: the project and task look exactly like ones that do not exist', async () => {
        const addresses = [
          `/projects/${randomUUID()}`,
          `/projects/${project.id}`,
          '/projects/not-a-uuid',
          `/tasks/${randomUUID()}`,
          `/tasks/${task.id}`,
        ];
        const screens = [];
        for (const address of addresses) {
          await page.goto(address);
          screens.push(await inaccessibleScreen(page, t));
          await expect(page.getByRole('main')).not.toContainText(projectName);
          await expect(page.getByRole('main')).not.toContainText(taskTitle);
        }
        // The task address inside its project (AC-344) is the task screen, so the same answer.
        await page.goto(`/projects/${project.id}/tasks/${task.id}`);
        await expect(page).toHaveURL(`/tasks/${task.id}`);
        screens.push(await inaccessibleScreen(page, t));
        expect(new Set(screens.map((screen) => JSON.stringify(screen))).size, 'one and the same screen').toBe(1);
        await checkScreen(page, 'not found or no access');

        // The API cannot tell them apart either (D-010): same body for the real and a random id.
        const real = comparable(await apiGetProblem(page.request, `/projects/${project.id}`, 404));
        expect(real).toMatchObject({ status: 404, code: 'RESOURCE_NOT_FOUND' });
        expect(comparable(await apiGetProblem(page.request, `/projects/${randomUUID()}`, 404))).toEqual(real);
        const realTask = comparable(await apiGetProblem(page.request, `/tasks/${task.id}`, 404));
        expect(comparable(await apiGetProblem(page.request, `/tasks/${randomUUID()}`, 404))).toEqual(realTask);
        // Nor does knowing the workspace id help (V-14).
        expect((await workspaces(page.request)).map((w) => w.id)).not.toContain(workspace.id);
        expect((await apiGetProblem(page.request, `/projects?workspaceId=${workspace.id}`, 404)).code).toBe(
          'RESOURCE_NOT_FOUND',
        );
        return screens[0];
      });

      await test.step('a workspace member outside the project gets the same screen, and no project in the list', async () => {
        await nonMemberPage.goto(`/workspaces/${workspace.id}/projects`);
        await expect(nonMemberPage.getByRole('heading', { name: t('project:list.emptyTitle') })).toBeVisible();
        await expect(nonMemberPage.getByRole('main')).not.toContainText(projectName);
        for (const address of [`/projects/${project.id}`, `/tasks/${task.id}`]) {
          await nonMemberPage.goto(address);
          expect(await inaccessibleScreen(nonMemberPage, t)).toEqual(notFound);
        }
        expect(await workspaceProjects(nonMemberPage.request, workspace.id)).toEqual([]);
        expect((await apiGetProblem(nonMemberPage.request, `/tasks/${task.id}`, 404)).code).toBe('RESOURCE_NOT_FOUND');
      });

      const viewerPage = await openPage();
      const titleInput = viewerPage.getByRole('textbox', { name: t('task:form.title'), exact: true });
      const save = viewerPage.getByRole('button', { name: t('common:actions.save'), exact: true });
      const viewerNotice = viewerPage.getByText(t('task:detail.readOnlyViewer'));

      await test.step('signed out, a protected address asks to sign in first and comes back to it', async () => {
        await viewerPage.goto(`/tasks/${task.id}`);
        await expect(viewerPage).toHaveURL(`/login?returnTo=${encodeURIComponent(`/tasks/${task.id}`)}`);
        await expect(viewerPage.getByRole('heading', { level: 1, name: t('pages:login.title') })).toBeVisible();
        await signIn(viewerPage, t, viewerV);
        await expect(viewerPage).toHaveURL(`/tasks/${task.id}`);
        await expect(viewerPage.getByRole('heading', { level: 1, name: taskTitle })).toBeVisible();
        // Still a member here: the task can be edited.
        await expect(titleInput).toBeEnabled();
        await expect(save).toBeVisible();
      });

      await test.step('V becomes a viewer while editing: the save is refused with an explanation, the page turns read-only', async () => {
        await titleInput.fill(`${taskTitle} (V)`);
        const membership = (await projectMembers(ownerApi, project.id)).find((m) => m.userId === v.id);
        await apiPatch(ownerApi, `/projects/${project.id}/members/${v.id}`, {
          role: 'VIEWER',
          version: membership?.version ?? 0,
        });
        watch.allowApiError('PATCH', new RegExp(`^/api/v1/tasks/${task.id}$`), 403);
        const refused = await apiResponseTo(viewerPage, 'PATCH', `/api/v1/tasks/${task.id}`, () => save.click());
        expect(refused.status()).toBe(403);
        expect(((await refused.json()) as Problem).code).toBe('ACCESS_DENIED');
        await expect(viewerPage.getByRole('alert').filter({ hasText: t('apiErrors:code.ACCESS_DENIED') })).toBeVisible();
        // The screen reloads the project and shows what is true now.
        await expect(viewerNotice).toBeVisible();
        await expect(titleInput).toBeDisabled();
        await expect(save).toHaveCount(0);
        expect(await getTask(ownerApi, task.id)).toMatchObject({ title: taskTitle, version: task.version });
      });

      await test.step('a viewer\'s task page: every edit control hidden or disabled', async () => {
        await viewerPage.reload();
        await expect(viewerPage.getByRole('heading', { level: 1, name: taskTitle })).toBeVisible();
        await expect(viewerNotice).toBeVisible();
        await expect(titleInput).toBeDisabled();
        await expect(viewerPage.getByRole('textbox', { name: t('task:form.description'), exact: true })).toBeDisabled();
        for (const key of ['task:form.status', 'task:form.assignee', 'task:form.priority'] as const) {
          await expect(viewerPage.getByRole('combobox', { name: t(key), exact: true })).toBeDisabled();
        }
        for (const key of ['task:form.startDate', 'task:form.dueDate'] as const) {
          await expect(viewerPage.getByLabel(t(key), { exact: true })).toBeDisabled();
        }
        for (const key of ['common:actions.save', 'task:participants.edit', 'task:subtasks.add', 'task:archive.action'] as const) {
          await expect(viewerPage.getByRole('button', { name: t(key), exact: true })).toHaveCount(0);
        }
        await checkScreen(viewerPage, 'task (viewer)');
      });

      await test.step('a viewer\'s project page: no new task, no member management, no settings', async () => {
        await viewerPage.goto(`/projects/${project.id}`);
        await expect(viewerPage.getByRole('heading', { level: 1, name: projectName })).toBeVisible();
        await expect(viewerPage.getByRole('main')).toContainText(t('project:myRole', { role: t('project:role.VIEWER') }));
        await expect(viewerPage.getByRole('button', { name: t('task:list.create'), exact: true })).toHaveCount(0);
        await expect(viewerPage.getByRole('tab', { name: t('project:detail.tabs.settings') })).toHaveCount(0);
        await checkScreen(viewerPage, 'project overview (viewer)');
        await viewerPage.getByRole('tab', { name: t('project:detail.tabs.members') }).click();
        await expect(viewerPage.getByText(t('project:members.manageHint'))).toBeVisible();
        await expect(viewerPage.getByRole('button', { name: t('project:members.add'), exact: true })).toHaveCount(0);
        await expect(
          viewerPage.getByRole('combobox', { name: t('project:members.roleFor', { name: ownerA.displayName }) }),
        ).toHaveCount(0);
      });

      await test.step('the server refuses a viewer\'s writes anyway: 403 ACCESS_DENIED, nothing changes', async () => {
        const current = await getTask(ownerApi, task.id);
        const writes = [
          ['PATCH', `/tasks/${task.id}`, { version: current.version, title: `${taskTitle} (forced)` }],
          ['PUT', `/tasks/${task.id}/participants`, { version: current.version, participantIds: [v.id] }],
          ['POST', `/tasks/${task.id}/archive`, { version: current.version }],
          ['POST', `/projects/${project.id}/tasks`, { title: `${taskTitle} (forced)` }],
        ] as const;
        for (const [method, path, body] of writes) {
          const problem = await apiWriteProblem(viewerPage.request, method, path, body, 403);
          expect(problem.code, `${method} ${path}`).toBe('ACCESS_DENIED');
        }
        expect(await getTask(ownerApi, task.id)).toMatchObject({
          title: taskTitle,
          version: current.version,
          participantIds: [],
          archived: false,
        });
        expect((await projectTasks(ownerApi, project.id)).map((item) => item.id)).toEqual([task.id]);
      });

      await test.step('signing in never returns to another site: an outside returnTo leads to the dashboard', async () => {
        for (const returnTo of ['https://evil.example', '//evil.example', 'javascript:alert(1)']) {
          const visitor = await openPage();
          const elsewhere: string[] = [];
          visitor.on('request', (request) => {
            if (new URL(request.url()).hostname !== 'localhost') {
              elsewhere.push(request.url());
            }
          });
          const dialogs: string[] = [];
          visitor.on('dialog', (dialog) => {
            dialogs.push(dialog.message());
            void dialog.dismiss();
          });
          await visitor.goto(`/login?returnTo=${encodeURIComponent(returnTo)}`);
          await expect(visitor.getByRole('heading', { level: 1, name: t('pages:login.title') })).toBeVisible();
          await signIn(visitor, t, outsiderB);
          await expect(visitor, `returnTo=${returnTo}`).toHaveURL('/');
          await expect(visitor.getByRole('heading', { level: 1, name: t('pages:dashboard.title') })).toBeVisible();
          expect({ elsewhere, dialogs }, `returnTo=${returnTo}`).toEqual({ elsewhere: [], dialogs: [] });
        }
      });
    },
  );
});
