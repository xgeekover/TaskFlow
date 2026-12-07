/**
 * Phase 8 screen sweep (testing-strategy §11 "Phase 8 점검", §13.9 — P8-T12): every one of the 17 screens (requirements
 * §7.2 SCR-01~17) in the state each can show — with data, loading, empty, a server error, no permission (a role that
 * may not act, or 403) and an unknown id (404) — in Korean (`ko` project) and in English (`en` project). On every state:
 * axe serious/critical 0 and no raw keys (`checkScreen`, D-045 P-11) and, in English, no Hangul anywhere in the chrome —
 * dialogs, alerts, toasts, empty-state texts and accessible names included (§10 I-8, NFR-064; support/screens.ts). The
 * screen names carry the checklist rows of §11 (`SCR-nn <state>`).
 *
 * How the states are made: data and roles through the API (accounts of their own — DI-9); a server error by answering
 * the screen's main query with the contract's 500 problem (`failWithServerError` — never a backend change; the
 * automatic checks still fail on any 500 of the API itself); loading by holding that query until the state was checked
 * (`holdRequests` — no timing); an unknown id with a random UUID. In English every name the test writes is ASCII, and
 * the accounts sign up in English, so the default project is named in English too (D-043).
 */
import { randomUUID } from 'node:crypto';

import type { APIRequestContext, Locator, Page, Route, TestInfo } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  archiveTask,
  createComment,
  createCustomField,
  createMilestone,
  createProject,
  createTask,
  createTeamWorkspace,
  dashboardOverview,
  newAccount,
  type Project,
  register,
  type TestAccount,
  workflowStatuses,
  workspaceProjects,
} from './support/api';
import { expect, test, type Translate } from './support/fixtures';
import type { Language } from './support/i18n';
import { checkState, failWithServerError, holdRequests, STUB_TRACE_ID } from './support/screens';
import { addDays, startingWith } from './support/ui';

const h1 = (page: Page, name: string | RegExp) => page.getByRole('heading', { level: 1, name });

/** A data name in the test's language — ASCII in English, so the Hangul scan sees only the chrome. */
function named(lang: Language, ko: string, en: string, account: TestAccount): string {
  return `${lang === 'ko' ? ko : en} ${account.suffix}`;
}

/**
 * The general error of a failed load (requirements §7.1, FR-326): the current language's message for
 * `INTERNAL_ERROR`, the trace id and a retry. The query is asked three times (two retries with backoff — the
 * query client's `shouldRetryQuery`) before the screen gives up, so this waits longer than the default.
 */
async function expectServerError(scope: Locator, t: Translate): Promise<Locator> {
  const alert = scope.getByRole('alert').filter({ hasText: t('apiErrors:code.INTERNAL_ERROR') }).first();
  await expect(alert).toBeVisible({ timeout: 20_000 });
  await expect(alert).toContainText(t('apiErrors:traceId', { traceId: STUB_TRACE_ID }));
  await expect(alert.getByRole('button', { name: t('common:actions.retry'), exact: true })).toBeVisible();
  return alert;
}

/**
 * The loading state: a live status that says "loading" (skeletons and loaders are hidden from assistive tech) in the
 * main content — the screen's own, not a loader of the header or the navigation (the workspace switcher has one).
 */
async function expectLoading(page: Page, t: Translate): Promise<void> {
  await expect(page.getByRole('main').getByRole('status').filter({ hasText: t('common:loading') }).first()).toBeAttached();
}

/** The "not found or no access" panel inside the app shell (FR-347, D-010). */
async function expectInaccessible(page: Page, t: Translate): Promise<void> {
  await expect(h1(page, t('common:inaccessible.title'))).toBeVisible();
  await expect(page.getByRole('main')).toContainText(t('common:inaccessible.description'));
  await expect(page.getByRole('main').getByRole('link', { name: t('common:actions.goHome') })).toBeVisible();
}

/**
 * The screen's main query fails with a 500, then works again after "Try again" (the retry is real, not decoration).
 * `ready` is what the screen shows once the query succeeded.
 */
async function serverErrorState(
  page: Page,
  t: Translate,
  lang: Language,
  { screen, address, method = 'GET', path, ready, allowed = [] }: {
    screen: string;
    address: string;
    method?: string;
    path: RegExp;
    ready: Locator;
    allowed?: readonly string[];
  },
): Promise<void> {
  const stop = await failWithServerError(page, method, path);
  await page.goto(address);
  const alert = await expectServerError(page.locator('body'), t);
  await checkState(page, lang, `${screen} server error`, { allowed });
  await stop();
  await alert.getByRole('button', { name: t('common:actions.retry'), exact: true }).click();
  await expect(ready).toBeVisible();
}

/**
 * The screen while its main query is still on its way: the query is being held, the screen shows its loading status
 * and not yet what it shows once the query succeeded (`ready`) — the loading state belongs to that query.
 */
async function loadingState(
  page: Page,
  t: Translate,
  lang: Language,
  { screen, address, path, ready }: { screen: string; address: string; path: RegExp; ready: Locator },
): Promise<void> {
  const hold = await holdRequests(page, 'GET', path);
  await page.goto(address);
  await expect.poll(() => hold.held(), { message: `the main query of "${screen}" is held` }).toBeGreaterThan(0);
  await expectLoading(page, t);
  await checkState(page, lang, `${screen} loading`);
  expect(hold.held(), `the main query of "${screen}" is still held`).toBeGreaterThan(0);
  await expect(ready, `"${screen}" shows no data while its main query is held`).toHaveCount(0);
  await hold.release();
  await expect(ready).toBeVisible();
}

/** Any id of one segment after a known prefix — the 404s and 500s this file provokes on purpose. */
const ID = '[^/]+';

