/**
 * E2E-04 프로젝트 생성 및 구성원 관리 (testing-strategy §5.4) — AC-021, AC-024 (D-019a, D-019b, FR-347). Korean and English
 * (every flow runs in both since P8-T13).
 *
 * Four tests (D-142): creating the project and its default statuses; adding B, C and E on the members screen; the
 * refusals, C's role change and B's removal; the owner's protection and the hand-over to E. Each test from the second
 * on builds the project it starts from with the API helpers, and every test registers its accounts at once, each in a
 * request context of its own, so no test comes near the 60 s budget under load (D-105: 30 s or less when quiet).
 *
 * Three steps of the strategy cannot be taken on screen because the screen never offers them: adding D (a user of
 * another workspace — the picker only finds this workspace's members), demoting the owner A (the owner's row has no
 * role control) and handing ownership to C (only managers are offered). For each the test asserts that the choice is
 * not offered, sends the request anyway with the API helper (what a client ignoring the screen would do) and checks
 * the error code and that nothing changed. Where the refusal does reach the screen — a member who left the workspace
 * while the add dialog was open — the message at the field is asserted too.
 */
import type { APIRequestContext, Locator, Page, TestInfo } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  apiGetProblem,
  apiWriteProblem,
  createProject,
  createTask,
  createTeamWorkspace,
  type CurrentUser,
  getProject,
  getTask,
  newAccount,
  type Project,
  projectMembers,
  type ProjectRole,
  register,
  removeWorkspaceMember,
  type TestAccount,
  type Workspace,
  workflowStatuses,
} from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import type { Language } from './support/i18n';
import { apiResponseTo, statusNameIn } from './support/ui';

/** How a person is offered in a member picker (src/features/workspaces/member-label.ts). */
function optionLabel(account: TestAccount): string {
  return `${account.displayName} (${account.email})`;
}

