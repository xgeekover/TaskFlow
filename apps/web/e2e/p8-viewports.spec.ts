/**
 * Phase 8 viewport smoke (testing-strategy §3.4 "뷰포트", §11 "Phase 8 점검", §13.9 — P8-T12), in Korean (`ko`) and
 * English (`en` — long English, NFR-065):
 * - **1024 × 768** (tablet, NFR-102) and **360 × 740** (small phone, NFR-103): the core functions NFR-103 lists — sign-up,
 *   reset request, sign-in, dashboard, my tasks, a new task, its page and an edit, a status change through the card's
 *   menu, a schedule through the gantt's date dialog (tapped — touch opens the dialog, D-067), a comment, an attachment
 *   up and down, notifications, the language setting — then every other screen. On every state: `checkLayout` = the
 *   checks of every state (axe serious/critical 0, raw keys, Hangul in the English chrome) + the whole page never scrolls
 *   sideways (`scrollWidth ≤ clientWidth` — the board, the gantt and wide tables scroll inside) + no button, tab, link or
 *   menu item outside the window, clipped, truncated without its full text, or covering another (NFR-065).
 * - **Touch targets** (NFR-104, 360 px): the primary targets are ≥ 44 × 44 CSS px. "Primary" here = the header's
 *   controls (menu, language, notifications, user menu) and the one control each core function of NFR-103 is done with
 *   on its screen (submit buttons, "new task", the card's status menu, save, comment, upload, mark as read, the
 *   language select). Text inputs are not counted.
 * - **Tablet navigation** (NFR-102: "사이드 내비게이션은 접힘"): at 1024 px the side navigation is folded behind the menu
 *   button.
 * - **200 % zoom** (§11, F7): `ZOOM_200` — the CSS-pixel layout of a 1280 × 720 window at 200 % (support/screens.ts says
 *   exactly what that is and is not); the core flow works and the same layout checks hold.
 *
 * Both sizes are touch devices (`hasTouch`); the navigation folds behind the menu button below 1280 px
 * (`NAV_FOLD_WIDTH`, src/app/layouts/AppLayout.tsx), the phone layout starts below Mantine's `sm` (768 px). A
 * behavioural defect is asserted the way it should be and marked `test.fail()` with its DEF id (the test turns red once
 * it is fixed — then the mark comes off). The mark is set right before the DEF assertion, after the automatic checks
 * (`watch`) were asserted, so setup and every other check stay unexpected failures; a sibling test without the mark
 * walks the same screens, so reaching them is still checked.
 */
import type { APIRequestContext, Locator, Page, TestInfo } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  confirmPasswordReset,
  createComment,
  createCustomField,
  createMilestone,
  createProject,
  createTask,
  createTeamWorkspace,
  currentUser,
  dashboardOverview,
  getTask,
  newAccount,
  notifications,
  register,
  type Task,
  workflowStatuses,
  workspaceProjects,
} from './support/api';
import { pngFile } from './support/files';
import { expect, test, type Translate } from './support/fixtures';
import { type Language, translate } from './support/i18n';
import { mailTo, readMail, redactToken } from './support/mail';
import {
  checkLayout,
  PHONE,
  TABLET,
  targetSizes,
  tooSmall,
  ZOOM_200,
} from './support/screens';
import { addDays, apiResponseTo, startingWith, statusNameIn, tabTo } from './support/ui';

const h1 = (page: Page, name: string | RegExp) => page.getByRole('heading', { level: 1, name });

/**
 * An element's focus ring, read the way K-7 reads one (p8-keyboard.spec.ts `FOCUS_STEP`): whether it matches
 * `:focus-visible`, and its outline (the ring of a scroll box — `.tf-scroll-region:focus-visible`, app/global.css):
 * whether one is drawn (a style other than `none`, a width above 0) and how. The offset is left out — it alone draws
 * nothing. Runs in the page (`evaluate` — the e2e project has no DOM types, hence the casts).
 */
function ring(element: unknown): Ring {
  type Outline = Record<'outlineStyle' | 'outlineWidth' | 'outlineColor', string>;
  const view = globalThis as unknown as { getComputedStyle(element: unknown): Outline };
  const s = view.getComputedStyle(element);
  return {
    focusVisible: (element as { matches(selector: string): boolean }).matches(':focus-visible'),
    drawn: s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) > 0,
    outline: [s.outlineStyle, s.outlineWidth, s.outlineColor].join(' | '),
  };
}

interface Ring {
  focusVisible: boolean;
  drawn: boolean;
  outline: string;
}

/** A data name in the test's language — ASCII in English, so the Hangul scan sees only the chrome. */
function named(lang: Language, ko: string, en: string, suffix: string): string {
  return `${lang === 'ko' ? ko : en} ${suffix}`;
}

/**
 * Follows a main-menu link the way the layout offers it: below 1280 px the navigation is folded behind the menu button
 * (opened first), from 1280 px up the links are on screen.
 */
async function viaNavigation(page: Page, t: Translate, item: 'dashboard' | 'myTasks' | 'notifications' | 'settings') {
  const burger = page.getByRole('banner').getByRole('button', { name: t('nav:open'), exact: true });
  if (await burger.isVisible()) {
    await burger.click();
  }
  const nav = page.getByRole('navigation', { name: t('nav:label') });
  await expect(nav).toBeInViewport();
  await nav.getByRole('link', { name: t(`nav:items.${item}`), exact: true }).click();
}

/**
 * From this window width up the signed-in header also holds the language select (Mantine `xs`, src/app/layouts/
 * AppLayout.tsx `HEADER_LANGUAGE_WIDTH`); below it only the settings page has it, and the theme button stays (D-121, the
 * user's choice Q1 = B).
 */
const HEADER_LANGUAGE_MIN_WIDTH = 576;

/**
 * The header's controls of a signed-in screen (the menu button only where the navigation is folded, the language select
 * only from {@link HEADER_LANGUAGE_MIN_WIDTH} up).
 */
function headerTargets(page: Page, t: Translate): { name: string; locator: Locator }[] {
  const banner = page.getByRole('banner');
  const withLanguage = (page.viewportSize()?.width ?? 0) >= HEADER_LANGUAGE_MIN_WIDTH;
  return [
    { name: 'header: open menu', locator: banner.getByRole('button', { name: t('nav:open'), exact: true }) },
    ...(withLanguage
      ? [{ name: 'header: language', locator: banner.getByRole('combobox', { name: t('common:language.label') }) }]
      : []),
    { name: 'header: theme', locator: banner.getByRole('button', { name: t('common:colorScheme.label'), exact: true }) },
    { name: 'header: notifications', locator: banner.getByRole('link', { name: startingWith(t('common:header.notifications')) }) },
    { name: 'header: user menu', locator: banner.getByRole('button', { name: t('common:header.userMenu'), exact: true }) },
  ];
}

/** Another user who puts me in a project of theirs and assigns me a task there: one unread notification for me. */
async function notifyMe(
  meEmail: string,
  meId: string,
  newApi: () => Promise<APIRequestContext>,
  lang: Language,
  testInfo: TestInfo,
): Promise<{ title: string }> {
  const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
  const otherApi = await newApi();
  const other = newAccount('p8v', testInfo, lang === 'ko' ? '동료' : 'Colleague');
  await register(otherApi, other, { locale: lang, timeZone });
  const workspace = await createTeamWorkspace(otherApi, named(lang, '현장 팀', 'Field team', other.suffix));
  await addWorkspaceMember(otherApi, workspace.id, meEmail);
  const project = await createProject(otherApi, { workspaceId: workspace.id, name: named(lang, '현장 점검', 'Site check', other.suffix) });
  await addProjectMember(otherApi, project.id, meId, 'MEMBER');
  const title = named(lang, '현장 사진 정리', 'Sort the site photos', other.suffix);
  await createTask(otherApi, project.id, { title, assigneeId: meId });
  return { title };
}

/**
 * NFR-103's core functions, start to end, at the current viewport. Signs up through the form (so the session is the
 * browser's), and checks the layout of every state it passes.
 */