interface SeededProjects {
  full: Project;
  empty: Project;
  title: string;
  field: string;
  milestone: string;
}

/**
 * A manager's team workspace with two projects: one with a scheduled task of mine, an undated task, a custom field and
 * a milestone; one with nothing in it.
 */
async function seedProjects(page: Page, lang: Language, testInfo: TestInfo): Promise<SeededProjects> {
  const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
  const account = newAccount('p8', testInfo, lang === 'ko' ? '관리' : 'Manager');
  const me = await register(page.request, account, { locale: lang, timeZone });
  const workspace = await createTeamWorkspace(page.request, named(lang, '제품 팀', 'Product team', account));
  const full = await createProject(page.request, { workspaceId: workspace.id, name: named(lang, '앱 출시', 'App launch', account) });
  const empty = await createProject(page.request, { workspaceId: workspace.id, name: named(lang, '빈 기획', 'Empty plan', account) });
  const { today } = await dashboardOverview(page.request);
  const title = named(lang, '출시 공지 작성', 'Write the launch notice', account);
  await createTask(page.request, full.id, { title, assigneeId: me.id, priority: 'HIGH', startDate: addDays(today, 7), dueDate: addDays(today, 10) });
  await createTask(page.request, full.id, { title: named(lang, '일정 없는 업무', 'Undated task', account) });
  const field = named(lang, '고객 메모', 'Customer note', account);
  await createCustomField(page.request, full.id, { fieldKey: 'customer_note', name: field, fieldType: 'TEXT' });
  const milestone = named(lang, '정식 출시', 'General availability', account);
  await createMilestone(page.request, full.id, { name: milestone, dueDate: addDays(today, 30) });
  return { full, empty, title, field, milestone };
}

/** SCR-09~13: the project views, each with its main query (the one the stubs answer) and its empty-state title. */
const PROJECT_VIEWS = [
  {
    scr: 'SCR-09',
    view: 'list',
    titleKey: 'pages:projectTaskList.title',
    // The list opens as the WBS tree (D-132, WBS-09): its main query is `getTaskTree`.
    query: 'task-tree',
    data: (main: Locator, seed: SeededProjects) => main.getByRole('rowheader', { name: seed.title }),
    empty: 'task:list.emptyTitle',
  },
  {
    scr: 'SCR-10',
    view: 'board',
    titleKey: 'pages:projectBoard.title',
    query: 'board',
    data: (main: Locator, seed: SeededProjects) => main.getByRole('link', { name: seed.title }),
    empty: 'task:board.emptyColumn',
  },
  {
    scr: 'SCR-11',
    view: 'timeline',
    titleKey: 'pages:projectTimeline.title',
    query: 'timeline',
    data: (main: Locator) => main.getByRole('grid'),
    empty: 'timeline:empty.title',
  },
  {
    scr: 'SCR-12',
    view: 'milestones',
    titleKey: 'pages:projectMilestones.title',
    query: 'milestones',
    data: (main: Locator, seed: SeededProjects) => main.getByRole('rowheader', { name: seed.milestone }),
    empty: 'milestone:list.emptyTitle',
  },
  {
    scr: 'SCR-13',
    view: 'settings/fields',
    titleKey: 'pages:projectFieldSettings.title',
    query: 'custom-fields',
    data: (main: Locator, seed: SeededProjects) => main.getByRole('rowheader', { name: seed.field }),
    empty: 'customField:settings.emptyTitle',
  },
] as const;

type Me = Awaited<ReturnType<typeof register>>;

/** An account of the test's own, signed up in the test's language (its browser is signed in as it). */
async function signUp(page: Page, lang: Language, testInfo: TestInfo, ko: string, en: string) {
  const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
  const account = newAccount('p8', testInfo, lang === 'ko' ? ko : en);
  const me = await register(page.request, account, { locale: lang, timeZone });
  return { account, me, timeZone };
}

/** One task of mine due in a week, in the default project of my personal workspace (SCR-04 and SCR-05 with data). */
async function taskOfMineDueInAWeek(page: Page, lang: Language, account: TestAccount, me: Me): Promise<string> {
  const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
  const { today } = await dashboardOverview(page.request);
  const title = named(lang, '주간 보고 작성', 'Write the weekly report', account);
  await createTask(page.request, personal?.id ?? '', { title, assigneeId: me.id, dueDate: addDays(today, 7) });
  return title;
}

/**
 * SCR-14~16's world: me, and a colleague whose team workspace and project I am a member of, with a task of theirs
 * that has no comments and no attachments yet (`empty`).
 */
async function seedTaskWorld(page: Page, newApi: () => Promise<APIRequestContext>, lang: Language, testInfo: TestInfo) {
  const { account, me, timeZone } = await signUp(page, lang, testInfo, '담당', 'Assignee');
  const otherApi = await newApi();
  const other = newAccount('p8', testInfo, lang === 'ko' ? '동료' : 'Colleague');
  await register(otherApi, other, { locale: lang, timeZone });
  const workspace = await createTeamWorkspace(otherApi, named(lang, '고객 팀', 'Customer team', other));
  await addWorkspaceMember(otherApi, workspace.id, account.email);
  const project = await createProject(otherApi, { workspaceId: workspace.id, name: named(lang, '고객 지원', 'Customer support', other) });
  await addProjectMember(otherApi, project.id, me.id, 'MEMBER');
  const title = named(lang, '문의 답변', 'Answer the request', other);
  const empty = await createTask(otherApi, project.id, { title });
  return { account, me, other, otherApi, project, title, empty };
}