/** A pattern matching `text` anywhere (an accessible description joins the hint and the error message). */
function containing(text: string): RegExp {
  return new RegExp(text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
}

async function openAddMemberDialog(page: Page, t: Translate): Promise<Locator> {
  await page.getByRole('button', { name: t('project:members.add'), exact: true }).click();
  const dialog = page.getByRole('dialog', { name: t('project:addMember.title') });
  await expect(dialog).toBeVisible();
  return dialog;
}

/** Types into the workspace member picker (it searches the workspace on the server) and picks the person. */
async function pickMember(page: Page, dialog: Locator, t: Translate, account: TestAccount): Promise<void> {
  await dialog.getByRole('combobox', { name: t('project:addMember.member') }).fill(account.email);
  await page.getByRole('option', { name: optionLabel(account), exact: true }).click();
}

/** Where every account of a test lives: the run's language and browser time zone. */
function whereOf(testInfo: TestInfo, lang: Language): { locale: Language; timeZone: string } {
  return { locale: lang, timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul' };
}

/** A's team workspace with the given accounts as its members (one request context: the writes go one after another). */
async function teamWorkspace(request: APIRequestContext, ownerA: TestAccount, members: readonly TestAccount[]) {
  const workspace = await createTeamWorkspace(request, `E2E-04 팀 ${ownerA.suffix}`);
  for (const account of members) {
    await addWorkspaceMember(request, workspace.id, account.email);
  }
  return workspace;
}

/** The project a later test starts from, made by A through the API, with the given explicit members. */
async function projectWith(
  request: APIRequestContext,
  workspace: Workspace,
  ownerA: TestAccount,
  members: readonly (readonly [CurrentUser, ProjectRole])[],
): Promise<Project> {
  const project = await createProject(request, { workspaceId: workspace.id, name: `E2E-04 신규 서비스 ${ownerA.suffix}` });
  for (const [user, role] of members) {
    await addProjectMember(request, project.id, user.id, role);
  }
  return project;
}

/** The project's explicit members as `userId → role`. */
async function rolesIn(request: APIRequestContext, projectId: string): Promise<Record<string, string>> {
  return Object.fromEntries((await projectMembers(request, projectId)).map((m) => [m.userId, m.role]));
}

/** Opens the project as A and switches to its members tab. */
async function openMembersTab(page: Page, t: Translate, project: Project): Promise<void> {
  await page.goto(`/projects/${project.id}`);
  await expect(page.getByRole('heading', { level: 1, name: project.name })).toBeVisible();
  await page.getByRole('tab', { name: t('project:detail.tabs.members') }).click();
  await expect(page).toHaveURL(`/projects/${project.id}?tab=members`);
}

function membersTableOf(page: Page, t: Translate): (account: TestAccount) => Locator {
  const membersTable = page.getByRole('table', { name: t('project:members.tableCaption') });
  return (account: TestAccount) => membersTable.getByRole('row').filter({ hasText: account.email });
}

test.describe('E2E-04 project and members', () => {
  test(
    'E2E-04 creates a project in the team workspace: the creator owns and manages it, and it starts with the four default statuses',
    { tag: ['@E2E-04', '@AC-021', '@AC-024'] },
    async ({ page, t, lang }, testInfo) => {
      const ownerA = newAccount('04', testInfo, '소유자A');
      const where = whereOf(testInfo, lang);
      const a = await register(page.request, ownerA, where);
      const workspace = await teamWorkspace(page.request, ownerA, []);
      const projectName = `E2E-04 신규 서비스 ${ownerA.suffix}`;

      const projectId = await test.step('create a project in the team workspace: the creator owns and manages it', async () => {
        await page.goto(`/workspaces/${workspace.id}/projects`);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projects.title') })).toBeVisible();
        await expect(page.getByRole('heading', { name: t('project:list.emptyTitle') })).toBeVisible();
        await checkScreen(page, 'team workspace projects (empty)');
        // Offered twice while there is no project yet: in the page header and in the empty state.
        await page.getByRole('button', { name: t('project:create.open'), exact: true }).first().click();
        const dialog = page.getByRole('dialog', { name: t('project:create.title') });
        await expect(dialog).toContainText(t('project:create.ownerNote'));
        await dialog.getByRole('textbox', { name: t('project:form.name'), exact: true }).fill(projectName);
        await checkScreen(page, 'new project dialog');
        const created = await apiResponseTo(page, 'POST', '/api/v1/projects', () =>
          dialog.getByRole('button', { name: t('project:create.submit'), exact: true }).click(),
        );
        expect(created.status()).toBe(201);
        const id = ((await created.json()) as { id: string }).id;
        await expect(
          page.getByRole('alert').filter({ hasText: t('project:create.success', { name: projectName }) }),
        ).toBeVisible();
        // AC-021: the new project opens.
        await expect(page).toHaveURL(`/projects/${id}`);
        await expect(page.getByRole('heading', { level: 1, name: projectName })).toBeVisible();
        const header = page.getByRole('main');
        await expect(header).toContainText(t('project:myRole', { role: t('project:role.MANAGER') }));
        await expect(header).toContainText(t('project:ownerLabel', { name: ownerA.displayName }));

        expect(await getProject(page.request, id)).toMatchObject({
          workspaceId: workspace.id,
          ownerId: a.id,
          myRole: 'MANAGER',
          memberCount: 1,
        });
        expect(await rolesIn(page.request, id)).toEqual({ [a.id]: 'MANAGER' });
        return id;
      });

      await test.step('the project starts with the four default statuses', async () => {
        const statuses = await workflowStatuses(page.request, projectId);
        expect(statuses.map((status) => status.category)).toEqual(['NOT_STARTED', 'IN_PROGRESS', 'DONE', 'CANCELLED']);
        expect(statuses.filter((status) => status.isDefault).map((status) => status.category)).toEqual(['NOT_STARTED']);
        await checkScreen(page, 'project overview (owner)');
        // The task form offers exactly these, by their Korean names, in board order.
        await page.getByRole('button', { name: t('task:list.create'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
        await dialog.getByRole('combobox', { name: t('task:form.status'), exact: true }).click();
        await expect(page.getByRole('listbox').getByRole('option')).toHaveText(statuses.map((status) => statusNameIn(lang, status)));
        await page.keyboard.press('Escape');
        await dialog.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
        await expect(dialog).toBeHidden();
      });
    },
  );

  test(
    'E2E-04 adds B as a member, C as a viewer and E as a manager on the members screen',
    { tag: ['@E2E-04', '@AC-021', '@AC-024'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const ownerA = newAccount('04', testInfo, '소유자A');
      const memberB = newAccount('04', testInfo, '구성원B');
      const viewerC = newAccount('04', testInfo, '열람자C');
      const managerE = newAccount('04', testInfo, '관리자E');
      const [apiB, apiC, apiE] = await Promise.all([newApi(), newApi(), newApi()]);
      const where = whereOf(testInfo, lang);
      // Registered at once, each in a request context of its own (one cookie jar = one signed-in user): the
      // password hashing of the registrations overlaps instead of adding up.
      const [a, b, c, e] = await Promise.all([
        register(page.request, ownerA, where),
        register(apiB, memberB, where),
        register(apiC, viewerC, where),
        register(apiE, managerE, where),
      ]);
      // Before: A's project in A's team workspace; B, C and E are members of the workspace only.
      const workspace = await teamWorkspace(page.request, ownerA, [memberB, viewerC, managerE]);
      const project = await projectWith(page.request, workspace, ownerA, []);
      const rowOf = membersTableOf(page, t);

      await test.step('add B as a member, C as a viewer and E as a manager', async () => {
        await openMembersTab(page, t, project);
        const additions = [
          [memberB, 'MEMBER'],
          [viewerC, 'VIEWER'],
          [managerE, 'MANAGER'],
        ] as const;
        for (const [account, role] of additions) {
          const dialog = await openAddMemberDialog(page, t);
          await pickMember(page, dialog, t, account);
          await dialog.getByRole('radio', { name: t(`project:role.${role}`), exact: true }).check();
          if (account === memberB) {
            await checkScreen(page, 'add project member dialog');
          }
          const added = await apiResponseTo(page, 'POST', `/api/v1/projects/${project.id}/members`, () =>
            dialog.getByRole('button', { name: t('project:addMember.submit'), exact: true }).click(),
          );
          expect(added.status()).toBe(201);
          await expect(dialog).toBeHidden();
          await expect(
            page.getByRole('alert').filter({ hasText: t('project:addMember.success', { name: account.displayName }) }),
          ).toBeVisible();
          await expect(rowOf(account)).toContainText(account.displayName);
        }
        await expect(page.getByRole('main')).toContainText(t('project:members.total', { count: 4 }));
        await checkScreen(page, 'project members (owner)');
        expect(await rolesIn(page.request, project.id)).toEqual({
          [a.id]: 'MANAGER',
          [b.id]: 'MEMBER',
          [c.id]: 'VIEWER',
          [e.id]: 'MANAGER',
        });
      });
    },
  );

  test(
    'E2E-04 refuses D and F, changes C from viewer to member, and removes B with B\'s assignment and participation',
    { tag: ['@E2E-04', '@AC-021', '@AC-024'] },
    async ({ page, openPage, newApi, t, lang, watch }, testInfo) => {
      const ownerA = newAccount('04', testInfo, '소유자A');
      const memberB = newAccount('04', testInfo, '구성원B');
      const viewerC = newAccount('04', testInfo, '열람자C');
      const outsiderD = newAccount('04', testInfo, '외부D');
      const leaverF = newAccount('04', testInfo, '탈퇴F');
      // A uses this browser; B has a browser of their own (to see the project disappear after being removed).
      const memberPage = await openPage();
      const [apiC, apiD, apiF] = await Promise.all([newApi(), newApi(), newApi()]);
      const where = whereOf(testInfo, lang);
      // Registered at once, each in a request context of its own (one cookie jar = one signed-in user): the
      // password hashing of the registrations overlaps instead of adding up.
      const [, b, c, d, f] = await Promise.all([
        register(page.request, ownerA, where),
        register(memberPage.request, memberB, where),
        register(apiC, viewerC, where),
        register(apiD, outsiderD, where),
        register(apiF, leaverF, where),
      ]);
      // Before: B a member and C a viewer of A's project; F only in the workspace; D in neither.
      const workspace = await teamWorkspace(page.request, ownerA, [memberB, viewerC, leaverF]);
      const project = await projectWith(page.request, workspace, ownerA, [
        [b, 'MEMBER'],
        [c, 'VIEWER'],
      ]);
      const projectId = project.id;
      const projectName = project.name;
      const rowOf = membersTableOf(page, t);
      await openMembersTab(page, t, project);

      await test.step('D, a user of another workspace, is not offered — and the server refuses D', async () => {
        const dialog = await openAddMemberDialog(page, t);
        await dialog.getByRole('combobox', { name: t('project:addMember.member') }).fill(outsiderD.email);
        await expect(page.getByText(t('project:addMember.nothingFound'))).toBeVisible();
        await expect(page.getByRole('option', { name: optionLabel(outsiderD) })).toHaveCount(0);
        await dialog.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
        await expect(dialog).toBeHidden();

        const refused = await apiWriteProblem(
          page.request,
          'POST',
          `/projects/${projectId}/members`,
          { userId: d.id, role: 'MEMBER' },
          422,
        );
        expect(refused.code).toBe('NOT_WORKSPACE_MEMBER');
        expect(Object.keys(await rolesIn(page.request, projectId)), 'members unchanged').toHaveLength(3);
      });

      await test.step('F left the workspace while the dialog was open: the refusal is explained at the field', async () => {
        const dialog = await openAddMemberDialog(page, t);
        await pickMember(page, dialog, t, leaverF);
        await removeWorkspaceMember(page.request, workspace.id, f.id);
        watch.allowApiError('POST', new RegExp(`^/api/v1/projects/${projectId}/members$`), 422);
        const refused = await apiResponseTo(page, 'POST', `/api/v1/projects/${projectId}/members`, () =>
          dialog.getByRole('button', { name: t('project:addMember.submit'), exact: true }).click(),
        );
        expect(refused.status()).toBe(422);
        const picker = dialog.getByRole('combobox', { name: t('project:addMember.member') });
        await expect(picker).toHaveAttribute('aria-invalid', 'true');
        await expect(picker).toHaveAccessibleDescription(containing(t('apiErrors:code.NOT_WORKSPACE_MEMBER')));
        await checkScreen(page, 'add project member dialog with a refusal');
        await dialog.getByRole('button', { name: t('common:actions.cancel'), exact: true }).click();
        await expect(dialog).toBeHidden();
        expect(await rolesIn(page.request, projectId)).not.toHaveProperty(f.id);
      });

      await test.step('C changes from viewer to member', async () => {
        const role = page.getByRole('combobox', { name: t('project:members.roleFor', { name: viewerC.displayName }) });
        await expect(role).toHaveValue(t('project:role.VIEWER'));
        await role.click();
        const changed = await apiResponseTo(page, 'PATCH', `/api/v1/projects/${projectId}/members/${c.id}`, () =>
          page.getByRole('option', { name: t('project:role.MEMBER'), exact: true }).click(),
        );
        expect(changed.status()).toBe(200);
        await expect(
          page.getByRole('alert').filter({
            hasText: t('project:members.roleChanged', {
              name: viewerC.displayName,
              role: t('project:role.MEMBER'),
            }),
          }),
        ).toBeVisible();
        await expect(role).toHaveValue(t('project:role.MEMBER'));
        expect((await rolesIn(page.request, projectId))[c.id]).toBe('MEMBER');
      });

      await test.step('B is removed: B\'s assignment and participation go, and B can no longer open the project', async () => {
        const task = await createTask(page.request, projectId, {
          title: `E2E-04 배정 업무 ${ownerA.suffix}`,
          assigneeId: b.id,
          participantIds: [b.id, c.id],
        });
        expect(task).toMatchObject({ assigneeId: b.id });
        // B can see the project while a member.
        await memberPage.goto(`/projects/${projectId}`);
        await expect(memberPage.getByRole('heading', { level: 1, name: projectName })).toBeVisible();
        await checkScreen(memberPage, 'project overview (member)');

        await rowOf(memberB)
          .getByRole('button', { name: t('project:members.removeFor', { name: memberB.displayName }) })
          .click();
        const confirm = page.getByRole('dialog', { name: t('project:removeMember.title') });
        await expect(confirm).toContainText(t('project:removeMember.confirm', { name: memberB.displayName }));
        await expect(confirm).toContainText(t('project:removeMember.consequences'));
        await checkScreen(page, 'remove member dialog');
        const removed = await apiResponseTo(page, 'DELETE', `/api/v1/projects/${projectId}/members/${b.id}`, () =>
          confirm.getByRole('button', { name: t('project:removeMember.submit'), exact: true }).click(),
        );
        expect(removed.status()).toBe(204);
        await expect(
          page.getByRole('alert').filter({ hasText: t('project:members.removed', { name: memberB.displayName }) }),
        ).toBeVisible();
        await expect(rowOf(memberB)).toHaveCount(0);

        // D-019a: the assignment is cleared and the participation deleted, in the same transaction as the removal.
        const after = await getTask(page.request, task.id);
        expect({ assigneeId: after.assigneeId, participantIds: after.participantIds }).toEqual({
          assigneeId: null,
          participantIds: [c.id],
        });
        expect(after.version).toBeGreaterThan(task.version);
        expect(await rolesIn(page.request, projectId)).not.toHaveProperty(b.id);

        // B's own browser: the project's address now shows "not found or no access" (FR-347).
        watch.allowApiError('GET', new RegExp(`^/api/v1/projects/${projectId}$`), 404);
        await memberPage.goto(`/projects/${projectId}`);
        await expect(
          memberPage.getByRole('heading', { level: 1, name: t('common:inaccessible.title') }),
        ).toBeVisible();
        await expect(memberPage.getByRole('main')).toContainText(t('common:inaccessible.description'));
        await expect(memberPage.getByRole('main')).not.toContainText(projectName);
        await checkScreen(memberPage, 'project of a removed member');
        expect((await apiGetProblem(memberPage.request, `/projects/${projectId}`, 404)).code).toBe('RESOURCE_NOT_FOUND');
        expect((await apiGetProblem(memberPage.request, `/tasks/${task.id}`, 404)).code).toBe('RESOURCE_NOT_FOUND');
      });
    },
  );

  test(
    'E2E-04 keeps the owner a manager and hands ownership only to another manager',
    { tag: ['@E2E-04', '@AC-021', '@AC-024'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const ownerA = newAccount('04', testInfo, '소유자A');
      const viewerC = newAccount('04', testInfo, '열람자C');
      const managerE = newAccount('04', testInfo, '관리자E');
      const [apiC, apiE] = await Promise.all([newApi(), newApi()]);
      const where = whereOf(testInfo, lang);
      // Registered at once, each in a request context of its own (one cookie jar = one signed-in user): the
      // password hashing of the registrations overlaps instead of adding up.
      const [a, c, e] = await Promise.all([
        register(page.request, ownerA, where),
        register(apiC, viewerC, where),
        register(apiE, managerE, where),
      ]);
      // Before (through the API): the state the unsplit flow had reached at this point — C a member (no longer a viewer;
      // the role change on screen is checked in its own test) and E a manager.
      const workspace = await teamWorkspace(page.request, ownerA, [viewerC, managerE]);
      const project = await projectWith(page.request, workspace, ownerA, [
        [c, 'MEMBER'],
        [e, 'MANAGER'],
      ]);
      const projectId = project.id;
      const rowOf = membersTableOf(page, t);
      await openMembersTab(page, t, project);

      await test.step('the owner cannot be demoted: no control, a hint says why — and the server refuses', async () => {
        const ownerRow = rowOf(ownerA);
        await expect(ownerRow).toContainText(t('project:members.ownerBadge'));
        await expect(ownerRow).toContainText(t('project:role.MANAGER'));
        await expect(
          page.getByRole('combobox', { name: t('project:members.roleFor', { name: ownerA.displayName }) }),
        ).toHaveCount(0);
        await expect(
          page.getByRole('button', { name: t('project:members.removeFor', { name: ownerA.displayName }) }),
        ).toHaveCount(0);
        await expect(page.getByText(t('project:members.ownerHint'))).toBeVisible();

        const own = (await projectMembers(page.request, projectId)).find((m) => m.userId === a.id);
        const demoted = await apiWriteProblem(
          page.request,
          'PATCH',
          `/projects/${projectId}/members/${a.id}`,
          { role: 'MEMBER', version: own?.version ?? 0 },
          422,
        );
        expect(demoted.code).toBe('PROJECT_OWNER_NOT_MANAGER');
        const removedOwner = await apiWriteProblem(
          page.request,
          'DELETE',
          `/projects/${projectId}/members/${a.id}`,
          undefined,
          422,
        );
        expect(removedOwner.code).toBe('PROJECT_OWNER_NOT_MANAGER');
        expect((await rolesIn(page.request, projectId))[a.id]).toBe('MANAGER');
        expect((await getProject(page.request, projectId)).ownerId).toBe(a.id);
      });

      const ownerSection = page.getByRole('region', { name: t('project:settings.ownerTitle') });
      const newOwner = ownerSection.getByRole('combobox', { name: t('project:settings.newOwner') });

      await test.step('ownership goes only to a manager: C (a member) is not offered — and the server refuses C', async () => {
        await page.getByRole('tab', { name: t('project:detail.tabs.settings') }).click();
        await expect(page).toHaveURL(`/projects/${projectId}?tab=settings`);
        await expect(ownerSection).toContainText(t('project:settings.currentOwner', { name: ownerA.displayName }));
        await expect(newOwner).toHaveAccessibleDescription(containing(t('project:settings.newOwnerHint')));
        await newOwner.click();
        await expect(page.getByRole('listbox').getByRole('option')).toHaveText([optionLabel(managerE)]);
        await page.keyboard.press('Escape');
        await checkScreen(page, 'project settings (owner)');

        const current = await getProject(page.request, projectId);
        const refused = await apiWriteProblem(
          page.request,
          'PATCH',
          `/projects/${projectId}`,
          { version: current.version, ownerId: c.id },
          422,
        );
        expect(refused.code).toBe('PROJECT_OWNER_NOT_MANAGER');
        expect(await getProject(page.request, projectId)).toMatchObject({ ownerId: a.id, version: current.version });
      });

      await test.step('hand ownership to E: E owns the project, A stays a manager', async () => {
        await newOwner.click();
        await page.getByRole('option', { name: optionLabel(managerE), exact: true }).click();
        await ownerSection.getByRole('button', { name: t('project:settings.transfer'), exact: true }).click();
        const confirm = page.getByRole('dialog', { name: t('project:settings.transferTitle') });
        await expect(confirm).toContainText(t('project:settings.transferConfirm', { name: managerE.displayName }));
        await checkScreen(page, 'ownership transfer dialog');
        const moved = await apiResponseTo(page, 'PATCH', `/api/v1/projects/${projectId}`, () =>
          confirm.getByRole('button', { name: t('project:settings.transfer'), exact: true }).click(),
        );
        expect(moved.status()).toBe(200);
        await expect(
          page.getByRole('alert').filter({ hasText: t('project:settings.transferred', { name: managerE.displayName }) }),
        ).toBeVisible();
        await expect(page.getByRole('main')).toContainText(t('project:ownerLabel', { name: managerE.displayName }));
        await expect(ownerSection).toContainText(t('project:settings.currentOwner', { name: managerE.displayName }));

        expect(await getProject(page.request, projectId)).toMatchObject({
          ownerId: e.id,
          owner: { id: e.id, displayName: managerE.displayName },
          myRole: 'MANAGER',
        });
        expect(await rolesIn(page.request, projectId)).toEqual({ [a.id]: 'MANAGER', [c.id]: 'MEMBER', [e.id]: 'MANAGER' });
      });
    },
  );
});