async function coreFunctions(
  page: Page,
  { t, lang, newApi }: { t: Translate; lang: Language; newApi: () => Promise<APIRequestContext> },
  testInfo: TestInfo,
): Promise<void> {
  const account = newAccount('p8v', testInfo, lang === 'ko' ? '화면' : 'Viewport');
  const main = page.getByRole('main');
  const email = page.getByRole('textbox', { name: t('auth:fields.email'), exact: true });
  const password = page.getByRole('textbox', { name: t('auth:fields.password'), exact: true });

  await test.step('SCR-03 reset request, signed out', async () => {
    await page.goto('/password-reset');
    await expect(h1(page, t('pages:passwordReset.title'))).toBeVisible();
    await checkLayout(page, lang, 'SCR-03 reset request');
    // Not registered yet: the answer is the same either way (no account enumeration, FR-306).
    await email.fill(account.email);
    await page.getByRole('button', { name: t('auth:passwordReset.submit'), exact: true }).click();
    await expect(page.getByRole('status').filter({ hasText: t('auth:passwordReset.sent') })).toBeVisible();
    await checkLayout(page, lang, 'SCR-03 reset link sent');
  });

  await test.step('SCR-02 sign-up through the form → SCR-04 dashboard', async () => {
    await page.goto('/register');
    await expect(h1(page, t('pages:register.title'))).toBeVisible();
    await email.fill(account.email);
    await page.getByRole('textbox', { name: t('auth:fields.displayName'), exact: true }).fill(account.displayName);
    await password.fill(account.password);
    await page.getByRole('textbox', { name: t('auth:fields.passwordConfirm'), exact: true }).fill(account.password);
    await checkLayout(page, lang, 'SCR-02 sign-up filled in');
    await page.getByRole('button', { name: t('auth:register.submit'), exact: true }).click();
    await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
    await checkLayout(page, lang, 'SCR-04 dashboard');
  });

  const me = await currentUser(page.request);
  const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
  const personalProjectId = personal?.id ?? '';
  const personalProjectName = personal?.name ?? '';
  const { today } = await dashboardOverview(page.request);
  const title = named(lang, '화면 크기 점검', 'Check the screen sizes', account.suffix);
  const dates = { startDate: addDays(today, 7), dueDate: addDays(today, 10) };
  const notified = await notifyMe(account.email, me.id, newApi, lang, testInfo);

  await test.step('SCR-05 my tasks, through the main menu', async () => {
    await viaNavigation(page, t, 'myTasks');
    await expect(h1(page, t('pages:myTasks.title'))).toBeVisible();
    await expect(main.getByRole('rowheader', { name: notified.title })).toBeVisible();
    await checkLayout(page, lang, 'SCR-05 my tasks');
  });

  const task = await test.step('SCR-08 → a new task in its dialog', async () => {
    await page.goto(`/projects/${personalProjectId}`);
    await expect(h1(page, personalProjectName)).toBeVisible();
    await checkLayout(page, lang, 'SCR-08 project overview');
    await main.getByRole('button', { name: t('task:list.create'), exact: true }).click();
    const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
    await dialog.getByRole('textbox', { name: t('task:form.title'), exact: true }).fill(title);
    await checkLayout(page, lang, 'SCR-09 new task dialog');
    const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${personalProjectId}/tasks`, () =>
      dialog.getByRole('button', { name: t('task:form.submit'), exact: true }).click(),
    );
    expect(created.status()).toBe(201);
    await expect(dialog).toBeHidden();
    return (await created.json()) as Task;
  });

  await test.step('SCR-14 its page: dates set and saved', async () => {
    await page.goto(`/tasks/${task.id}`);
    await expect(h1(page, title)).toBeVisible();
    await checkLayout(page, lang, 'SCR-14 task');
    await page.getByLabel(t('task:form.startDate'), { exact: true }).fill(dates.startDate);
    await page.getByLabel(t('task:form.dueDate'), { exact: true }).fill(dates.dueDate);
    const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${task.id}`, () =>
      page.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
    );
    expect(saved.status()).toBe(200);
    const stored = await getTask(page.request, task.id);
    expect({ startDate: stored.startDate, dueDate: stored.dueDate }).toEqual(dates);
    await checkLayout(page, lang, 'SCR-14 task saved');
  });

  await test.step('SCR-15 a comment, an attachment up and down', async () => {
    const comments = main.getByRole('region', { name: t('comment:sectionTitle'), exact: true });
    await comments.getByRole('textbox', { name: t('comment:form.newLabel'), exact: true }).fill(
      lang === 'ko' ? '작은 화면에서 남긴 댓글입니다.' : 'A comment from a small screen.',
    );
    const posted = await apiResponseTo(page, 'POST', `/api/v1/tasks/${task.id}/comments`, () =>
      comments.getByRole('button', { name: t('comment:form.submit'), exact: true }).click(),
    );
    expect(posted.status()).toBe(201);
    await expect(comments.getByRole('article')).toHaveCount(1);
    await checkLayout(page, lang, 'SCR-15 a comment');

    const files = main.getByRole('region', { name: t('attachment:title'), exact: true });
    const png = pngFile('viewport-check.png');
    const chooser = page.waitForEvent('filechooser');
    const uploaded = await apiResponseTo(page, 'POST', `/api/v1/tasks/${task.id}/attachments`, async () => {
      await files.getByRole('button', { name: t('attachment:upload.button'), exact: true }).click();
      await (await chooser).setFiles(png);
    });
    expect(uploaded.status()).toBe(201);
    const link = files.getByRole('link', { name: png.name, exact: true });
    await expect(link).toBeVisible();
    await checkLayout(page, lang, 'SCR-15 an attachment');
    const download = page.waitForEvent('download');
    await link.click();
    expect((await download).suggestedFilename()).toBe(png.name);
  });

  await test.step('SCR-10 the board: the status through the card\'s menu', async () => {
    const statuses = await workflowStatuses(page.request, personalProjectId);
    const [todo, doing] = statuses;
    await page.goto(`/projects/${personalProjectId}/board`);
    await expect(h1(page, t('pages:projectBoard.title'))).toBeVisible();
    await checkLayout(page, lang, 'SCR-10 board');
    await main.getByRole('button', { name: t('task:board.statusMenuFor', { title }) }).click();
    const menu = page.getByRole('menu');
    await expect(menu.getByRole('menuitemradio', { name: statusNameIn(lang, todo), exact: true })).toHaveAttribute('aria-checked', 'true');
    await checkLayout(page, lang, 'SCR-10 board status menu');
    const moved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${task.id}/status`, () =>
      menu.getByRole('menuitemradio', { name: statusNameIn(lang, doing), exact: true }).click(),
    );
    expect(moved.status()).toBe(200);
    expect((await getTask(page.request, task.id)).status.id).toBe(doing?.id);
  });

  await test.step('SCR-11 the gantt: the schedule through the date dialog (NFR-103)', async () => {
    await page.goto(`/projects/${personalProjectId}/timeline`);
    await expect(h1(page, t('pages:projectTimeline.title'))).toBeVisible();
    const bar = main.getByRole('grid').getByRole('button', { name: startingWith(`${title}, `) });
    await expect(bar).toBeVisible();
    await checkLayout(page, lang, 'SCR-11 gantt');
    // A tap opens it too (the test of its own below, NFR-103); this walk takes the bar's keyboard way (K-4).
    await bar.focus();
    await page.keyboard.press('Enter');
    const dialog = page.getByRole('dialog', { name: t('timeline:dialog.title', { title }) });
    await expect(dialog).toBeVisible();
    await checkLayout(page, lang, 'SCR-11 gantt date dialog');
    const next = { startDate: addDays(today, 8), dueDate: addDays(today, 12) };
    await dialog.getByLabel(t('timeline:dialog.startDate'), { exact: true }).fill(next.startDate);
    await dialog.getByLabel(t('timeline:dialog.dueDate'), { exact: true }).fill(next.dueDate);
    const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${task.id}/schedule`, () =>
      dialog.getByRole('button', { name: t('common:actions.save'), exact: true }).click(),
    );
    expect(saved.status()).toBe(200);
    await expect(dialog).toBeHidden();
    const stored = await getTask(page.request, task.id);
    expect({ startDate: stored.startDate, dueDate: stored.dueDate }).toEqual(next);
  });

  await test.step('SCR-16 notifications: mark the one unread as read', async () => {
    await viaNavigation(page, t, 'notifications');
    await expect(h1(page, t('pages:notifications.title'))).toBeVisible();
    const markRead = main.getByRole('button', { name: startingWith(t('notification:markRead')) });
    await expect(markRead).toHaveCount(1);
    await checkLayout(page, lang, 'SCR-16 notifications');
    const [unread] = await notifications(page.request, { unreadOnly: true });
    const read = await apiResponseTo(page, 'POST', `/api/v1/notifications/${unread?.id ?? ''}/read`, () =>
      markRead.click(),
    );
    expect(read.status()).toBe(204);
    await expect(markRead).toHaveCount(0);
  });

  await test.step('SCR-17 settings: the language, there and back; sign out → SCR-01 sign in', async () => {
    await viaNavigation(page, t, 'settings');
    await expect(h1(page, t('pages:settings.title'))).toBeVisible();
    await checkLayout(page, lang, 'SCR-17 settings');
    const other: Language = lang === 'ko' ? 'en' : 'ko';
    const language = main.getByRole('combobox', { name: t('settings:language.label') });
    const switched = await apiResponseTo(page, 'PATCH', '/api/v1/auth/me', async () => {
      await language.selectOption(other);
    });
    expect(switched.status()).toBe(200);
    await expect(page.locator('html')).toHaveAttribute('lang', other);
    const back = await apiResponseTo(page, 'PATCH', '/api/v1/auth/me', async () => {
      await main.getByRole('combobox', { name: translate(other, 'settings:language.label') }).selectOption(lang);
    });
    expect(back.status()).toBe(200);
    await expect(page.locator('html')).toHaveAttribute('lang', lang);
    await expect(h1(page, t('pages:settings.title'))).toBeVisible();

    await page.getByRole('banner').getByRole('button', { name: t('common:header.userMenu'), exact: true }).click();
    await page.getByRole('menuitem', { name: t('common:header.signOut'), exact: true }).click();
    await expect(h1(page, t('pages:login.title'))).toBeVisible();
    await checkLayout(page, lang, 'SCR-01 sign-in');
    await email.fill(account.email);
    await password.fill(account.password);
    await page.getByRole('button', { name: t('auth:login.submit'), exact: true }).click();
    await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
  });
}