/** A task assigned to me by someone else, with their comment: a notification (TASK_ASSIGNED) and a comment thread. */
async function assignedWithComment(otherApi: APIRequestContext, project: Project, me: Me, other: TestAccount, lang: Language) {
  const assigned = await createTask(otherApi, project.id, { title: named(lang, '견적 확인', 'Check the quote', other), assigneeId: me.id });
  await createComment(otherApi, assigned.id, lang === 'ko' ? '오늘 안에 부탁드립니다.' : 'By today, please.');
  return assigned;
}

test.describe('P8-T12 screen sweep', () => {
  test(
    'SCR-01~03 and the error pages: signed-out screens, their loading, error, rate-limit and no-permission states',
    { tag: ['@NFR-064', '@SCR-01', '@SCR-02', '@SCR-03'] },
    async ({ page, openPage, newApi, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const existing = newAccount('p8', testInfo, lang === 'ko' ? '기존' : 'Existing');
      await register(await newApi(), existing, { locale: lang, timeZone });
      const nobody = newAccount('p8', testInfo, 'nobody');
      const email = page.getByRole('textbox', { name: t('auth:fields.email'), exact: true });
      const password = page.getByRole('textbox', { name: t('auth:fields.password'), exact: true });
      const signIn = page.getByRole('button', { name: t('auth:login.submit'), exact: true });

      await test.step('SCR-01 sign-in: the form, signing in (loading), wrong credentials, too many attempts', async () => {
        await page.goto('/login');
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        await checkState(page, lang, 'SCR-01 sign-in');

        watch.allowApiError('POST', /^\/api\/v1\/auth\/login$/, 401);
        const hold = await holdRequests(page, 'POST', /^\/api\/v1\/auth\/login$/);
        await email.fill(nobody.email);
        await password.fill(nobody.password);
        await signIn.click();
        // §7.1 loading of a button action: the button is disabled while the request is on its way (no double submit).
        await expect(signIn).toBeDisabled();
        await checkState(page, lang, 'SCR-01 signing in loading');
        await hold.release();
        const wrong = page.getByRole('alert').filter({ hasText: t('apiErrors:code.INVALID_CREDENTIALS') });
        await expect(wrong).toBeVisible();
        await expect(email).toHaveValue(nobody.email);
        await checkState(page, lang, 'SCR-01 wrong credentials error');

        // 429 with Retry-After: the message names the time sign-in works again (requirements SCR-01).
        watch.allowApiError('POST', /^\/api\/v1\/auth\/login$/, 429);
        const limited = async (route: Route) =>
          route.fulfill({
            status: 429,
            contentType: 'application/problem+json',
            headers: { 'Retry-After': '120' },
            body: JSON.stringify({
              type: 'urn:taskflow:problem:rate-limited',
              title: 'Too Many Requests',
              status: 429,
              detail: null,
              instance: '/api/v1/auth/login',
              code: 'RATE_LIMITED',
              fieldErrors: [],
              traceId: 'e2e-stub-trace-429',
              currentVersion: null,
            }),
          });
        await page.route('**/api/v1/auth/login', limited);
        await signIn.click();
        const [before = ''] = t('apiErrors:rateLimitedUntil', { time: '\u0000' }).split('\u0000');
        await expect(page.getByRole('alert').filter({ hasText: before.trim() })).toBeVisible();
        await checkState(page, lang, 'SCR-01 rate limited error');
        await page.unroute('**/api/v1/auth/login', limited);
      });

      await test.step('SCR-02 sign-up: the form, empty submit (field errors), an email already registered (409)', async () => {
        await page.goto('/register');
        await expect(h1(page, t('pages:register.title'))).toBeVisible();
        await checkState(page, lang, 'SCR-02 sign-up');
        const submit = page.getByRole('button', { name: t('auth:register.submit'), exact: true });
        await submit.click();
        await expect(email).toHaveAttribute('aria-invalid', 'true');
        await checkState(page, lang, 'SCR-02 empty submit field errors');

        watch.allowApiError('POST', /^\/api\/v1\/auth\/register$/, 409);
        await email.fill(existing.email);
        await page.getByRole('textbox', { name: t('auth:fields.displayName'), exact: true }).fill(existing.displayName);
        await password.fill(existing.password);
        await page.getByRole('textbox', { name: t('auth:fields.passwordConfirm'), exact: true }).fill(existing.password);
        await submit.click();
        await expect(page.getByText(t('apiErrors:code.EMAIL_ALREADY_REGISTERED'))).toBeVisible();
        await checkState(page, lang, 'SCR-02 email already registered error');
      });

      await test.step('SCR-03 password reset: request, sent notice, link without a token, a rejected token', async () => {
        await page.goto('/password-reset');
        await expect(h1(page, t('pages:passwordReset.title'))).toBeVisible();
        await checkState(page, lang, 'SCR-03 reset request');
        await email.fill(nobody.email);
        await page.getByRole('button', { name: t('auth:passwordReset.submit'), exact: true }).click();
        await expect(page.getByRole('status').filter({ hasText: t('auth:passwordReset.sent') })).toBeVisible();
        await checkState(page, lang, 'SCR-03 reset link sent');

        await page.goto('/password-reset/confirm');
        await expect(page.getByText(t('auth:passwordResetConfirm.missingToken'))).toBeVisible();
        await expect(page.getByRole('link', { name: t('auth:passwordResetConfirm.requestAgain') })).toBeVisible();
        await checkState(page, lang, 'SCR-03 confirm without a token');

        watch.allowApiError('POST', /^\/api\/v1\/auth\/password-reset\/confirm$/, 400);
        // A new document: the screen reads the token from the address once, when it opens (only the hash changing
        // would keep the screen that already said "no token").
        await page.goto('/login');
        await page.goto(`/password-reset/confirm#token=${'x'.repeat(43)}`);
        await expect(h1(page, t('pages:passwordResetConfirm.title'))).toBeVisible();
        await checkState(page, lang, 'SCR-03 confirm');
        await page.getByRole('textbox', { name: t('auth:fields.newPassword'), exact: true }).fill(existing.password);
        await page.getByRole('textbox', { name: t('auth:fields.newPasswordConfirm'), exact: true }).fill(existing.password);
        await page.getByRole('button', { name: t('auth:passwordResetConfirm.submit'), exact: true }).click();
        await expect(page.getByText(t('apiErrors:code.PASSWORD_RESET_TOKEN_INVALID'))).toBeVisible();
        await checkState(page, lang, 'SCR-03 rejected token error');
      });

      await test.step('an address that is no screen: the "page not found" page, signed out', async () => {
        await page.goto('/no-such-screen');
        await expect(h1(page, t('errors:notFound.title'))).toBeVisible();
        await expect(page.getByText(t('errors:notFound.description'))).toBeVisible();
        await checkState(page, lang, 'page not found');
      });

      await test.step('no permission: signed out a screen asks to sign in; signed in, sign-in and sign-up lead home', async () => {
        await page.goto('/my-tasks');
        await expect(page).toHaveURL(`/login?returnTo=${encodeURIComponent('/my-tasks')}`);
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        const signedIn = await openPage();
        await register(signedIn.request, newAccount('p8', testInfo, lang === 'ko' ? '방문' : 'Visitor'), {
          locale: lang,
          timeZone,
        });
        for (const address of ['/login', '/register']) {
          await signedIn.goto(address);
          await expect(signedIn).toHaveURL('/');
          await expect(h1(signedIn, t('pages:dashboard.title'))).toBeVisible();
        }
      });
    },
  );

  // SCR-04~07, one test per screen (P8-FIX-F3 — was one sweep of four screens marked `test.slow()`, review c2-R2: a
  // tripled budget hides a 2–3× drift). Each screen signs up an account of its own and allows the same API errors.
  test(
    'SCR-04 dashboard: empty, loading, server error, with data',
    { tag: ['@NFR-064', '@SCR-04'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const { account, me } = await signUp(page, lang, testInfo, '점검', 'Sweep');
      watch.allowApiError('GET', new RegExp(`^/api/v1/(dashboard/${ID}|projects|workspaces|workspaces/${ID})$`), 500);
      const main = page.getByRole('main');

      await test.step('SCR-04 dashboard: a new user (nothing assigned), loading, server error', async () => {
        await page.goto('/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        const empty = main.getByText(t('dashboard:summary.emptyTitle'));
        await expect(empty).toBeVisible();
        await expect(main.getByText(t('dashboard:overdue.empty'))).toBeVisible();
        await expect(main.getByText(t('dashboard:dueSoon.empty'))).toBeVisible();
        await checkState(page, lang, 'SCR-04 dashboard empty');
        await loadingState(page, t, lang, { screen: 'SCR-04 dashboard', address: '/', path: /^\/api\/v1\/dashboard\/overview$/, ready: empty });
        await serverErrorState(page, t, lang, {
          screen: 'SCR-04 dashboard',
          address: '/',
          path: /^\/api\/v1\/dashboard\/overview$/,
          ready: empty,
        });
      });

      await test.step('SCR-04 with data: one task of mine due in a week', async () => {
        await taskOfMineDueInAWeek(page, lang, account, me);
        await page.goto('/');
        await expect(main.getByRole('region', { name: t('dashboard:summary.title'), exact: true }).getByRole('definition').first()).toHaveText('1');
        await checkState(page, lang, 'SCR-04 dashboard with data');
      });
    },
  );

  test(
    'SCR-05 my tasks: empty, loading, server error, with data',
    { tag: ['@NFR-064', '@SCR-05'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const { account, me } = await signUp(page, lang, testInfo, '점검', 'Sweep');
      watch.allowApiError('GET', new RegExp(`^/api/v1/(dashboard/${ID}|projects|workspaces|workspaces/${ID})$`), 500);
      const main = page.getByRole('main');

      await test.step('SCR-05 my tasks: nothing assigned, loading, server error', async () => {
        await page.goto('/my-tasks');
        await expect(h1(page, t('pages:myTasks.title'))).toBeVisible();
        const empty = main.getByText(t('dashboard:myTasks.emptyTitle'));
        await expect(empty).toBeVisible();
        await checkState(page, lang, 'SCR-05 my tasks empty');
        await loadingState(page, t, lang, {
          screen: 'SCR-05 my tasks',
          address: '/my-tasks',
          path: /^\/api\/v1\/dashboard\/my-tasks$/,
          ready: empty,
        });
        await serverErrorState(page, t, lang, {
          screen: 'SCR-05 my tasks',
          address: '/my-tasks',
          path: /^\/api\/v1\/dashboard\/my-tasks$/,
          ready: empty,
        });
      });

      await test.step('SCR-05 with data: one task of mine due in a week', async () => {
        const title = await taskOfMineDueInAWeek(page, lang, account, me);
        await page.goto('/my-tasks');
        await expect(main.getByRole('rowheader', { name: title })).toBeVisible();
        await checkState(page, lang, 'SCR-05 my tasks with data');
      });
    },
  );

  test(
    'SCR-06 workspaces: no team yet, the personal one, loading, server error, 404, a team as owner and as a member',
    { tag: ['@NFR-064', '@SCR-06'] },
    async ({ page, newApi, t, lang, watch }, testInfo) => {
      const { account, me, timeZone } = await signUp(page, lang, testInfo, '점검', 'Sweep');
      watch.allowApiError('GET', new RegExp(`^/api/v1/(dashboard/${ID}|projects|workspaces|workspaces/${ID})$`), 500);
      const main = page.getByRole('main');

      await test.step('SCR-06 workspaces: no team workspace yet, the personal one, loading, server error, 404', async () => {
        await page.goto('/workspaces');
        await expect(h1(page, t('pages:workspaces.title'))).toBeVisible();
        const teamEmpty = main.getByText(t('workspace:list.teamEmptyTitle'));
        await expect(teamEmpty).toBeVisible();
        await checkState(page, lang, 'SCR-06 workspaces no team empty');
        await loadingState(page, t, lang, { screen: 'SCR-06 workspaces', address: '/workspaces', path: /^\/api\/v1\/workspaces$/, ready: teamEmpty });
        await serverErrorState(page, t, lang, {
          screen: 'SCR-06 workspaces',
          address: '/workspaces',
          path: /^\/api\/v1\/workspaces$/,
          ready: teamEmpty,
        });

        await page.goto(`/workspaces/${me.personalWorkspaceId}`);
        await expect(main.getByText(t('workspace:detail.personalHint'))).toBeVisible();
        await checkState(page, lang, 'SCR-06 personal workspace');

        watch.allowApiError('GET', new RegExp(`^/api/v1/workspaces/${ID}(/projects)?$`), 404);
        await page.goto(`/workspaces/${randomUUID()}`);
        await expectInaccessible(page, t);
        await checkState(page, lang, 'SCR-06 workspace unknown id 404');
      });

      await test.step('SCR-06 a team workspace as owner and as a member (no management)', async () => {
        const team = await createTeamWorkspace(page.request, named(lang, '디자인 팀', 'Design team', account));
        await page.goto(`/workspaces/${team.id}`);
        await expect(main.getByRole('button', { name: t('workspace:members.add'), exact: true })).toBeVisible();
        await checkState(page, lang, 'SCR-06 team workspace owner');

        const ownerApi = await newApi();
        const owner = newAccount('p8', testInfo, lang === 'ko' ? '팀장' : 'Lead');
        await register(ownerApi, owner, { locale: lang, timeZone });
        const theirs = await createTeamWorkspace(ownerApi, named(lang, '영업 팀', 'Sales team', owner));
        await addWorkspaceMember(ownerApi, theirs.id, account.email);
        await page.goto(`/workspaces/${theirs.id}`);
        await expect(main.getByText(t('workspace:members.manageHint'))).toBeVisible();
        await expect(main.getByRole('button', { name: t('workspace:members.add'), exact: true })).toHaveCount(0);
        await checkState(page, lang, 'SCR-06 team workspace member no permission');
      });
    },
  );

  test(
    'SCR-07 projects: a team workspace with none, loading, server error, with data, an unknown workspace (404)',
    { tag: ['@NFR-064', '@SCR-07'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const { account, me } = await signUp(page, lang, testInfo, '점검', 'Sweep');
      watch.allowApiError('GET', new RegExp(`^/api/v1/(dashboard/${ID}|projects|workspaces|workspaces/${ID})$`), 500);
      watch.allowApiError('GET', new RegExp(`^/api/v1/workspaces/${ID}(/projects)?$`), 404);
      const main = page.getByRole('main');
      const team = await createTeamWorkspace(page.request, named(lang, '디자인 팀', 'Design team', account));

      await test.step('SCR-07 projects: the team workspace has none, loading, server error, 404', async () => {
        await page.goto(`/workspaces/${team.id}/projects`);
        await expect(h1(page, t('pages:projects.title'))).toBeVisible();
        const empty = main.getByRole('heading', { name: t('project:list.emptyTitle') });
        await expect(empty).toBeVisible();
        await checkState(page, lang, 'SCR-07 projects empty');
        await loadingState(page, t, lang, {
          screen: 'SCR-07 projects',
          address: `/workspaces/${team.id}/projects`,
          path: /^\/api\/v1\/projects$/,
          ready: empty,
        });
        await serverErrorState(page, t, lang, {
          screen: 'SCR-07 projects',
          address: `/workspaces/${team.id}/projects`,
          path: /^\/api\/v1\/projects$/,
          ready: empty,
        });
        await page.goto(`/workspaces/${me.personalWorkspaceId}/projects`);
        await expect(main.getByRole('link', { name: (await workspaceProjects(page.request, me.personalWorkspaceId))[0]?.name ?? '' })).toBeVisible();
        await checkState(page, lang, 'SCR-07 projects with data');
        await page.goto(`/workspaces/${randomUUID()}/projects`);
        await expectInaccessible(page, t);
        await checkState(page, lang, 'SCR-07 projects unknown workspace 404');
      });
    },
  );

  test(
    'SCR-08 project overview as its manager: summary, members, workflow and settings tabs; empty, loading, server error, 404',
    { tag: ['@NFR-064', '@SCR-08'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const { full, empty } = await seedProjects(page, lang, testInfo);
      watch.allowApiError('GET', new RegExp(`^/api/v1/(projects|dashboard/projects)/${ID}(/[a-z-]+)?$`), 404);
      watch.allowApiError('GET', new RegExp(`^/api/v1/(projects|dashboard/projects)/${ID}(/[a-z-]+)?$`), 500);
      const main = page.getByRole('main');
      await page.goto(`/projects/${full.id}`);
      await expect(h1(page, full.name)).toBeVisible();
      const summary = main.getByRole('region', { name: t('project:detail.summaryTitle'), exact: true });
      await expect(summary).toBeVisible();
      await checkState(page, lang, 'SCR-08 overview');
      // The workflow editor shows each status under both its names (D-015 — server data, both editable): the Korean
      // names are data there, not chrome.
      const koreanNames = (await workflowStatuses(page.request, full.id)).map((status) => status.nameKo);
      for (const tab of ['members', 'workflow', 'settings'] as const) {
        await main.getByRole('tab', { name: t(`project:detail.tabs.${tab}`) }).click();
        await expect(main.getByRole('tab', { name: t(`project:detail.tabs.${tab}`) })).toHaveAttribute('aria-selected', 'true');
        await expect(main.getByRole('tabpanel')).toBeVisible();
        await checkState(page, lang, `SCR-08 ${tab} tab`, { allowed: tab === 'workflow' ? koreanNames : [] });
      }
      await page.goto(`/projects/${empty.id}`);
      await expect(main.getByText(t('task:list.emptyTitle')).first()).toBeVisible();
      await checkState(page, lang, 'SCR-08 overview empty project');
      const path = new RegExp(`^/api/v1/projects/${full.id}$`);
      await loadingState(page, t, lang, { screen: 'SCR-08 overview', address: `/projects/${full.id}`, path, ready: summary });
      await serverErrorState(page, t, lang, { screen: 'SCR-08 overview', address: `/projects/${full.id}`, path, ready: summary });
      await page.goto(`/projects/${randomUUID()}`);
      await expectInaccessible(page, t);
      await checkState(page, lang, 'SCR-08 overview unknown id 404');
    },
  );

  for (const { scr, view, titleKey, query, data, empty: emptyKey } of PROJECT_VIEWS) {
    test(
      `${scr} project ${view} as its manager: with data, empty, loading, server error, 404`,
      { tag: ['@NFR-064', `@${scr}`] },
      async ({ page, t, lang, watch }, testInfo) => {
        const seed = await seedProjects(page, lang, testInfo);
        const { full, empty } = seed;
        watch.allowApiError('GET', new RegExp(`^/api/v1/(projects|dashboard/projects)/${ID}(/[a-z-]+)?$`), 404);
        watch.allowApiError('GET', new RegExp(`^/api/v1/(projects|dashboard/projects)/${ID}(/[a-z-]+)?$`), 500);
        const main = page.getByRole('main');
        const viewTitle = t(titleKey);
        const ready = data(main, seed);
        await page.goto(`/projects/${full.id}/${view}`);
        await expect(h1(page, viewTitle)).toBeVisible();
        await expect(ready).toBeVisible();
        await checkState(page, lang, `${scr} ${view} with data`);
        await page.goto(`/projects/${empty.id}/${view}`);
        await expect(h1(page, viewTitle)).toBeVisible();
        await expect(main.getByText(t(emptyKey)).first()).toBeVisible();
        await checkState(page, lang, `${scr} ${view} empty`);
        const path = new RegExp(`^/api/v1/projects/${full.id}/${query}$`);
        await loadingState(page, t, lang, { screen: `${scr} ${view}`, address: `/projects/${full.id}/${view}`, path, ready });
        await serverErrorState(page, t, lang, { screen: `${scr} ${view}`, address: `/projects/${full.id}/${view}`, path, ready });
        await page.goto(`/projects/${randomUUID()}/${view}`);
        await expectInaccessible(page, t);
        await checkState(page, lang, `${scr} ${view} unknown project 404`);
        if (view === 'list') {
          // §7.1: "no data" and "no result for the filters" are told apart, the latter with a reset.
          await page.goto(`/projects/${full.id}/list?q=${encodeURIComponent('zzz-no-match')}`);
          await expect(main.getByText(t('task:listView.emptyFilteredTitle'))).toBeVisible();
          await expect(main.getByRole('button', { name: t('task:filters.reset') }).first()).toBeVisible();
          await checkState(page, lang, 'SCR-09 list filtered empty');
        }
      },
    );
  }

  test(
    'SCR-08~15 as a viewer and a member: what may not be done is not offered, with the reason',
    { tag: ['@NFR-064', '@SCR-08', '@SCR-09', '@SCR-10', '@SCR-11', '@SCR-12', '@SCR-13', '@SCR-14', '@SCR-15'] },
    async ({ page, openPage, newApi, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const ownerApi = await newApi();
      const owner = newAccount('p8', testInfo, lang === 'ko' ? '소유' : 'Owner');
      await register(ownerApi, owner, { locale: lang, timeZone });
      const viewerAccount = newAccount('p8', testInfo, lang === 'ko' ? '열람' : 'Viewer');
      const viewer = await register(page.request, viewerAccount, { locale: lang, timeZone });
      const memberPage = await openPage();
      const memberAccount = newAccount('p8', testInfo, lang === 'ko' ? '구성' : 'Member');
      const member = await register(memberPage.request, memberAccount, { locale: lang, timeZone });
      const workspace = await createTeamWorkspace(ownerApi, named(lang, '운영 팀', 'Ops team', owner));
      await addWorkspaceMember(ownerApi, workspace.id, viewerAccount.email);
      await addWorkspaceMember(ownerApi, workspace.id, memberAccount.email);
      const project = await createProject(ownerApi, { workspaceId: workspace.id, name: named(lang, '점검 계획', 'Audit plan', owner) });
      await addProjectMember(ownerApi, project.id, viewer.id, 'VIEWER');
      await addProjectMember(ownerApi, project.id, member.id, 'MEMBER');
      const { today } = await dashboardOverview(ownerApi);
      const title = named(lang, '서버 점검', 'Check the servers', owner);
      const task = await createTask(ownerApi, project.id, { title, startDate: addDays(today, 7), dueDate: addDays(today, 9) });
      await createComment(ownerApi, task.id, lang === 'ko' ? '점검 일정 공유합니다.' : 'Sharing the audit schedule.');
      await createCustomField(ownerApi, project.id, { fieldKey: 'owner_note', name: named(lang, '메모', 'Note', owner), fieldType: 'TEXT' });
      await createMilestone(ownerApi, project.id, { name: named(lang, '1차 점검', 'First audit', owner), dueDate: addDays(today, 20) });
      const main = page.getByRole('main');

      await test.step('SCR-08 overview: no settings tab, no member management', async () => {
        await page.goto(`/projects/${project.id}`);
        await expect(h1(page, project.name)).toBeVisible();
        await expect(main).toContainText(t('project:myRole', { role: t('project:role.VIEWER') }));
        await expect(main.getByRole('tab', { name: t('project:detail.tabs.settings') })).toHaveCount(0);
        await checkState(page, lang, 'SCR-08 overview viewer no permission');
      });

      await test.step('SCR-09 list: no "new task"', async () => {
        await page.goto(`/projects/${project.id}/list`);
        await expect(main.getByRole('rowheader', { name: title })).toBeVisible();
        await expect(main.getByRole('button', { name: t('task:list.create'), exact: true })).toHaveCount(0);
        await checkState(page, lang, 'SCR-09 list viewer no permission');
      });

      await test.step('SCR-10 board: the status menu is not offered, and why', async () => {
        await page.goto(`/projects/${project.id}/board`);
        await expect(main.getByText(t('task:board.readOnlyViewer'))).toBeVisible();
        // "VIEWER 는 끌기·메뉴 비활성" (SCR-10): the card's status menu is there but disabled.
        await expect(main.getByRole('button', { name: t('task:board.statusMenuFor', { title }) })).toBeDisabled();
        await checkState(page, lang, 'SCR-10 board viewer no permission');
      });

      await test.step('SCR-11 timeline: read-only, and why', async () => {
        await page.goto(`/projects/${project.id}/timeline`);
        await expect(main.getByText(t('timeline:readOnlyViewer'))).toBeVisible();
        await checkState(page, lang, 'SCR-11 timeline viewer no permission');
      });

      await test.step('SCR-12 milestones: viewer and member see no management', async () => {
        await page.goto(`/projects/${project.id}/milestones`);
        await expect(main.getByText(t('milestone:list.viewerHint'))).toBeVisible();
        await expect(main.getByRole('button', { name: t('milestone:list.create'), exact: true })).toHaveCount(0);
        await checkState(page, lang, 'SCR-12 milestones viewer no permission');
        await memberPage.goto(`/projects/${project.id}/milestones`);
        await expect(memberPage.getByRole('main').getByText(t('milestone:list.readOnlyHint'))).toBeVisible();
        await expect(memberPage.getByRole('main').getByRole('button', { name: t('milestone:list.create'), exact: true })).toHaveCount(0);
        await checkState(memberPage, lang, 'SCR-12 milestones member no permission');
      });

      await test.step('SCR-13 fields: a read-only table for anyone but managers', async () => {
        await memberPage.goto(`/projects/${project.id}/settings/fields`);
        await expect(memberPage.getByRole('main').getByText(t('customField:settings.readOnlyHint'))).toBeVisible();
        await expect(memberPage.getByRole('main').getByRole('button', { name: t('customField:settings.add'), exact: true })).toHaveCount(0);
        await checkState(memberPage, lang, 'SCR-13 fields member no permission');
      });

      await test.step('SCR-14 and SCR-15 task: read-only for a viewer, no task attachment upload', async () => {
        await page.goto(`/tasks/${task.id}`);
        await expect(h1(page, title)).toBeVisible();
        await expect(main.getByText(t('task:detail.readOnlyViewer'))).toBeVisible();
        await expect(main.getByText(t('attachment:upload.viewerHint'))).toBeVisible();
        await expect(main.getByRole('button', { name: t('attachment:upload.button'), exact: true })).toHaveCount(0);
        await checkState(page, lang, 'SCR-14 task viewer no permission');
      });
    },
  );

  // SCR-14~17, one test per screen (P8-FIX-F3 — was one sweep of four screens marked `test.slow()`, review c2-R2). Each
  // screen seeds a world of its own (`seedTaskWorld` — a colleague's task in a project I am a member of) and allows the
  // same API errors as the sweep did.
  test(
    'SCR-14 task: with no comments or attachments, loading, server error, 404, archived',
    { tag: ['@NFR-064', '@SCR-14'] },
    async ({ page, newApi, t, lang, watch }, testInfo) => {
      const { otherApi, title, empty } = await seedTaskWorld(page, newApi, lang, testInfo);
      watch.allowApiError('GET', new RegExp(`^/api/v1/(tasks/${ID}(/[a-z]+)?|notifications|auth/me)$`), 500);
      watch.allowApiError('GET', new RegExp(`^/api/v1/tasks/${ID}$`), 404);
      const main = page.getByRole('main');

      await test.step('SCR-14 a task with no comments and no attachments; loading, server error, 404', async () => {
        await page.goto(`/tasks/${empty.id}`);
        await expect(h1(page, title)).toBeVisible();
        const discussion = main.getByRole('region', { name: t('comment:sectionTitle'), exact: true });
        await expect(discussion.getByText(t('comment:list.empty'))).toBeVisible();
        await expect(main.getByText(t('attachment:empty'))).toBeVisible();
        await checkState(page, lang, 'SCR-14 task, SCR-15 no comments or attachments empty');
        await loadingState(page, t, lang, {
          screen: 'SCR-14 task',
          address: `/tasks/${empty.id}`,
          path: new RegExp(`^/api/v1/tasks/${empty.id}$`),
          ready: h1(page, title),
        });
        await serverErrorState(page, t, lang, {
          screen: 'SCR-14 task',
          address: `/tasks/${empty.id}`,
          path: new RegExp(`^/api/v1/tasks/${empty.id}$`),
          ready: h1(page, title),
        });
        await page.goto(`/tasks/${randomUUID()}`);
        await expectInaccessible(page, t);
        await checkState(page, lang, 'SCR-14 task unknown id 404');
      });

      await test.step('SCR-14 an archived task: the banner, nothing editable', async () => {
        await archiveTask(otherApi, empty.id);
        await page.goto(`/tasks/${empty.id}`);
        await expect(main.getByText(t('task:detail.archivedBanner'))).toBeVisible();
        await expect(main.getByRole('textbox', { name: t('task:form.title'), exact: true })).toBeDisabled();
        await checkState(page, lang, 'SCR-14 task archived');
      });
    },
  );

  test(
    'SCR-15 comments and attachments: none, the comments failing (server error), with a comment',
    { tag: ['@NFR-064', '@SCR-15'] },
    async ({ page, newApi, t, lang, watch }, testInfo) => {
      const { me, other, otherApi, project, title, empty } = await seedTaskWorld(page, newApi, lang, testInfo);
      watch.allowApiError('GET', new RegExp(`^/api/v1/(tasks/${ID}(/[a-z]+)?|notifications|auth/me)$`), 500);
      watch.allowApiError('GET', new RegExp(`^/api/v1/tasks/${ID}$`), 404);
      const main = page.getByRole('main');

      await test.step('SCR-15 a task with no comments and no attachments; its comments failing (server error)', async () => {
        await page.goto(`/tasks/${empty.id}`);
        await expect(h1(page, title)).toBeVisible();
        const discussion = main.getByRole('region', { name: t('comment:sectionTitle'), exact: true });
        await expect(discussion.getByText(t('comment:list.empty'))).toBeVisible();
        await expect(main.getByText(t('attachment:empty'))).toBeVisible();
        await serverErrorState(page, t, lang, {
          screen: 'SCR-15 comments',
          address: `/tasks/${empty.id}`,
          path: new RegExp(`^/api/v1/tasks/${empty.id}/comments$`),
          ready: discussion.getByText(t('comment:list.empty')),
        });
      });

      await test.step('SCR-15 with a comment by someone else', async () => {
        const assigned = await assignedWithComment(otherApi, project, me, other, lang);
        await page.goto(`/tasks/${assigned.id}`);
        await expect(main.getByRole('article')).toHaveCount(1);
        await checkState(page, lang, 'SCR-15 comments with data');
      });
    },
  );

  test(
    'SCR-16 notifications: none, one unread, loading, server error',
    { tag: ['@NFR-064', '@SCR-16'] },
    async ({ page, newApi, t, lang, watch }, testInfo) => {
      const { me, other, otherApi, project } = await seedTaskWorld(page, newApi, lang, testInfo);
      watch.allowApiError('GET', new RegExp(`^/api/v1/(tasks/${ID}(/[a-z]+)?|notifications|auth/me)$`), 500);
      watch.allowApiError('GET', new RegExp(`^/api/v1/tasks/${ID}$`), 404);
      const main = page.getByRole('main');

      await test.step('SCR-16 notifications: none, one unread, loading, server error', async () => {
        await page.goto('/notifications');
        await expect(h1(page, t('pages:notifications.title'))).toBeVisible();
        const none = main.getByText(t('notification:empty'));
        await expect(none).toBeVisible();
        await checkState(page, lang, 'SCR-16 notifications empty');

        await assignedWithComment(otherApi, project, me, other, lang);
        await page.goto('/notifications');
        // An item's own "mark as read" (its name starts with it — Korean "모두 읽음으로 표시", mark all, contains it too).
        const item = main.getByRole('button', { name: startingWith(t('notification:markRead')) }).first();
        await expect(item).toBeVisible();
        await checkState(page, lang, 'SCR-16 notifications with data');
        await loadingState(page, t, lang, { screen: 'SCR-16 notifications', address: '/notifications', path: /^\/api\/v1\/notifications$/, ready: item });
        await serverErrorState(page, t, lang, {
          screen: 'SCR-16 notifications',
          address: '/notifications',
          path: /^\/api\/v1\/notifications$/,
          ready: item,
        });
      });
    },
  );

  test(
    'SCR-17 settings: the form, a wrong current password (400), the session check failing (500)',
    { tag: ['@NFR-064', '@SCR-17'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const { account } = await signUp(page, lang, testInfo, '담당', 'Assignee');
      watch.allowApiError('GET', new RegExp(`^/api/v1/(tasks/${ID}(/[a-z]+)?|notifications|auth/me)$`), 500);
      watch.allowApiError('GET', new RegExp(`^/api/v1/tasks/${ID}$`), 404);
      const main = page.getByRole('main');

      await test.step('SCR-17 settings: the form, a wrong current password (400), the session check failing (500)', async () => {
        await page.goto('/settings');
        await expect(h1(page, t('pages:settings.title'))).toBeVisible();
        await checkState(page, lang, 'SCR-17 settings');
        watch.allowApiError('POST', /^\/api\/v1\/auth\/me\/password$/, 400);
        await main.getByRole('textbox', { name: t('settings:password.current'), exact: true }).fill(`${account.password}-wrong`);
        await main.getByRole('textbox', { name: t('settings:password.new'), exact: true }).fill(`${account.password}-new`);
        await main.getByRole('textbox', { name: t('settings:password.confirm'), exact: true }).fill(`${account.password}-new`);
        await main.getByRole('button', { name: t('settings:password.submit'), exact: true }).click();
        await expect(main.getByText(t('apiErrors:code.CURRENT_PASSWORD_MISMATCH'))).toBeVisible();
        await checkState(page, lang, 'SCR-17 wrong current password error');

        // The session check of every signed-in screen fails: the shell says so instead of a blank page.
        const stop = await failWithServerError(page, 'GET', /^\/api\/v1\/auth\/me$/);
        await page.reload();
        await expect(page.getByText(t('auth:session.loadFailedTitle'))).toBeVisible({ timeout: 20_000 });
        await checkState(page, lang, 'SCR-17 session check server error');
        await stop();
      });
    },
  );
});
