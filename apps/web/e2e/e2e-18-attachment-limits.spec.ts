/**
 * E2E-18 첨부 한도 화면 (D-149) — the limits a workspace OWNER sets on the settings screen reach the upload screens
 * before anything is sent, and a system administrator's per-project file limit (D-148) is set in the /admin dialog and
 * bounds what the owner may lower the workspace value to. 1 MB on screen is 1 MiB (the server's `DataSize` megabyte).
 * Data is prepared through the API (D-142: 60 s per test, so the wiki check is its own test). The administrator is the
 * fixed one of the language project (`E2E_SYSTEM_ADMINS`, shared with E2E-17 — it registers or signs in).
 */
import type { APIRequestContext, Locator, Page } from '@playwright/test';

import {
  apiGet,
  apiPatch,
  createProject,
  createTask,
  createTeamWorkspace,
  createWikiPage,
  newAccount,
  register,
  registerOrSignIn,
  taskAttachments,
  TEST_PASSWORD,
  type Workspace,
} from './support/api';
import type { SampleFile } from './support/files';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { E2E_SYSTEM_ADMINS } from './support/start-api';
import { apiResponseTo, requestsDuring, shownFileSize } from './support/ui';

import type { components } from '../src/api/generated/schema';

type AdminProjectPage = components['schemas']['AdminProjectPage'];
type AdminProjectSummary = components['schemas']['AdminProjectSummary'];

const MIB = 1024 * 1024;

/** The web list's page size (features/admin/api.ts — the contract's default). */
const WEB_PAGE_SIZE = 20;

/** A plain-text file of exactly `bytes` bytes (an allowed type, typed by its bytes — D-050). */
function sizedFile(name: string, bytes: number): SampleFile {
  return { name, mimeType: 'text/plain', buffer: Buffer.alloc(bytes, 'a') };
}

/** Picks files the way a person does: the button opens the browser's file chooser. */
async function chooseFiles(page: Page, opener: () => Promise<void>, files: SampleFile[]): Promise<void> {
  const chooser = page.waitForEvent('filechooser');
  await opener();
  await (await chooser).setFiles(files);
}

/** SCR-06's limits section (OWNER/ADMIN only — OQ4), named by its heading. */
function limitsSection(page: Page, t: Translate): Locator {
  return page.getByRole('region', { name: t('workspace:limits.title'), exact: true });
}

/** "'name' could not be uploaded. One file can be at most <size>." — the refusal the screens show before sending. */
function tooLargeText(t: Translate, name: string, size: string): string {
  return t('attachment:upload.failed', { name, reason: t('attachment:upload.errors.tooLarge', { size }) });
}

/**
 * The 1-based page of the admin list that holds the project, found by paging the admin API in the web's page size
 * (other workers add projects meanwhile, so neither page 1 nor one large page is assumed to hold it — D-147 B-B2).
 */
async function adminListPageOf(request: APIRequestContext, projectId: string): Promise<number> {
  for (let index = 0; ; index += 1) {
    const result = await apiGet<AdminProjectPage>(request, `/admin/projects?page=${index}&size=${WEB_PAGE_SIZE}`);
    if (result.items.some((item: AdminProjectSummary) => item.id === projectId)) {
      return index + 1;
    }
    if (index + 1 >= result.totalPages) {
      throw new Error(`project ${projectId} is on no page of the admin list (${result.totalElements} rows)`);
    }
  }
}