/**
 * The screens the core walk does not pass, as a project manager with data in every view: workspaces (list, a team
 * workspace), its projects, the overview's tabs, list, milestones, field settings.
 */
async function otherScreens(
  page: Page,
  {
    t,
    lang,
    newApi,
    byAssigneeScrolls,
  }: { t: Translate; lang: Language; newApi: () => Promise<APIRequestContext>; byAssigneeScrolls: boolean },
  testInfo: TestInfo,
): Promise<void> {
  const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
  const account = newAccount('p8v', testInfo, lang === 'ko' ? '관리' : 'Manager');
  const me = await register(page.request, account, { locale: lang, timeZone });
  const memberApi = await newApi();
  const memberAccount = newAccount('p8v', testInfo, lang === 'ko' ? '구성' : 'Member');
  const member = await register(memberApi, memberAccount, { locale: lang, timeZone });
  const workspace = await createTeamWorkspace(page.request, named(lang, '제품 팀', 'Product team', account.suffix));
  await addWorkspaceMember(page.request, workspace.id, memberAccount.email);
  const project = await createProject(page.request, {
    workspaceId: workspace.id,
    name: named(lang, '모바일 앱 출시 준비', 'Mobile app launch preparation', account.suffix),
  });
  await addProjectMember(page.request, project.id, member.id, 'MEMBER');
  const { today } = await dashboardOverview(page.request);
  const title = named(lang, '출시 공지 작성', 'Write the launch announcement', account.suffix);
  const task = await createTask(page.request, project.id, {
    title,
    assigneeId: me.id,
    priority: 'HIGH',
    startDate: addDays(today, 7),
    dueDate: addDays(today, 10),
  });
  await createComment(memberApi, task.id, lang === 'ko' ? '초안을 공유합니다.' : 'Sharing the draft.');
  const field = named(lang, '고객 메모', 'Customer note', account.suffix);
  await createCustomField(page.request, project.id, { fieldKey: 'customer_note', name: field, fieldType: 'TEXT' });
  const milestone = named(lang, '정식 출시', 'General availability', account.suffix);
  await createMilestone(page.request, project.id, { name: milestone, dueDate: addDays(today, 30) });
  const main = page.getByRole('main');

  await test.step('SCR-06 workspaces and a team workspace, SCR-07 its projects', async () => {
    await page.goto('/workspaces');
    await expect(h1(page, t('pages:workspaces.title'))).toBeVisible();
    await checkLayout(page, lang, 'SCR-06 workspaces');
    await page.goto(`/workspaces/${workspace.id}`);
    await expect(main.getByRole('button', { name: t('workspace:members.add'), exact: true })).toBeVisible();
    await checkLayout(page, lang, 'SCR-06 team workspace');
    await page.goto(`/workspaces/${workspace.id}/projects`);
    await expect(main.getByRole('link', { name: project.name })).toBeVisible();
    await checkLayout(page, lang, 'SCR-07 projects');
  });

  await test.step('SCR-08 overview and its tabs', async () => {
    await page.goto(`/projects/${project.id}`);
    await expect(h1(page, project.name)).toBeVisible();
    await expect(main.getByRole('region', { name: t('project:detail.summaryTitle'), exact: true })).toBeVisible();
    await checkLayout(page, lang, 'SCR-08 overview');
    // The "by assignee" table (about 760 px) either scrolls sideways inside its box or fits it; which one holds is fixed
    // per size of this walk (`byAssigneeScrolls` in `SIZES`, never measured here). Phone: the main column is narrower
    // than the table, so it scrolls inside its box, and the keyboard scrolls it — Tab to the box (a region named by the
    // table's title), → scrolls it (WCAG 2.1.1). Tablet: the navigation is folded below 1280 px (NFR-102), the main
    // column is about 990 px and the table fits, so its box is a plain box — no named region and no Tab stop (the other
    // branch of the same contract in `ProjectTaskStats`).
    if (byAssigneeScrolls) {
      const byAssignee = main.getByRole('region', { name: t('dashboard:project.byAssigneeTitle'), exact: true });
      await expect(byAssignee.getByRole('table', { name: t('dashboard:project.byAssigneeCaption'), exact: true })).toBeVisible();
      const scrolled = () => byAssignee.evaluate((element: unknown) => (element as { scrollLeft: number }).scrollLeft);
      const widths = await byAssignee.evaluate((element: unknown) => {
        const { scrollWidth, clientWidth } = element as { scrollWidth: number; clientWidth: number };
        return { scrollWidth, clientWidth };
      });
      expect(widths.scrollWidth, 'the table is wider than its box here').toBeGreaterThan(widths.clientWidth);
      expect(await scrolled(), 'not scrolled yet').toBe(0);
      await expect(byAssignee, 'not focused before the Tab walk').not.toBeFocused();
      const resting = await byAssignee.evaluate(ring);
      await tabTo(page, byAssignee, 60);
      // Its keyboard stop shows a ring (P8-FIX-F1 review c1-R5): :focus-visible after Tab, an outline unlike the resting one.
      const focused = await byAssignee.evaluate(ring);
      expect(focused.focusVisible, 'the focused box matches :focus-visible after Tab').toBe(true);
      expect(focused.drawn, `the focused box draws an outline (${focused.outline})`).toBe(true);
      expect(focused.outline, `the focused box's outline differs from its resting one (${resting.outline})`).not.toBe(resting.outline);
      await page.keyboard.press('ArrowRight');
      await expect.poll(scrolled, { message: '→ on the focused box scrolls the table sideways' }).toBeGreaterThan(0);
    } else {
      const caption = { name: t('dashboard:project.byAssigneeCaption'), exact: true };
      await expect(main.getByRole('table', caption)).toBeVisible();
      await expect(
        main.getByRole('region', { name: t('dashboard:project.byAssigneeTitle'), exact: true }),
        'no region named by the table title here',
      ).toHaveCount(0);
      // The box that holds the table: the scroll viewport `ProjectTaskStats` marks with this class (`has` is relative).
      const box = main.locator('.tf-scroll-region', { has: page.getByRole('table', caption) });
      const widths = await box.evaluate((element: unknown) => {
        const { scrollWidth, clientWidth } = element as { scrollWidth: number; clientWidth: number };
        return { scrollWidth, clientWidth };
      });
      expect(widths.scrollWidth, 'the table fits its box here').toBeLessThanOrEqual(widths.clientWidth);
      await expect(box, 'the box is no Tab stop').not.toHaveAttribute('tabindex', '0');
      await expect(box, 'the box is no region').not.toHaveAttribute('role', 'region');
    }
    // The workflow editor shows each status under both its names (D-015 — data, not chrome).
    const koreanNames = (await workflowStatuses(page.request, project.id)).map((status) => status.nameKo);
    for (const tab of ['members', 'workflow', 'settings'] as const) {
      await main.getByRole('tab', { name: t(`project:detail.tabs.${tab}`) }).click();
      await expect(main.getByRole('tab', { name: t(`project:detail.tabs.${tab}`) })).toHaveAttribute('aria-selected', 'true');
      await checkLayout(page, lang, `SCR-08 ${tab} tab`, { allowed: tab === 'workflow' ? koreanNames : [] });
    }
  });

  await test.step('SCR-09 list, SCR-12 milestones, SCR-13 fields', async () => {
    await page.goto(`/projects/${project.id}/list`);
    await expect(main.getByRole('rowheader', { name: title })).toBeVisible();
    await checkLayout(page, lang, 'SCR-09 list');
    await page.goto(`/projects/${project.id}/milestones`);
    await expect(main.getByRole('rowheader', { name: milestone })).toBeVisible();
    await checkLayout(page, lang, 'SCR-12 milestones');
    await page.goto(`/projects/${project.id}/settings/fields`);
    await expect(main.getByRole('rowheader', { name: field })).toBeVisible();
    await checkLayout(page, lang, 'SCR-13 fields');
  });

  await test.step('SCR-14 a task with a comment by someone else', async () => {
    await page.goto(`/tasks/${task.id}`);
    await expect(h1(page, title)).toBeVisible();
    await expect(main.getByRole('article')).toHaveCount(1);
    await checkLayout(page, lang, 'SCR-14 task with a comment');
  });
}

