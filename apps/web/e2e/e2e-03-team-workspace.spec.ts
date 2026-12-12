/**
 * E2E-03 팀 워크스페이스 생성 (testing-strategy §5.4) — AC-003, with member management (AC-005 screen part, AC-006
 * hidden controls) and FR-011 switching. Korean and English (every flow runs in both since P8-T13). D-136: a team
 * project opened straight from its URL in a fresh browser makes the navigation follow the project's workspace.
 */
import type { Page } from '@playwright/test';

import { createProject, createTeamWorkspace, newAccount, register, workspaceMembers, workspaces } from './support/api';
import { checkScreen, expect, test } from './support/fixtures';

const ADD_MEMBER = /^\/api\/v1\/workspaces\/[^/]+\/members$/;

function mainList(page: Page) {
  return page.getByRole('main').getByRole('listitem');
}

test.describe('E2E-03 team workspace', () => {
  test(
    'E2E-03 creates a team workspace, adds a registered member, changes the role, and the member sees it',
    { tag: ['@E2E-03', '@AC-003'] },
    async ({ page, playwright, baseURL, openPage, lang, t, watch }, testInfo) => {
      // Accounts in the run's language and browser time zone; names in that language (ASCII in English — §10).
      const where = { locale: lang, timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul' };
      const owner = newAccount('03', testInfo, lang === 'ko' ? '소유자' : 'Owner');
      const colleague = newAccount('03', testInfo, lang === 'ko' ? '동료' : 'Colleague');
      const unregistered = newAccount('03', testInfo, lang === 'ko' ? '미가입' : 'Unregistered').email;
      const teamName = `${lang === 'ko' ? 'E2E 디자인팀' : 'E2E design team'} ${owner.suffix}`;
      // The owner registers through this browser's own request context, so the browser is signed in as the owner.
      await register(page.request, owner, where);
      const api = await playwright.request.newContext({ baseURL });
      try {
        await register(api, colleague, where);
      } finally {
        await api.dispose();
      }
      const switcher = page.getByRole('combobox', { name: t('workspace:switcher.label') });
      const ownerRole = t('workspace:myRole', { role: t('workspace:role.OWNER') });

      await test.step('the list starts with the personal workspace, marked in text', async () => {
        await page.goto('/workspaces');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:workspaces.title') })).toBeVisible();
        const personal = mainList(page).first();
        await expect(personal).toContainText(t('workspace:personalName'));
        await expect(personal).toContainText(t('workspace:type.PERSONAL'));
        await expect(personal).toContainText(ownerRole);
        await expect(page.getByRole('heading', { name: t('workspace:list.teamEmptyTitle') })).toBeVisible();
        await checkScreen(page, 'workspace list');
      });

      await test.step('create the team workspace', async () => {
        // The same action is offered twice while there is no team workspace yet (page header and empty state).
        await page
          .getByRole('button', { name: t('workspace:list.create') })
          .first()
          .click();
        const dialog = page.getByRole('dialog', { name: t('workspace:create.title') });
        await dialog.getByRole('textbox', { name: t('workspace:create.name'), exact: true }).fill(teamName);
        await dialog.getByRole('textbox', { name: t('workspace:create.description') }).fill(lang === 'ko' ? 'E2E-03 팀 워크스페이스' : 'E2E-03 team workspace');
        await checkScreen(page, 'create team workspace dialog');
        await dialog.getByRole('button', { name: t('workspace:create.submit'), exact: true }).click();

        await expect(dialog).toBeHidden();
        await expect(
          page.getByRole('alert').filter({ hasText: t('workspace:create.success', { name: teamName }) }),
        ).toBeVisible();
        const team = mainList(page).filter({ hasText: teamName });
        await expect(team).toContainText(t('workspace:type.TEAM'));
        await expect(team).toContainText(ownerRole);
        await expect(team).toContainText(t('workspace:list.justCreated'));
        await expect(mainList(page).first(), 'PERSONAL first').toContainText(t('workspace:personalName'));
      });

      const teamId =
        await test.step('the API has the same: PERSONAL first, the new TEAM owned by its creator', async () => {
          const list = await workspaces(page.request);
          expect(list.map((workspace) => workspace.type)).toEqual(['PERSONAL', 'TEAM']);
          expect(list[1]).toMatchObject({ name: teamName, type: 'TEAM', myRole: 'OWNER', memberCount: 1 });
          return list[1]?.id ?? '';
        });

      await test.step('switching to it moves the navigation into the workspace', async () => {
        await switcher.click();
        await page.getByRole('option', { name: teamName }).click();
        await expect(page).toHaveURL(`/workspaces/${teamId}`);
        await expect(page.getByRole('heading', { level: 1, name: teamName })).toBeVisible();
        await expect(switcher).toHaveValue(teamName);
        // FR-011: projects follow the current workspace.
        await expect(
          page.getByRole('navigation', { name: t('nav:label') }).getByRole('link', { name: t('nav:items.projects') }),
        ).toHaveAttribute('href', `/workspaces/${teamId}/projects`);
        await expect(page.getByRole('main')).toContainText(ownerRole);
        await checkScreen(page, 'team workspace (owner)');
      });

      await test.step('add a registered user by email', async () => {
        await page.getByRole('button', { name: t('workspace:members.add'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('workspace:addMember.title') });
        await dialog.getByRole('textbox', { name: t('workspace:addMember.email') }).fill(colleague.email);
        await expect(dialog.getByRole('radio', { name: t('workspace:role.MEMBER') })).toBeChecked();
        await checkScreen(page, 'add member dialog');
        await dialog.getByRole('button', { name: t('workspace:addMember.submit'), exact: true }).click();

        await expect(dialog).toBeHidden();
        await expect(
          page
            .getByRole('alert')
            .filter({ hasText: t('workspace:addMember.success', { name: colleague.displayName }) }),
        ).toBeVisible();
        const row = page.getByRole('row').filter({ hasText: colleague.email });
        await expect(row).toContainText(colleague.displayName);
        await expect(page.getByRole('main')).toContainText(t('workspace:members.total', { count: 2 }));
      });

      await test.step('an unregistered email is refused with an explanation', async () => {
        watch.allowApiError('POST', ADD_MEMBER, 422);
        await page.getByRole('button', { name: t('workspace:members.add'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('workspace:addMember.title') });
        const email = dialog.getByRole('textbox', { name: t('workspace:addMember.email') });
        await email.fill(unregistered);
        await dialog.getByRole('button', { name: t('workspace:addMember.submit'), exact: true }).click();
        await expect(email).toHaveAttribute('aria-invalid', 'true');
        await expect(dialog).toContainText(t('apiErrors:code.USER_NOT_REGISTERED'));
        await dialog.getByRole('button', { name: t('common:actions.cancel') }).click();
        await expect(dialog).toBeHidden();
      });

      await test.step('make the member an admin', async () => {
        const role = page.getByRole('combobox', {
          name: t('workspace:members.roleFor', { name: colleague.displayName }),
        });
        await expect(role).toHaveValue(t('workspace:role.MEMBER'));
        await role.click();
        await page.getByRole('option', { name: t('workspace:role.ADMIN'), exact: true }).click();
        await expect(
          page.getByRole('alert').filter({
            hasText: t('workspace:members.roleChanged', {
              name: colleague.displayName,
              role: t('workspace:role.ADMIN'),
            }),
          }),
        ).toBeVisible();
        await expect(role).toHaveValue(t('workspace:role.ADMIN'));

        const members = await workspaceMembers(page.request, teamId);
        expect(Object.fromEntries(members.map((member) => [member.email, member.role]))).toEqual({
          [owner.email]: 'OWNER',
          [colleague.email]: 'ADMIN',
        });
      });

      await test.step('the member signs in and finds the workspace, as an admin', async () => {
        const colleaguePage = await openPage();
        await colleaguePage.goto('/login');
        await colleaguePage.getByRole('textbox', { name: t('auth:fields.email'), exact: true }).fill(colleague.email);
        await colleaguePage
          .getByRole('textbox', { name: t('auth:fields.password'), exact: true })
          .fill(colleague.password);
        await colleaguePage.getByRole('button', { name: t('auth:login.submit'), exact: true }).click();
        await expect(colleaguePage).toHaveURL('/');

        await colleaguePage.goto('/workspaces');
        const team = mainList(colleaguePage).filter({ hasText: teamName });
        await expect(team).toContainText(t('workspace:type.TEAM'));
        await expect(team).toContainText(t('workspace:myRole', { role: t('workspace:role.ADMIN') }));
        expect(await workspaces(colleaguePage.request)).toContainEqual(
          expect.objectContaining({ id: teamId, type: 'TEAM', myRole: 'ADMIN', memberCount: 2 }),
        );

        await team.getByRole('link', { name: teamName }).click();
        await expect(colleaguePage).toHaveURL(`/workspaces/${teamId}`);
        await expect(colleaguePage.getByRole('heading', { level: 1, name: teamName })).toBeVisible();
        // An admin manages members but cannot touch an owner (D-013): the owner's role is plain text.
        await expect(
          colleaguePage.getByRole('button', { name: t('workspace:members.add'), exact: true }),
        ).toBeVisible();
        await expect(colleaguePage.getByText(t('workspace:members.ownerOnlyHint'))).toBeVisible();
        await expect(
          colleaguePage.getByRole('combobox', { name: t('workspace:members.roleFor', { name: owner.displayName }) }),
        ).toHaveCount(0);
        await expect(colleaguePage.getByRole('row').filter({ hasText: owner.email })).toContainText(
          t('workspace:role.OWNER'),
        );
      });
    },
  );

  test(
    'E2E-03 the personal workspace has no member management',
    { tag: ['@E2E-03'] },
    async ({ page, lang, t }, testInfo) => {
      const account = newAccount('03', testInfo, lang === 'ko' ? '개인' : 'Personal');
      const me = await register(page.request, account, {
        locale: lang,
        timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul',
      });

      await page.goto(`/workspaces/${me.personalWorkspaceId}`);
      await expect(page.getByRole('heading', { level: 1, name: t('workspace:personalName') })).toBeVisible();
      await expect(page.getByRole('main')).toContainText(t('workspace:type.PERSONAL'));
      await expect(page.getByText(t('workspace:members.personalRestricted'))).toBeVisible();
      await expect(page.getByRole('button', { name: t('workspace:members.add'), exact: true })).toHaveCount(0);
      await expect(
        page.getByRole('combobox', { name: t('workspace:members.roleFor', { name: account.displayName }) }),
      ).toHaveCount(0);
      await expect(page.getByRole('row').filter({ hasText: account.email })).toContainText(t('workspace:role.OWNER'));
      await checkScreen(page, 'personal workspace');
    },
  );

  test(
    'E2E-03 a team project view opened from its URL in a fresh browser makes the team workspace current (D-136)',
    { tag: ['@E2E-03', '@FR-011'] },
    async ({ page, lang, t }, testInfo) => {
      const account = newAccount('03', testInfo, lang === 'ko' ? '팀원' : 'Member');
      await register(page.request, account, {
        locale: lang,
        timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul',
      });
      const team = await createTeamWorkspace(page.request, `${lang === 'ko' ? 'E2E 팀' : 'E2E team'} ${account.suffix}`);
      const project = await createProject(page.request, {
        workspaceId: team.id,
        name: `${lang === 'ko' ? '팀 프로젝트' : 'Team project'} ${account.suffix}`,
      });
      // A fresh browser: signed in through the API, nothing remembered (no `taskflow.lastWorkspaceId` — the run's
      // language and colour scheme may be there).
      const remembered = async () =>
        (await page.context().storageState()).origins
          .flatMap((origin) => origin.localStorage)
          .find((item) => item.name === 'taskflow.lastWorkspaceId')?.value;
      expect(await remembered()).toBeUndefined();
      // Every document the page loads: the one `goto` — a reload or another page load would be a second.
      const documents: string[] = [];
      page.on('request', (request) => {
        if (request.resourceType() === 'document' && request.frame() === page.mainFrame()) {
          documents.push(request.url());
        }
      });

      await page.goto(`/projects/${project.id}/list`);
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
      await expect(page.getByRole('main')).toContainText(project.name);

      // The project view remembered its workspace, and the navigation follows it — no reload, no other navigation.
      const navigation = page.getByRole('navigation', { name: t('nav:label') });
      await expect(navigation.getByRole('combobox', { name: t('workspace:switcher.label') })).toHaveValue(team.name);
      await expect(navigation.getByRole('link', { name: t('nav:items.projects') })).toHaveAttribute(
        'href',
        `/workspaces/${team.id}/projects`,
      );
      expect(await remembered()).toBe(team.id);
      expect(documents).toEqual([expect.stringMatching(new RegExp(`/projects/${project.id}/list$`))]);
      await expect(page).toHaveURL(`/projects/${project.id}/list`);
    },
  );
});