test.describe('E2E-18 attachment limits', () => {
  test(
    'E2E-18 a team owner sets a 1 MB file limit on the settings screen; a task refuses 1 MiB + 1 byte before sending and takes exactly 1 MiB',
    { tag: ['@E2E-18', '@D-149'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const owner = newAccount('18', testInfo, lang === 'ko' ? '한도 소유자' : 'Limits owner');
      await register(page.request, owner, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(page.request, `E2E-18 ${owner.suffix}`);
      const project = await createProject(page.request, { workspaceId: workspace.id, name: `Limits ${owner.suffix}` });
      const task = await createTask(page.request, project.id, { title: `Upload check ${owner.suffix}` });
      const oneMb = await shownFileSize(page, MIB, lang);

      // ── The settings screen: the owner types 1 (MB) and saves ──
      await page.goto(`/workspaces/${workspace.id}`);
      const section = limitsSection(page, t);
      const fileLimit = section.getByRole('textbox', { name: t('workspace:limits.fileLabel'), exact: true });
      await expect(fileLimit).toHaveValue('');
      await fileLimit.fill('1');
      const saved = await apiResponseTo(page, 'PATCH', `/api/v1/workspaces/${workspace.id}`, () =>
        section.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
      );
      expect(saved.status()).toBe(200);
      // The stored value is 1 MiB (the request bodies are the unit tests' — WorkspaceAttachmentLimits.test.tsx); the quota
      // was not touched.
      expect((await saved.json()) as Workspace).toMatchObject({
        attachmentMaxFileSizeBytes: MIB,
        attachmentQuotaBytes: null,
        version: workspace.version + 1,
      });
      await expect(page.getByRole('alert').filter({ hasText: t('workspace:limits.saved') })).toBeVisible();
      await expect(fileLimit).toHaveValue('1');
      await checkScreen(page, 'workspace attachment limits (D-149)');

      // ── The task: 1 MiB + 1 byte is refused on the screen, nothing is sent ──
      await page.goto(`/projects/${project.id}/tasks/${task.id}`);
      const attachments = page.getByRole('region', { name: t('attachment:title'), exact: true });
      const uploadButton = attachments.getByRole('button', { name: t('attachment:upload.button'), exact: true });
      const uploadPath = `/api/v1/tasks/${task.id}/attachments`;
      const tooBig = sizedFile(`too-big-${owner.suffix}.txt`, MIB + 1);
      const sent = await requestsDuring(
        page,
        'POST',
        uploadPath,
        () => chooseFiles(page, () => uploadButton.click(), [tooBig]),
        () => expect(attachments.getByRole('alert').filter({ hasText: tooLargeText(t, tooBig.name, oneMb) })).toBeVisible(),
      );
      expect(sent, 'the file above the limit is refused before sending').toEqual([]);
      // The refusal names a formatted size next to the text (and the hint names the limit and the storage left).
      await checkScreen(page, 'task upload refused before sending (D-149)');

      // ── Exactly 1 MiB is allowed (like the server): uploaded and listed ──
      const exact = sizedFile(`exact-${owner.suffix}.txt`, MIB);
      const uploaded = await apiResponseTo(page, 'POST', uploadPath, () =>
        chooseFiles(page, () => uploadButton.click(), [exact]),
      );
      expect(uploaded.status()).toBe(201);
      const table = attachments.getByRole('table', { name: t('attachment:table.caption'), exact: true });
      const row = table.getByRole('row').filter({ has: page.getByRole('link', { name: exact.name, exact: true }) });
      await expect(row).toHaveCount(1);
      await expect(row.getByRole('cell').nth(0)).toHaveText(oneMb);
      expect((await taskAttachments(page.request, task.id)).map((attachment) => attachment.sizeBytes)).toEqual([MIB]);
    },
  );

  test(
    'E2E-18 a wiki page of a workspace with a 1 MB file limit refuses 1 MiB + 1 byte before sending',
    { tag: ['@E2E-18', '@D-149'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const owner = newAccount('18', testInfo, lang === 'ko' ? '위키 소유자' : 'Wiki owner');
      await register(page.request, owner, { locale: lang, timeZone });
      const created = await createTeamWorkspace(page.request, `E2E-18 wiki ${owner.suffix}`);
      // The settings screen's save is the first test's; here the same PATCH goes through the API.
      const workspace = await apiPatch<Workspace>(page.request, `/workspaces/${created.id}`, {
        version: created.version,
        attachmentMaxFileSizeBytes: MIB,
      });
      expect(workspace.attachmentMaxFileSizeBytes).toBe(MIB);
      const wikiPage = await createWikiPage(page.request, workspace.id, { title: `Limits ${owner.suffix}` });
      const oneMb = await shownFileSize(page, MIB, lang);

      await page.goto(`/workspaces/${workspace.id}/wiki/pages/${wikiPage.id}`);
      await page.getByRole('button', { name: t('wiki:page.edit'), exact: true }).click();
      await expect(page.getByRole('textbox', { name: t('wiki:editor.label'), exact: true })).toBeVisible();
      const tooBig = sizedFile(`too-big-${owner.suffix}.txt`, MIB + 1);
      const sent = await requestsDuring(
        page,
        'POST',
        `/api/v1/wiki/pages/${wikiPage.id}/files`,
        () =>
          chooseFiles(
            page,
            () =>
              page
                .getByRole('toolbar', { name: t('wiki:editor.toolbar.label'), exact: true })
                .getByRole('button', { name: t('wiki:editor.toolbar.upload'), exact: true })
                .click(),
            [tooBig],
          ),
        () => expect(page.getByRole('alert').filter({ hasText: tooLargeText(t, tooBig.name, oneMb) })).toBeVisible(),
      );
      expect(sent, 'the wiki file above the limit is refused before sending').toEqual([]);
    },
  );

  test(
    'E2E-18 the system administrator sets a 10 MB project file limit in the /admin dialog; the owner then cannot lower the workspace file limit to 5 MB',
    { tag: ['@E2E-18', '@D-149'] },
    async ({ page, openPage, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const options = { locale: lang, timeZone } as const;
      // Someone else's team and project — the administrator is not a member of either.
      const owner = newAccount('18', testInfo, lang === 'ko' ? '팀 소유자' : 'Team owner');
      const ownerPage = await openPage();
      await register(ownerPage.request, owner, options);
      // "0 0" sorts the workspace before every other one of the E2E data — the "E2E-NN …" ones and E2E-17's "0 E2E-17 …"
      // (a digit before a letter, also where a collation skips spaces) — so only the other language's row and retries
      // come before it, each named by its language: the row stays at the top of page 1 while other workers add projects.
      const workspace = await createTeamWorkspace(ownerPage.request, `0 0 E2E-18 ${lang} ${owner.suffix}`);
      const projectName = `${lang === 'ko' ? '한도 프로젝트' : 'Limit project'} ${owner.suffix}`;
      const project = await createProject(ownerPage.request, { workspaceId: workspace.id, name: projectName });

      const admin = await registerOrSignIn(
        page.request,
        {
          email: E2E_SYSTEM_ADMINS[lang],
          password: TEST_PASSWORD,
          displayName: lang === 'ko' ? 'E2E 시스템 관리자' : 'E2E system admin',
          suffix: lang,
        },
        options,
      );
      expect(admin.systemAdmin, 'the launcher/compose list names this account').toBe(true);

      // ── The row, on whichever page holds it now (looked up again if other workers moved it meanwhile) ──
      const table = page.getByRole('table', { name: t('admin:projects.tableCaption'), exact: true });
      const row = table.getByRole('row').filter({ has: page.getByRole('rowheader', { name: projectName, exact: true }) });
      const openRowPage = async () => {
        const listPage = await adminListPageOf(page.request, project.id);
        await page.goto(listPage > 1 ? `/admin?page=${listPage}` : '/admin');
        await expect(row).toHaveCount(1, { timeout: 5_000 });
      };
      await expect(openRowPage).toPass({ timeout: 20_000 });
      // Columns after the project (a row header): workspace, type, owner, state, file limit, applies now, actions.
      const cells = row.getByRole('cell');
      await expect(cells.nth(4)).toHaveText(t('admin:projects.followsWorkspace'));

      // ── The dialog: 10 (MB), the workspace bound in its description ──
      const change = row.getByRole('button', { name: t('admin:projects.changeLimitFor', { name: projectName }), exact: true });
      await expect(change).toHaveText(t('admin:projects.changeLimit'));
      await change.click();
      const dialog = page.getByRole('dialog', { name: t('admin:limit.title', { name: projectName }), exact: true });
      const input = dialog.getByRole('textbox', { name: t('admin:limit.fileLabel'), exact: true });
      await expect(input).toBeFocused();
      const bound = await shownFileSize(page, 20 * MIB, lang);
      await expect(input).toHaveAccessibleDescription(t('admin:limit.fileHint', { bound }));
      await input.fill('10');
      await checkScreen(page, 'project file limit dialog (D-149)');
      const saved = await apiResponseTo(page, 'PUT', `/api/v1/admin/projects/${project.id}/attachment-limits`, () =>
        dialog.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
      );
      expect(saved.status()).toBe(200);
      expect((await saved.json()) as AdminProjectSummary).toMatchObject({
        id: project.id,
        version: project.version + 1,
        attachmentMaxFileSizeBytes: 10 * MIB,
        effectiveAttachmentMaxFileSizeBytes: 10 * MIB,
      });
      await expect(dialog).toBeHidden();
      // Focus is back on the row's button (the save re-read the list; the row sorts first, so it stayed on this page).
      await expect(change).toBeFocused();
      // The list shows the new values — on whichever page holds the row now, should it have moved after all.
      const tenMb = await shownFileSize(page, 10 * MIB, lang);
      await expect(async () => {
        if ((await row.count()) === 0) {
          await openRowPage();
        }
        await expect(cells.nth(4)).toHaveText(tenMb, { timeout: 5_000 });
        await expect(cells.nth(5)).toHaveText(tenMb, { timeout: 5_000 });
      }).toPass({ timeout: 20_000 });

      // ── The owner cannot lower the workspace file limit below the project's 10 MB ──
      await ownerPage.goto(`/workspaces/${workspace.id}`);
      const section = limitsSection(ownerPage, t);
      const fileLimit = section.getByRole('textbox', { name: t('workspace:limits.fileLabel'), exact: true });
      await fileLimit.fill('5');
      // The refusal is the point of this step (the owner's browser shares the watch).
      watch.allowApiError('PATCH', new RegExp(`^/api/v1/workspaces/${workspace.id}$`), 422);
      const refused = await apiResponseTo(ownerPage, 'PATCH', `/api/v1/workspaces/${workspace.id}`, () =>
        section.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
      );
      expect(refused.status()).toBe(422);
      await expect(section.getByText(t('validation:attachmentFileLimitRefused'), { exact: true })).toBeVisible();
      await expect(fileLimit).toBeFocused();
      await expect(fileLimit).toHaveValue('5');
      await checkScreen(ownerPage, 'workspace file limit refused (D-149)');
      const stored = await apiGet<Workspace>(ownerPage.request, `/workspaces/${workspace.id}`);
      expect(stored.attachmentMaxFileSizeBytes, 'the workspace value is unchanged').toBeNull();
    },
  );
});