/** One password field read against conditions (i)–(iii) of the sign-in password test (CSS px, 0.1 px). */
interface PasswordFit {
  field: string;
  /** (i) the field box's height. */
  height: number;
  /** (ii) the show/hide button's smaller side. */
  toggle: number;
  /** (ii) how far the button reaches out of the field box on its worst side (0 or less = inside). */
  outside: number;
  /** (iii) how far the typed text (the real input's box minus its end padding) reaches past the button's left edge. */
  textPastToggle: number;
}

/**
 * The password fields named by `labels` on the open screen, measured the way the sign-in test 'NFR-104 the password
 * field …' measures its one field. A screen with two or three password fields has as many show/hide buttons of the same
 * name, so each button is looked up inside its own field's wrapper (the real input's grandparent).
 */
async function passwordFits(page: Page, t: Translate, screen: string, labels: readonly string[]): Promise<PasswordFit[]> {
  const round = (value: number) => Math.round(value * 10) / 10;
  const fits: PasswordFit[] = [];
  for (const label of labels) {
    const password = page.getByRole('textbox', { name: label, exact: true });
    const toggle = password.locator('xpath=../..').getByRole('button', { name: t('auth:passwordToggle'), exact: true });
    const [fieldBox, toggleBox, inputBox, paddingEnd] = await Promise.all([
      password.locator('xpath=..').boundingBox(),
      toggle.boundingBox(),
      password.boundingBox(),
      password.evaluate((input: unknown) => {
        const view = globalThis as unknown as { getComputedStyle: (element: unknown) => { paddingInlineEnd: string } };
        return Number.parseFloat(view.getComputedStyle(input).paddingInlineEnd);
      }),
    ]);
    const field = `${screen}: ${label}`;
    if (!fieldBox || !toggleBox || !inputBox) {
      fits.push({ field, height: 0, toggle: 0, outside: Number.NaN, textPastToggle: Number.NaN });
      continue;
    }
    fits.push({
      field,
      height: round(fieldBox.height),
      toggle: round(Math.min(toggleBox.width, toggleBox.height)),
      outside: round(
        Math.max(
          fieldBox.y - toggleBox.y,
          toggleBox.x + toggleBox.width - (fieldBox.x + fieldBox.width),
          toggleBox.y + toggleBox.height - (fieldBox.y + fieldBox.height),
          fieldBox.x - toggleBox.x,
        ),
      ),
      textPastToggle: round(inputBox.x + inputBox.width - paddingEnd - toggleBox.x),
    });
  }
  return fits;
}

/**
 * P8-FIX-F4 (F6): how far the show/hide button of the password field `label` lies inside the field box's top and bottom
 * edges (px, rounded to 0.1; 0 or less = on or past the edge, NaN = a box not found). The box's 1 px borders are its
 * outer rows, so a button 0.5 px or more inside both edges leaves them visible.
 */
async function toggleInsets(page: Page, t: Translate, label: string): Promise<{ top: number; bottom: number }> {
  const round = (value: number) => Math.round(value * 10) / 10;
  const password = page.getByRole('textbox', { name: label, exact: true });
  const toggle = password.locator('xpath=../..').getByRole('button', { name: t('auth:passwordToggle'), exact: true });
  const [fieldBox, toggleBox] = await Promise.all([password.locator('xpath=..').boundingBox(), toggle.boundingBox()]);
  if (!fieldBox || !toggleBox) return { top: Number.NaN, bottom: Number.NaN };
  return {
    top: round(toggleBox.y - fieldBox.y),
    bottom: round(fieldBox.y + fieldBox.height - (toggleBox.y + toggleBox.height)),
  };
}

/** The fits that miss (i)–(iii) with the sign-in test's 0.5 px tolerance (NaN — a box not found — misses too). */
function passwordMisfits(fits: readonly PasswordFit[]): PasswordFit[] {
  const target = 44;
  const tolerance = 0.5;
  return fits.filter(
    (fit) => !(fit.height >= target - tolerance && fit.toggle >= target - tolerance && fit.outside <= tolerance && fit.textPastToggle <= tolerance),
  );
}

// `byAssigneeScrolls`: whether the "by assignee" table of SCR-08 scrolls sideways in its box at this size (`otherScreens`).
const SIZES = [
  { name: 'tablet', viewport: TABLET, tag: '@NFR-102', byAssigneeScrolls: false },
  { name: 'phone', viewport: PHONE, tag: '@NFR-103', byAssigneeScrolls: true },
] as const;

test.describe('P8-T12 viewports', () => {
  for (const size of SIZES) {
    const label = `${size.viewport.width}×${size.viewport.height}`;
    test.describe(`${size.name} ${label}`, () => {
      test.use({ viewport: size.viewport, hasTouch: true });

      test(
        `${size.name} ${label}: the core functions of NFR-103 work, the page never scrolls sideways, no control breaks`,
        { tag: [size.tag, '@NFR-065'] },
        async ({ page, t, lang, newApi }, testInfo) => {
          // Both sizes run the same core functions and take about half of the 60 s budget or more (testing-strategy 30 s
          // rule) — P8-FIX-F3 runs 2026-11-16 (ko / en, load 4–17): phone 360×740 37.8 / 34.7, 37.9 / 35.6, 34.5 / 33.2 s;
          // tablet 1024×768 34.3 / 30.2, 33.1 / 29.6, 29.0 / 28.0 s (mean 32.1 / 29.3). Headroom for a loaded machine.
          test.slow(true, 'the core functions take more than half of the 60 s budget at normal load (both sizes)');
          await coreFunctions(page, { t, lang, newApi }, testInfo);
        },
      );

      test(
        `${size.name} ${label}: every other screen, same layout checks`,
        { tag: [size.tag, '@NFR-065'] },
        async ({ page, t, lang, newApi }, testInfo) => {
          await otherScreens(page, { t, lang, newApi, byAssigneeScrolls: size.byAssigneeScrolls }, testInfo);
        },
      );
    });
  }

  test.describe('phone 360×740 touch targets', () => {
    test.use({ viewport: PHONE, hasTouch: true });

    test(
      'NFR-104 the primary touch targets of the core functions are at least 44×44 CSS px',
      { tag: ['@NFR-104'] },
      async ({ page, newApi, t, lang, watch }, testInfo) => {
        // The sizes come from the touch-target rule of src/app/global.css (below `sm` or with a coarse pointer — touch
        // emulation matches `pointer: coarse`). The measured list is attached to the report.
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        const account = newAccount('p8v', testInfo, lang === 'ko' ? '터치' : 'Touch');
        const main = page.getByRole('main');

        await page.goto('/login');
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        const sizes = await targetSizes([
          { name: 'SCR-01 sign in', locator: page.getByRole('button', { name: t('auth:login.submit'), exact: true }) },
          { name: 'SCR-01 language', locator: page.getByRole('combobox', { name: t('common:language.label') }) },
        ]);
        await page.goto('/register');
        await expect(h1(page, t('pages:register.title'))).toBeVisible();
        sizes.push(...(await targetSizes([{ name: 'SCR-02 sign up', locator: page.getByRole('button', { name: t('auth:register.submit'), exact: true }) }])));
        await page.goto('/password-reset');
        await expect(h1(page, t('pages:passwordReset.title'))).toBeVisible();
        sizes.push(...(await targetSizes([{ name: 'SCR-03 send link', locator: page.getByRole('button', { name: t('auth:passwordReset.submit'), exact: true }) }])));

        const me = await register(page.request, account, { locale: lang, timeZone });
        await notifyMe(account.email, me.id, newApi, lang, testInfo);
        const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
        const title = named(lang, '터치 대상', 'Touch target', account.suffix);
        const task = await createTask(page.request, personal?.id ?? '', { title, assigneeId: me.id });

        await page.goto('/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        sizes.push(...(await targetSizes(headerTargets(page, t))));
        await page.goto(`/projects/${personal?.id ?? ''}`);
        await expect(h1(page, personal?.name ?? '')).toBeVisible();
        sizes.push(...(await targetSizes([{ name: 'SCR-08 new task', locator: main.getByRole('button', { name: t('task:list.create'), exact: true }) }])));
        await main.getByRole('button', { name: t('task:list.create'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
        sizes.push(...(await targetSizes([{ name: 'SCR-09 create', locator: dialog.getByRole('button', { name: t('task:form.submit'), exact: true }) }])));
        await page.keyboard.press('Escape');
        await expect(dialog).toBeHidden();
        await page.goto(`/projects/${personal?.id ?? ''}/board`);
        sizes.push(...(await targetSizes([{ name: 'SCR-10 status menu', locator: main.getByRole('button', { name: t('task:board.statusMenuFor', { title }) }) }])));
        await page.goto(`/tasks/${task.id}`);
        await expect(h1(page, title)).toBeVisible();
        sizes.push(
          ...(await targetSizes([
            { name: 'SCR-14 save', locator: page.getByRole('button', { name: t('common:actions.save'), exact: true }) },
            { name: 'SCR-15 comment', locator: main.getByRole('button', { name: t('comment:form.submit'), exact: true }) },
            { name: 'SCR-15 upload', locator: main.getByRole('button', { name: t('attachment:upload.button'), exact: true }) },
          ])),
        );
        await page.goto('/notifications');
        await expect(h1(page, t('pages:notifications.title'))).toBeVisible();
        sizes.push(...(await targetSizes([{ name: 'SCR-16 mark as read', locator: main.getByRole('button', { name: startingWith(t('notification:markRead')) }) }])));
        await page.goto('/settings');
        await expect(h1(page, t('pages:settings.title'))).toBeVisible();
        sizes.push(...(await targetSizes([{ name: 'SCR-17 language', locator: main.getByRole('combobox', { name: t('settings:language.label') }) }])));

        await testInfo.attach('touch targets 360×740', { body: JSON.stringify(sizes, null, 2), contentType: 'application/json' });
        const small = tooSmall(sizes);
        testInfo.annotations.push({
          type: 'touch targets',
          description: `${sizes.length} measured, ${small.length} below 44×44: ${small.map((s) => `${s.name} ${s.width}×${s.height}`).join('; ')}`,
        });
        expect(sizes.filter((size) => size.width === 0), 'every primary target was found on its screen').toEqual([]);
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
        expect(small, 'primary touch targets below 44×44 CSS px (NFR-104)').toEqual([]);
      },
    );

    test(
      'NFR-104 the password field is at least 44 px tall and holds its 44×44 show/hide button, the text ending before it',
      { tag: ['@NFR-104'] },
      async ({ page, t, watch }) => {
        // Binds R2 of the cycle-2 review (DEF-20261113-01): the touch-target rule of src/app/global.css grows the password
        // field's box — a `div`, the parent of the real input that fills it — like a text field, and widens its right
        // section to the 44 × 44 show/hide button, so the button lies inside the field and the typed text (the real
        // input's box minus its end padding) ends before the button. Every password field is a PasswordField (Mantine
        // PasswordInput) under the same rule; the sign-in screen stands for all of them. Tolerance 0.5 px.
        const target = 44;
        const tolerance = 0.5;
        await page.goto('/login');
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        const password = page.getByRole('textbox', { name: t('auth:fields.password'), exact: true });
        const field = password.locator('xpath=..');
        const toggle = page.getByRole('button', { name: t('auth:passwordToggle'), exact: true });
        await expect(password).toHaveAttribute('type', 'password');
        await expect(toggle).toHaveAttribute('aria-pressed', 'false');

        await expect
          .poll(async () => (await field.boundingBox())?.height ?? 0, { message: 'the password field is at least 44 px tall' })
          .toBeGreaterThanOrEqual(target - tolerance);
        await expect
          .poll(async () => {
            const box = await toggle.boundingBox();
            return box ? Math.min(box.width, box.height) : 0;
          }, { message: 'the show/hide button is at least 44×44 (its smaller side)' })
          .toBeGreaterThanOrEqual(target - tolerance);
        await expect
          .poll(async () => {
            const [fieldBox, toggleBox] = await Promise.all([field.boundingBox(), toggle.boundingBox()]);
            if (!fieldBox || !toggleBox) return Number.NaN;
            return Math.max(
              fieldBox.y - toggleBox.y,
              toggleBox.x + toggleBox.width - (fieldBox.x + fieldBox.width),
              toggleBox.y + toggleBox.height - (fieldBox.y + fieldBox.height),
              fieldBox.x - toggleBox.x,
            );
          }, { message: 'how far the show/hide button reaches out of the password field box (px; 0 or less = inside)' })
          .toBeLessThanOrEqual(tolerance);
        await expect
          .poll(async () => {
            const [inputBox, toggleBox, paddingEnd] = await Promise.all([
              password.boundingBox(),
              toggle.boundingBox(),
              password.evaluate((input: unknown) => {
                const view = globalThis as unknown as { getComputedStyle: (element: unknown) => { paddingInlineEnd: string } };
                return Number.parseFloat(view.getComputedStyle(input).paddingInlineEnd);
              }),
            ]);
            return inputBox && toggleBox ? inputBox.x + inputBox.width - paddingEnd - toggleBox.x : Number.NaN;
          }, { message: 'how far the typed text reaches past the left edge of the show/hide button (px; 0 or less = before it)' })
          .toBeLessThanOrEqual(tolerance);

        await toggle.tap();
        await expect(password, 'a tap shows the password').toHaveAttribute('type', 'text');
        await expect(toggle).toHaveAttribute('aria-pressed', 'true');
        await toggle.tap();
        await expect(password, 'a second tap hides it again').toHaveAttribute('type', 'password');
        await expect(toggle).toHaveAttribute('aria-pressed', 'false');
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
      },
    );

    test(
      'NFR-104 the password fields of sign-up, the password-reset confirmation and the password change are at least 44 px tall and hold their 44×44 show/hide buttons, the text ending before them',
      { tag: ['@NFR-104'] },
      async ({ page, newApi, t, lang, watch }, testInfo) => {
        // P8-FIX-F4 (F7): conditions (i)–(iii) of the sign-in test above on the other seven password fields — sign-up
        // (2), the reset confirmation opened from the reset mail (2) and the password change in the settings (3).
        // The sign-in test stays as it is. The passwords are the fixed test strings of support/api.ts.
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        const fits: PasswordFit[] = [];
        const measure = async (screen: string, labels: readonly string[]) => {
          for (const label of labels) {
            await expect(page.getByRole('textbox', { name: label, exact: true }), `${screen}: ${label}`).toHaveAttribute('type', 'password');
          }
          await expect
            .poll(async () => passwordMisfits(await passwordFits(page, t, screen, labels)), {
              message: `${screen}: password fields missing (i) 44 px tall, (ii) a 44×44 show/hide button inside the field, (iii) the text ending before it`,
            })
            .toEqual([]);
          fits.push(...(await passwordFits(page, t, screen, labels)));
        };

        await test.step('SCR-02 sign-up: password, password confirmation', async () => {
          await page.goto('/register');
          await expect(h1(page, t('pages:register.title'))).toBeVisible();
          await measure('SCR-02 sign-up', [t('auth:fields.password'), t('auth:fields.passwordConfirm')]);

          // P8-FIX-F4 (F6): the show/hide button lies inside the field's top and bottom borders — at least 0.5 px from
          // the box's edges — at rest and while pressed: the 46 px box (44 + 2 × 1 px border) and "no press shift" of the
          // touch rule in src/app/global.css. In a 44 px box, or with Mantine's 1 px press shift, the pressed button's
          // background hid the bottom border. One field stands for all (one rule for every password field).
          const label = t('auth:fields.password');
          const toggle = page
            .getByRole('textbox', { name: label, exact: true })
            .locator('xpath=../..')
            .getByRole('button', { name: t('auth:passwordToggle'), exact: true });
          const inside = (insets: { top: number; bottom: number }) => Math.min(insets.top, insets.bottom);
          await expect
            .poll(async () => inside(await toggleInsets(page, t, label)), {
              message: 'SCR-02 sign-up: how far the show/hide button at rest lies inside the field box (px, the smaller of top and bottom)',
            })
            .toBeGreaterThanOrEqual(0.5);
          const rest = await toggleInsets(page, t, label);
          const box = await toggle.boundingBox();
          expect(box, 'SCR-02 sign-up: the show/hide button has a box').not.toBeNull();
          await page.mouse.move((box?.x ?? 0) + (box?.width ?? 0) / 2, (box?.y ?? 0) + (box?.height ?? 0) / 2);
          await page.mouse.down();
          // Mantine moves a pressed control in a transition: read once the press styles have settled.
          await expect
            .poll(
              () =>
                toggle.evaluate((element: unknown) => {
                  const button = element as { matches: (selector: string) => boolean; getAnimations: () => unknown[] };
                  return button.matches(':active') && button.getAnimations().length === 0;
                }),
              { message: 'SCR-02 sign-up: the show/hide button is pressed (mouse button held) and its press styles settled' },
            )
            .toBe(true);
          const pressed = await toggleInsets(page, t, label);
          await page.mouse.up();
          await testInfo.attach('show/hide button insets 360×740', {
            body: JSON.stringify({ field: `SCR-02 sign-up: ${label}`, rest, pressed }, null, 2),
            contentType: 'application/json',
          });
          expect(inside(pressed), 'SCR-02 sign-up: how far the pressed show/hide button lies inside the field box (px, the smaller of top and bottom)').toBeGreaterThanOrEqual(0.5);
          await expect(toggle, 'SCR-02 sign-up: the press released over the button shows the password').toHaveAttribute('aria-pressed', 'true');
        });

        await test.step('SCR-03 reset confirmation from the reset mail: new password, its confirmation', async () => {
          // A signed-out page: the account is registered through its own request context.
          const resetAccount = newAccount('p8v', testInfo, lang === 'ko' ? '재설정' : 'Reset');
          await register(await newApi(), resetAccount, { locale: lang, timeZone });
          await page.goto('/password-reset');
          await expect(h1(page, t('pages:passwordReset.title'))).toBeVisible();
          await page.getByRole('textbox', { name: t('auth:fields.email'), exact: true }).fill(resetAccount.email);
          await page.getByRole('button', { name: t('auth:passwordReset.submit'), exact: true }).click();
          await expect(page.getByRole('status').filter({ hasText: t('auth:passwordReset.sent') })).toBeVisible();
          await expect
            .poll(async () => (await mailTo(resetAccount.email)).length, { message: 'reset mail in Mailpit', timeout: 15_000 })
            .toBe(1);
          const [summary] = await mailTo(resetAccount.email);
          const link = /\S*\/password-reset\/confirm\S*/.exec((await readMail(summary?.ID ?? '')).Text)?.[0] ?? '';
          // The link holds a live token: only its redacted form may reach an assertion message, and the page follows it
          // from inside (the screen then drops the token from the address). The link is an `evaluate` argument, so a kept
          // failure trace (`retain-on-failure`) holds the live link until the token is spent — it is spent whatever the
          // outcome (P8-FIX-F4 review R3): by the screen's form on the passing path, otherwise from the Node side in the
          // finally, also when the link's redaction format fails (it is checked inside the try — P8-FIX-F5, review R1).
          // Limit: a test-level timeout may stop the finally before the Node-side spend runs (Playwright then tears the
          // fixtures down, `newApi` among them) — the finally's annotations say whether the spend ran, failed or did not
          // finish.
          const nextPassword = `${resetAccount.password}-new`;
          let spentByScreen = false;
          try {
            expect(redactToken(link), 'the reset link of the mail').toMatch(/\/password-reset\/confirm#token=<token>$/);
            await page.evaluate((href) => {
              (globalThis as unknown as { location: { assign: (url: string) => void } }).location.assign(href);
            }, link);
            const newPassword = page.getByRole('textbox', { name: t('auth:fields.newPassword'), exact: true });
            await expect(newPassword).toBeVisible();
            await measure('SCR-03 reset confirmation', [t('auth:fields.newPassword'), t('auth:fields.newPasswordConfirm')]);
            // Spend the token through the screen: a new fixed test password.
            await newPassword.fill(nextPassword);
            await page.getByRole('textbox', { name: t('auth:fields.newPasswordConfirm'), exact: true }).fill(nextPassword);
            await page.getByRole('button', { name: t('auth:passwordResetConfirm.submit'), exact: true }).click();
            await expect(h1(page, t('pages:login.title'))).toBeVisible();
            spentByScreen = true;
          } finally {
            if (!spentByScreen) {
              // The step failed after the mail came (the link's redaction format, the follow, the measurement or the
              // submit — the page may be gone): spend the token through the reset-confirm API with the same fixed
              // password. The test's own failure stays the reported one. The annotations hold a status only, never the
              // token or the link. A test-level timeout may stop this finally before the Node-side spend runs or answers:
              // the first annotation is pushed before the spend, so a report without the second one shows that the spend
              // did not finish. The second one is the HTTP status (204, or 400 once the screen had spent it), "not run"
              // when the mail held no link with a token, or "failed" when the request threw.
              testInfo.annotations.push({
                type: 'SCR-03 reset token: Node-side spend started',
                description: 'a test-level timeout may stop it before it runs — no "spent from the Node side" annotation = not finished',
              });
              let token = '';
              try {
                token = new URLSearchParams(new URL(link).hash.slice(1)).get('token') ?? '';
              } catch {
                // Not a URL (no link in the mail): nothing to spend.
              }
              let outcome: string;
              if (token === '') {
                outcome = 'not run — the mail held no reset link with a token';
              } else {
                try {
                  outcome = String(await confirmPasswordReset(await newApi(), token, nextPassword));
                } catch {
                  outcome = 'failed — the reset-confirm request failed';
                }
              }
              testInfo.annotations.push({ type: 'SCR-03 reset token spent from the Node side', description: outcome });
            }
          }
        });

        await test.step('SCR-17 password change in the settings: current, new, confirmation', async () => {
          const account = newAccount('p8v', testInfo, lang === 'ko' ? '비밀번호 변경' : 'Password change');
          await register(page.request, account, { locale: lang, timeZone });
          await page.goto('/settings');
          await expect(h1(page, t('pages:settings.title'))).toBeVisible();
          await measure('SCR-17 password change', [t('settings:password.current'), t('settings:password.new'), t('settings:password.confirm')]);
        });

        await testInfo.attach('password fields 360×740', { body: JSON.stringify(fits, null, 2), contentType: 'application/json' });
        expect(fits.map((fit) => fit.field), 'seven password fields measured').toHaveLength(7);
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
      },
    );

    test(
      'NFR-104 the secondary touch targets reach 44 px: a menu item, a dialog close button, the pagination controls, a multi-select box',
      { tag: ['@NFR-104'] },
      async ({ page, t, lang, watch }, testInfo) => {
        // P8-FIX-F4 (F3): the touch-target rule of src/app/global.css also covers the secondary targets — menu items
        // (min-height), the close buttons of dialogs (44 × 44), pagination controls (44 × 44) and multi-select / pills
        // boxes (min-height). One example of each kind on a screen where it occurs. Textareas and the pills' remove
        // buttons are measured only (the comment above the rule says why) and not asserted here.
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        const account = newAccount('p8v', testInfo, lang === 'ko' ? '보조 대상' : 'Secondary');
        const main = page.getByRole('main');
        const me = await register(page.request, account, { locale: lang, timeZone });
        const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
        const projectId = personal?.id ?? '';
        // One more task than a list page holds (TASKS_PAGE_SIZE 20), so the list shows its pagination.
        for (let i = 1; i <= 21; i += 1) {
          await createTask(page.request, projectId, { title: named(lang, '쪽 채움', 'Page filler', `${account.suffix}-${i}`) });
        }

        await page.goto('/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        await page.getByRole('banner').getByRole('button', { name: t('common:header.userMenu'), exact: true }).click();
        const menu = page.getByRole('menu');
        await expect(menu).toBeVisible();
        const sizes = await targetSizes([{ name: 'menu item (user menu: settings)', locator: menu.getByRole('menuitem', { name: t('common:header.accountSettings') }) }]);
        await page.keyboard.press('Escape');
        await expect(menu).toBeHidden();

        await page.goto(`/projects/${projectId}`);
        await expect(h1(page, personal?.name ?? '')).toBeVisible();
        await main.getByRole('button', { name: t('task:list.create'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
        await expect(dialog).toBeVisible();
        sizes.push(...(await targetSizes([{ name: 'close button (new task dialog)', locator: dialog.getByRole('button', { name: t('common:actions.close'), exact: true }) }])));
        await page.keyboard.press('Escape');
        await expect(dialog).toBeHidden();

        // Pages are the flat table's (`mode=flat` — the tree, the default, has none: D-132).
        await page.goto(`/projects/${projectId}/list?mode=flat`);
        const pages = main.getByRole('navigation', { name: t('task:list.pagination') });
        await expect(pages).toBeVisible();
        const controls = pages.getByRole('button');
        await expect(controls, 'previous, page 1, page 2, next').toHaveCount(4);
        for (let i = 0; i < 4; i += 1) {
          sizes.push(...(await targetSizes([{ name: `pagination control ${i + 1} of 4`, locator: controls.nth(i) }])));
        }
        // The box is the `div` around the pills and the typed text (the combobox is the text input inside it).
        const priority = main.getByRole('combobox', { name: t('task:filters.priority') });
        sizes.push(
          ...(await targetSizes([
            {
              name: 'multi-select box (list filter: priority)',
              locator: priority.locator('xpath=ancestor::div[contains(concat(" ", @class, " "), " mantine-MultiSelect-input ")][1]'),
            },
          ])),
        );

        await testInfo.attach('secondary touch targets 360×740', { body: JSON.stringify(sizes, null, 2), contentType: 'application/json' });
        expect(sizes.filter((size) => size.width === 0), 'every secondary target was found on its screen').toEqual([]);
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
        expect(tooSmall(sizes), 'secondary touch targets below 44×44 CSS px (NFR-104, F3)').toEqual([]);
      },
    );
  });

  // D-121 (the user's choice Q1 = B): the theme button joins the header at every width; below 576 px the signed-in
  // header leaves the language to the settings page, so the header still fits 320 CSS px (WCAG 1.4.10, NFR-104).
  test.describe('narrow phones: the headers at 320×568, 360×740 and 576 px', () => {
    test.use({ viewport: { width: 320, height: 568 }, hasTouch: true });

    test(
      'NFR-104 the auth and signed-in headers fit without sideways scrolling, every control whole and at least 44×44',
      { tag: ['@NFR-104', '@NFR-103'] },
      async ({ page, t, lang, watch }, testInfo) => {
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        const banner = page.getByRole('banner');
        const headerLanguage = banner.getByRole('combobox', { name: t('common:language.label') });
        const theme = { name: 'theme', locator: page.getByRole('button', { name: t('common:colorScheme.label'), exact: true }) };
        const sizes: { name: string; width: number; height: number }[] = [];
        const expectWhole = async (targets: readonly { name: string; locator: Locator }[], where: string) => {
          for (const { name, locator } of targets) {
            await expect.soft(locator, `${where}: ${name} inside the window`).toBeInViewport({ ratio: 1 });
          }
          const measured = (await targetSizes(targets)).map((size) => ({ ...size, name: `${where} ${size.name}` }));
          sizes.push(...measured);
          expect.soft(measured.filter((size) => size.width === 0), `${where}: every header control found`).toEqual([]);
        };

        for (const width of [320, 360]) {
          await page.setViewportSize(width === 320 ? { width: 320, height: 568 } : PHONE);
          await page.goto('/login');
          await expect(h1(page, t('pages:login.title'))).toBeVisible();
          await checkLayout(page, lang, 'SCR-01 sign-in header');
          await expect.soft(page.getByRole('link', { name: t('common:appName'), exact: true })).toBeInViewport({ ratio: 1 });
          await expectWhole(
            [{ name: 'language', locator: page.getByRole('combobox', { name: t('common:language.label') }) }, theme],
            `auth ${width}`,
          );
        }

        const account = newAccount('p8v', testInfo, lang === 'ko' ? '좁은' : 'Narrow');
        await register(page.request, account, { locale: lang, timeZone });
        for (const width of [320, 360]) {
          await page.setViewportSize(width === 320 ? { width: 320, height: 568 } : PHONE);
          await page.goto('/');
          await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
          await checkLayout(page, lang, 'SCR-04 dashboard header');
          await expect(headerLanguage, `${width} px: the header has no language select (Q1 = B)`).toHaveCount(0);
          await expectWhole(headerTargets(page, t), `signed in ${width}`);
        }

        await page.setViewportSize({ width: HEADER_LANGUAGE_MIN_WIDTH, height: 740 });
        await expect(headerLanguage, '576 px: the language select is back in the header').toBeVisible();
        await checkLayout(page, lang, 'SCR-04 dashboard header');
        await expectWhole(headerTargets(page, t), `signed in ${HEADER_LANGUAGE_MIN_WIDTH}`);

        await page.setViewportSize({ width: 320, height: 568 });
        await page.goto('/settings');
        await expect(h1(page, t('pages:settings.title'))).toBeVisible();
        await expect(page.getByRole('main').getByRole('combobox', { name: t('settings:language.label') })).toBeVisible();

        await testInfo.attach('header targets 320 / 360 / 576', { body: JSON.stringify(sizes, null, 2), contentType: 'application/json' });
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
        expect(tooSmall(sizes), 'header controls below 44×44 CSS px (NFR-104)').toEqual([]);
      },
    );
  });

  test.describe('phone 360×740 gantt tap', () => {
    test.use({ viewport: PHONE, hasTouch: true });

    test(
      'NFR-103 a tap on a gantt bar opens its date dialog (dates by dialog on a phone)',
      { tag: ['@NFR-103', '@SCR-11'] },
      async ({ page, t, lang, watch }, testInfo) => {
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        const account = newAccount('p8v', testInfo, lang === 'ko' ? '간트' : 'Gantt');
        const me = await register(page.request, account, { locale: lang, timeZone });
        const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
        const { today } = await dashboardOverview(page.request);
        const title = named(lang, '일정 탭', 'Schedule tap', account.suffix);
        await createTask(page.request, personal?.id ?? '', { title, startDate: addDays(today, 1), dueDate: addDays(today, 3) });
        await page.goto(`/projects/${personal?.id ?? ''}/timeline`);
        const bar = page.getByRole('main').getByRole('grid').getByRole('button', { name: startingWith(`${title}, `) });
        await expect(bar).toBeVisible();
        // Diagnosis only: count the dialogs that appear while the tap runs, even if they are gone again at once.
        await page.evaluate(`(() => {
          window.__p8Dialogs = 0;
          new MutationObserver((records) => {
            for (const record of records) for (const node of record.addedNodes)
              if (node.nodeType === 1 && (node.matches('[role="dialog"]') || node.querySelector('[role="dialog"]'))) window.__p8Dialogs += 1;
          }).observe(document.body, { childList: true, subtree: true });
        })()`);
        await bar.tap();
        const dialog = page.getByRole('dialog', { name: t('timeline:dialog.title', { title }) });
        await expect(dialog).toBeVisible().catch(() => undefined);
        testInfo.annotations.push({ type: 'dialogs during the tap', description: String(await page.evaluate('window.__p8Dialogs')) });
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
        await expect(dialog, 'the date dialog is open after the tap').toBeVisible();
      },
    );
  });

  test.describe('tablet 1024×768 navigation', () => {
    test.use({ viewport: TABLET, hasTouch: true });

    test(
      'NFR-102 at 1024 px the side navigation is folded behind the menu button',
      { tag: ['@NFR-102'] },
      async ({ page, t, lang, watch }, testInfo) => {
        // The shell folds the navigation below 1280 px (`NAV_FOLD_WIDTH`, src/app/layouts/AppLayout.tsx).
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        await register(page.request, newAccount('p8v', testInfo, lang === 'ko' ? '태블릿' : 'Tablet'), { locale: lang, timeZone });
        await page.goto('/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        const nav = page.getByRole('navigation', { name: t('nav:label') });
        const burger = page.getByRole('banner').getByRole('button', { name: t('nav:open'), exact: true });
        await expect(nav, 'the side navigation is there').toBeAttached();
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
        await expect(burger, 'the menu button is offered').toBeVisible();
        await expect(nav, 'the navigation is folded away').not.toBeInViewport();
        await burger.click();
        await expect(nav).toBeInViewport();
      },
    );

    test(
      'NFR-102 a menu opened at 1024 px does not survive 1280 px: the column beside the content there, folded again at 1024 px',
      { tag: ['@NFR-102'] },
      async ({ page, t, lang, watch }, testInfo) => {
        // Binds DEF-20261113-02 at the 1280 px boundary (R1 of the cycle-2 review): from 1280 px up — exactly 1280 px
        // too — the navigation is the 260 px column beside the content, with no menu button and not inert, whatever the
        // menu's state was before; the opened state does not survive it, so back at 1024 px the navigation is folded.
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        await register(page.request, newAccount('p8v', testInfo, lang === 'ko' ? '태블릿' : 'Tablet'), { locale: lang, timeZone });
        await page.goto('/');
        const heading = h1(page, t('pages:dashboard.title'));
        await expect(heading).toBeVisible();
        const banner = page.getByRole('banner');
        const nav = page.getByRole('navigation', { name: t('nav:label') });
        const openButton = banner.getByRole('button', { name: t('nav:open'), exact: true });
        const closeButton = banner.getByRole('button', { name: t('nav:close'), exact: true });
        await openButton.click();
        await expect(closeButton).toHaveAttribute('aria-expanded', 'true');
        await expect(nav, 'the opened navigation is on screen at 1024 px').toBeInViewport();

        await page.setViewportSize({ width: 1280, height: 800 });
        await expect(openButton, 'no menu button at 1280 px').toHaveCount(0);
        await expect(closeButton, 'no menu button at 1280 px').toHaveCount(0);
        await expect(nav, 'the navigation is not inert at 1280 px').not.toHaveAttribute('inert');
        await expect
          .poll(async () => {
            const box = await nav.boundingBox();
            return box && { x: box.x, width: box.width };
          }, { message: 'at 1280 px the navigation is the 260 px column at the left edge' })
          .toEqual({ x: 0, width: 260 });
        await expect
          .poll(async () => {
            const [navBox, headingBox] = await Promise.all([nav.boundingBox(), heading.boundingBox()]);
            return navBox && headingBox ? headingBox.x - (navBox.x + navBox.width) : Number.NaN;
          }, { message: 'the page heading starts at or right of the navigation (the page is not covered)' })
          .toBeGreaterThanOrEqual(0);

        await page.setViewportSize(TABLET);
        await expect(openButton, 'back at 1024 px the menu button offers "open"').toBeVisible();
        await expect(openButton).toHaveAttribute('aria-expanded', 'false');
        await expect(nav, 'back at 1024 px the navigation is folded away').not.toBeInViewport();
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
      },
    );

    test(
      'NFR-102 Escape folds the opened navigation onto the menu button; across 1280 px the focus moves between the menu button and the navigation',
      { tag: ['@NFR-102'] },
      async ({ page, t, lang, watch }, testInfo) => {
        // F1 of P8-FIX-F4 (R2 of the F2 cycle-3 review): from 1280 px up the menu button is not rendered, and below it a
        // folded navigation is inert, so a focus on either would fall to body at the threshold; below 1280 px the
        // opened navigation is a layer that Escape closes.
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        await register(page.request, newAccount('p8v', testInfo, lang === 'ko' ? '태블릿' : 'Tablet'), { locale: lang, timeZone });
        await page.goto('/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        const banner = page.getByRole('banner');
        const nav = page.getByRole('navigation', { name: t('nav:label') });
        const openButton = banner.getByRole('button', { name: t('nav:open'), exact: true });
        const closeButton = banner.getByRole('button', { name: t('nav:close'), exact: true });
        const currentLink = nav.getByRole('link', { name: t('nav:items.dashboard'), exact: true });

        await openButton.click();
        await expect(closeButton).toHaveAttribute('aria-expanded', 'true');
        await expect(nav, 'the opened navigation is on screen at 1024 px').toBeInViewport();
        await nav.getByRole('link', { name: t('nav:items.myTasks'), exact: true }).focus();
        await page.keyboard.press('Escape');
        await expect(openButton, 'Escape folds the opened navigation').toHaveAttribute('aria-expanded', 'false');
        await expect(nav, 'the navigation is folded away').not.toBeInViewport();
        await expect(openButton, 'after Escape the focus is on the menu button').toBeFocused();

        await page.setViewportSize({ width: 1280, height: 800 });
        await expect(openButton, 'no menu button at 1280 px').toHaveCount(0);
        await expect(currentLink).toHaveAttribute('aria-current', 'page');
        await expect(currentLink, 'at 1280 px the focus is on the link of the current page, not on body').toBeFocused();

        await page.setViewportSize(TABLET);
        await expect(nav, 'back at 1024 px the navigation is folded away').not.toBeInViewport();
        await expect(openButton, 'back at 1024 px the focus is on the menu button, not on body').toBeFocused();
        expect(watch.report(), 'automatic E2E checks').toEqual([]);
      },
    );
  });

  test.describe('200% zoom', () => {
    test.use({ viewport: ZOOM_200.viewport, deviceScaleFactor: ZOOM_200.deviceScaleFactor });

    test(
      '200% zoom (640×360 CSS px at 2×): sign in, dashboard, a new task, its status by menu, a comment — same layout checks',
      { tag: ['@NFR-081', '@NFR-065'] },
      async ({ page, newApi, t, lang }, testInfo) => {
        const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
        const account = newAccount('p8v', testInfo, lang === 'ko' ? '확대' : 'Zoom');
        await register(await newApi(), account, { locale: lang, timeZone });
        const main = page.getByRole('main');
        expect(await page.evaluate('[window.innerWidth, window.devicePixelRatio]')).toEqual([640, 2]);

        await page.goto('/login');
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        await checkLayout(page, lang, 'SCR-01 sign-in at 200%');
        await page.getByRole('textbox', { name: t('auth:fields.email'), exact: true }).fill(account.email);
        await page.getByRole('textbox', { name: t('auth:fields.password'), exact: true }).fill(account.password);
        await page.getByRole('button', { name: t('auth:login.submit'), exact: true }).click();
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        await checkLayout(page, lang, 'SCR-04 dashboard at 200%');

        const me = await currentUser(page.request);
        const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
        const projectId = personal?.id ?? '';
        const title = named(lang, '확대 점검', 'Zoom check', account.suffix);
        await page.goto(`/projects/${projectId}`);
        await expect(h1(page, personal?.name ?? '')).toBeVisible();
        await main.getByRole('button', { name: t('task:list.create'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
        await dialog.getByRole('textbox', { name: t('task:form.title'), exact: true }).fill(title);
        await checkLayout(page, lang, 'SCR-09 new task dialog at 200%');
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${projectId}/tasks`, () =>
          dialog.getByRole('button', { name: t('task:form.submit'), exact: true }).click(),
        );
        expect(created.status()).toBe(201);
        const task = (await created.json()) as Task;

        const [, doing] = await workflowStatuses(page.request, projectId);
        await page.goto(`/projects/${projectId}/board`);
        await main.getByRole('button', { name: t('task:board.statusMenuFor', { title }) }).click();
        await checkLayout(page, lang, 'SCR-10 board status menu at 200%');
        const moved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${task.id}/status`, () =>
          page.getByRole('menu').getByRole('menuitemradio', { name: statusNameIn(lang, doing), exact: true }).click(),
        );
        expect(moved.status()).toBe(200);

        await page.goto(`/tasks/${task.id}`);
        await expect(h1(page, title)).toBeVisible();
        const comments = main.getByRole('region', { name: t('comment:sectionTitle'), exact: true });
        await comments.getByRole('textbox', { name: t('comment:form.newLabel'), exact: true }).fill(
          lang === 'ko' ? '확대해서 남긴 댓글' : 'A comment at 200%',
        );
        const posted = await apiResponseTo(page, 'POST', `/api/v1/tasks/${task.id}/comments`, () =>
          comments.getByRole('button', { name: t('comment:form.submit'), exact: true }).click(),
        );
        expect(posted.status()).toBe(201);
        await checkLayout(page, lang, 'SCR-14 task with a comment at 200%');
      },
    );
  });
});
