/**
 * Phase 8 keyboard flows K-1 ~ K-8 (testing-strategy §11 table, NFR-082, NFR-083 — P8-T12), in Korean (`ko`) and
 * English (`en`). No mouse anywhere: the focus moves only by Tab / Shift+Tab (`tabTo` presses Tab until the target has
 * the focus — a keyboard path, not a fixed count), things happen by Enter, Space, the arrows, Esc and typed characters,
 * and a screen opens by its address (`page.goto` — like typing it). One exception, the precedent of §3.4 (K-4): a date
 * input is filled with `fill` — Chromium's date field takes one Tab per segment, in an order that depends on the locale.
 *
 * Data comes from the API (accounts of their own — DI-9). A behavioural defect is asserted the way it should be and the
 * test is marked `test.fail()` with its DEF id: it turns red once the defect is fixed (then the mark comes off). The mark
 * is set right before the DEF assertion, after the automatic checks (`watch`), so every step before it stays a hard check.
 * No test of this file is marked now: its one defect, DEF-20261113-05 (K-8 route change), was fixed by P8-FIX-F1.
 *
 * K-9 (WBS-13, AC-391 — the list's WBS tree keys, D-132) is a block of its own at the end, in the same style.
 */
import type { APIRequestContext, Locator, Page, Request, TestInfo } from '@playwright/test';

import {
  addProjectMember,
  addWorkspaceMember,
  createComment,
  createProject,
  createTask,
  createTeamWorkspace,
  currentUser,
  dashboardOverview,
  getTask,
  newAccount,
  notifications,
  projectTasks,
  register,
  type Task,
  taskComments,
  unreadNotificationCount,
  workflowStatuses,
  workspaceProjects,
} from './support/api';
import { pngFile } from './support/files';
import { expect, test } from './support/fixtures';
import { type Language, translate } from './support/i18n';
import {
  addDays,
  apiResponseTo,
  hasFocus,
  settled,
  startingWith,
  statusNameIn,
  tabTo,
  tabToSettled,
} from './support/ui';

const h1 = (page: Page, name: string | RegExp) => page.getByRole('heading', { level: 1, name });

/** A data name in the test's language — ASCII in English. */
function named(lang: Language, ko: string, en: string, suffix: string): string {
  return `${lang === 'ko' ? ko : en} ${suffix}`;
}

/** Whether the focused element is inside `container` (a function — the E2E sources compile without the DOM library). */
async function focusInside(container: Locator): Promise<boolean> {
  return container.evaluate((element: unknown) => {
    const { document } = globalThis as unknown as { document: { activeElement: unknown } };
    return (element as { contains(node: unknown): boolean }).contains(document.activeElement);
  });
}

/** Like `tabTo`, backwards: Shift+Tab until `target` has the focus (at most `max` presses). */
async function shiftTabTo(page: Page, target: Locator, max = 40): Promise<void> {
  for (let presses = 0; presses < max; presses += 1) {
    if (await hasFocus(target)) {
      return;
    }
    await page.keyboard.press('Shift+Tab');
  }
  await expect(target, `reached with at most ${max} Shift+Tab presses`).toBeFocused({ timeout: 1_000 });
}

/** Presses Tab once per target: each must take the focus in this order. */
async function expectTabOrder(page: Page, targets: readonly { name: string; locator: Locator }[]): Promise<void> {
  for (const [index, { name, locator }] of targets.entries()) {
    await page.keyboard.press('Tab');
    await expect(locator, `Tab ${index + 1}: ${name}`).toBeFocused();
  }
}

/**
 * A team project of mine (MANAGER) with a colleague as MEMBER — assignable, and able to give me a notification.
 */
async function seedTeam(page: Page, newApi: () => Promise<APIRequestContext>, lang: Language, testInfo: TestInfo) {
  const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
  const account = newAccount('p8k', testInfo, lang === 'ko' ? '키보드' : 'Keyboard');
  const me = await register(page.request, account, { locale: lang, timeZone });
  const otherApi = await newApi();
  const otherAccount = newAccount('p8k', testInfo, lang === 'ko' ? '동료' : 'Colleague');
  const other = await register(otherApi, otherAccount, { locale: lang, timeZone });
  const workspace = await createTeamWorkspace(page.request, named(lang, '키보드 팀', 'Keyboard team', account.suffix));
  await addWorkspaceMember(page.request, workspace.id, otherAccount.email);
  const project = await createProject(page.request, {
    workspaceId: workspace.id,
    name: named(lang, '키보드 점검', 'Keyboard check', account.suffix),
  });
  await addProjectMember(page.request, project.id, other.id, 'MEMBER');
  const statuses = await workflowStatuses(page.request, project.id);
  const { today } = await dashboardOverview(page.request);
  return { account, me, other, otherAccount, otherApi, project, statuses, today };
}

/**
 * K-7: the style of each element the Tab key reaches, while it has the focus and once it has lost it again. Each call
 * marks the focused element and reads the one marked before (now unfocused). A string — run in the page.
 */
const FOCUS_STEP = `(() => {
  // The element and the two boxes around it: Mantine shows the focus of some inputs on their wrapper (:focus-within).
  const style = (el) => [el, el.parentElement, el.parentElement && el.parentElement.parentElement]
    .filter(Boolean)
    .map((box) => {
      const s = getComputedStyle(box);
      return [s.outlineStyle, s.outlineWidth, s.outlineColor, s.boxShadow, s.borderColor, s.backgroundColor,
        s.color, s.transform, s.textDecorationLine].join(' | ');
    })
    .join(' || ');
  const el = document.activeElement;
  const result = { now: null, before: null, onPage: !!el && el !== document.body };
  const marked = document.querySelector('[data-p8-k7]');
  if (marked && marked !== el) {
    result.before = { id: marked.getAttribute('data-p8-k7'), resting: style(marked) };
    marked.removeAttribute('data-p8-k7');
  }
  // The TanStack Query devtools button exists on the dev server only, never in a build.
  if (el && el !== document.body && !el.hasAttribute('data-p8-k7') && !el.closest('.tsqd-parent-container')) {
    window.__p8k7 = (window.__p8k7 || 0) + 1;
    el.setAttribute('data-p8-k7', String(window.__p8k7));
    const name = (el.getAttribute('aria-label') || el.innerText || el.getAttribute('placeholder') || el.tagName).trim();
    result.now = { id: String(window.__p8k7), name: el.tagName.toLowerCase() + ' "' + name.slice(0, 40) + '"',
      focusVisible: el.matches(':focus-visible'), focused: style(el) };
  }
  return result;
})()`;

/** No finite animation or transition running (endless ones — loaders — do not count). */
const STILL = `document.getAnimations().every((a) => a.playState !== 'running' || a.effect?.getTiming().iterations === Infinity)`;

interface FocusStep {
  now: { id: string; name: string; focusVisible: boolean; focused: string } | null;
  before: { id: string; resting: string } | null;
  /** Whether an element of the page has the focus (not the document body — before the first or after the last stop). */
  onPage: boolean;
}

/** How a Tab cycle of {@link focusNotShown} came round to the first stop. */
type CycleEnd = 'straight back on the first stop' | 'out of the page after the last stop, the next Tab on the first stop';

/**
 * One full Tab cycle of the screen, from a freshly loaded page (nothing focused): Tab until the focus is back on the
 * first stop (`first` — the skip link, K-8) — so every Tab stop is visited once. Chromium leaves the document after the
 * last stop (the focus is on the body): then one more Tab must land on the first stop, a real round trip — a focus lost
 * in the middle of the screen (a control that unmounts) would carry on from there instead and fail. Not coming round
 * within `max` presses fails. Returns every reached control whose focus is not shown, and how the cycle ended.
 */
async function focusNotShown(
  page: Page,
  first: Locator,
  max: number,
): Promise<{ reached: number; presses: number; end: CycleEnd | undefined; problems: string[] }> {
  const seen = new Map<string, { name: string; focusVisible: boolean; focused: string; resting?: string }>();
  let presses = 0;
  let end: CycleEnd | undefined;
  for (let press = 0; press <= max && end === undefined; press += 1) {
    if (press > 0) {
      await page.keyboard.press('Tab');
      presses = press;
    }
    // Focus styles fade in and out (Mantine inputs: `transition: border-color 100ms`): read them once nothing moves.
    await page.waitForFunction(STILL, undefined, { polling: 'raf', timeout: 2_000 });
    const step = await page.evaluate<FocusStep>(FOCUS_STEP);
    if (step.before) {
      const entry = seen.get(step.before.id);
      if (entry) {
        entry.resting = step.before.resting;
      }
    }
    if (press === 1) {
      await expect(first, 'the first Tab stop').toBeFocused();
    }
    if (press > 1 && (await hasFocus(first))) {
      end = 'straight back on the first stop';
    } else if (press > 1 && !step.onPage) {
      await page.keyboard.press('Tab');
      presses = press + 1;
      await expect(first, 'the Tab after the last stop (the focus out of the page) is on the first stop again').toBeFocused();
      end = 'out of the page after the last stop, the next Tab on the first stop';
    }
    if (step.now && end === undefined) {
      seen.set(step.now.id, { name: step.now.name, focusVisible: step.now.focusVisible, focused: step.now.focused });
    }
  }
  expect(end, `the focus came round to the first Tab stop within ${max} Tab presses (one full cycle)`).toBeDefined();
  const problems = [...seen.values()]
    .filter((entry) => entry.resting !== undefined)
    .flatMap((entry) => [
      ...(entry.focusVisible ? [] : [`${entry.name}: not :focus-visible after Tab`]),
      ...(entry.focused === entry.resting ? [`${entry.name}: looks the same focused and not (${entry.focused})`] : []),
    ]);
  return { reached: [...seen.values()].filter((entry) => entry.resting !== undefined).length, presses, end, problems };
}

test.describe('P8-T12 keyboard flows (K-1 ~ K-8)', () => {
  test(
    'K-1 sign-in and sign-up: Tab order, Enter submits, a wrong field takes the focus',
    { tag: ['@NFR-082', '@NFR-083', '@SCR-01', '@SCR-02'] },
    async ({ page, openPage, newApi, t, lang, watch }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const existing = newAccount('p8k', testInfo, lang === 'ko' ? '기존' : 'Existing');
      await register(await newApi(), existing, { locale: lang, timeZone });
      watch.allowApiError('POST', /^\/api\/v1\/auth\/login$/, 401);
      const skip = { name: 'skip link', locator: page.getByRole('link', { name: t('common:skipToContent') }) };
      const home = { name: 'app name', locator: page.getByRole('link', { name: t('common:appName'), exact: true }) };
      const language = { name: 'language', locator: page.getByRole('combobox', { name: t('common:language.label'), exact: true }) };
      // D-121: the colour-scheme menu follows the language select in the auth screens' header. D-122 (login layout 1):
      // the two controls have the top row to themselves and the brand block (the app name link) sits under them, so
      // the app name now comes after the theme button, as on the screen.
      const theme = { name: 'theme', locator: page.getByRole('button', { name: t('common:colorScheme.label'), exact: true }) };
      const email = page.getByRole('textbox', { name: t('auth:fields.email'), exact: true });
      const password = page.getByRole('textbox', { name: t('auth:fields.password'), exact: true });
      const toggles = page.getByRole('button', { name: t('auth:passwordToggle'), exact: true });

      await test.step('sign-in: the Tab order of the whole screen', async () => {
        await page.goto('/login');
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        await expectTabOrder(page, [
          skip,
          language,
          theme,
          home,
          { name: 'email', locator: email },
          { name: 'password', locator: password },
          { name: 'show password', locator: toggles },
          { name: 'sign in', locator: page.getByRole('button', { name: t('auth:login.submit'), exact: true }) },
          { name: 'forgot password', locator: page.getByRole('link', { name: t('auth:login.forgotPassword'), exact: true }) },
          { name: 'create account', locator: page.getByRole('link', { name: t('auth:login.toRegister'), exact: true }) },
        ]);
      });

      await test.step('sign-in: Enter on the empty form → the first wrong field; then the next; a refusal → its alert', async () => {
        await page.keyboard.press('Shift+Tab');
        await page.keyboard.press('Shift+Tab');
        await page.keyboard.press('Enter');
        await expect(email).toHaveAttribute('aria-invalid', 'true');
        await expect(email, 'the first wrong field takes the focus (NFR-083)').toBeFocused();
        await page.keyboard.type(existing.email);
        await page.keyboard.press('Enter');
        await expect(password).toHaveAttribute('aria-invalid', 'true');
        await expect(password, 'now the password is the first wrong field').toBeFocused();
        await page.keyboard.type(`${existing.password}-wrong`);
        const refused = await apiResponseTo(page, 'POST', '/api/v1/auth/login', () => page.keyboard.press('Enter'));
        expect(refused.status()).toBe(401);
        // Not a field's fault: the form's alert takes the focus and is announced (ErrorAlert `focusOnShow`).
        await expect(page.getByRole('alert').filter({ hasText: t('apiErrors:code.INVALID_CREDENTIALS') })).toBeFocused();
        await tabTo(page, password);
        await page.keyboard.press('ControlOrMeta+A');
        await page.keyboard.type(existing.password);
        await page.keyboard.press('Enter');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
      });

      await test.step('sign-up: the Tab order, Enter on the empty form → the first wrong field, then typed and sent', async () => {
        const signUp = await openPage();
        const account = newAccount('p8k', testInfo, lang === 'ko' ? '가입' : 'Joiner');
        const field = (key: Parameters<typeof t>[0]) => signUp.getByRole('textbox', { name: t(key), exact: true });
        await signUp.goto('/register');
        await expect(h1(signUp, t('pages:register.title'))).toBeVisible();
        const toggle = signUp.getByRole('button', { name: t('auth:passwordToggle'), exact: true });
        const submit = signUp.getByRole('button', { name: t('auth:register.submit'), exact: true });
        await expectTabOrder(signUp, [
          { name: 'skip link', locator: signUp.getByRole('link', { name: t('common:skipToContent') }) },
          { name: 'language', locator: signUp.getByRole('combobox', { name: t('common:language.label'), exact: true }) },
          { name: 'theme', locator: signUp.getByRole('button', { name: t('common:colorScheme.label'), exact: true }) },
          // D-122: the app name under the controls row.
          { name: 'app name', locator: signUp.getByRole('link', { name: t('common:appName'), exact: true }) },
          { name: 'email', locator: field('auth:fields.email') },
          { name: 'display name', locator: field('auth:fields.displayName') },
          { name: 'password', locator: field('auth:fields.password') },
          { name: 'show password', locator: toggle.nth(0) },
          { name: 'password again', locator: field('auth:fields.passwordConfirm') },
          { name: 'show password again', locator: toggle.nth(1) },
          { name: 'account language', locator: signUp.getByRole('combobox', { name: t('auth:fields.accountLanguage') }) },
          { name: 'sign up', locator: submit },
          { name: 'sign in instead', locator: signUp.getByRole('link', { name: t('auth:register.toLogin'), exact: true }) },
        ]);
        await signUp.keyboard.press('Shift+Tab');
        await expect(submit).toBeFocused();
        await signUp.keyboard.press('Enter');
        await expect(field('auth:fields.email')).toHaveAttribute('aria-invalid', 'true');
        await expect(field('auth:fields.email'), 'the first wrong field takes the focus (NFR-083)').toBeFocused();
        await signUp.keyboard.type(account.email);
        await signUp.keyboard.press('Tab');
        await signUp.keyboard.type(account.displayName);
        await signUp.keyboard.press('Tab');
        await signUp.keyboard.type(account.password);
        await tabTo(signUp, field('auth:fields.passwordConfirm'));
        await signUp.keyboard.type(account.password);
        const created = await apiResponseTo(signUp, 'POST', '/api/v1/auth/register', () => signUp.keyboard.press('Enter'));
        expect(created.status()).toBe(201);
        await expect(h1(signUp, t('pages:dashboard.title'))).toBeVisible();
        expect((await currentUser(signUp.request)).email).toBe(account.email);
      });
    },
  );

  test(
    'K-2 the new-task dialog: the focus is kept inside, Esc closes it and the focus is back on "new task"',
    { tag: ['@NFR-082', '@NFR-083', '@SCR-09'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('p8k', testInfo, lang === 'ko' ? '대화' : 'Dialog');
      const me = await register(page.request, account, { locale: lang, timeZone });
      const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
      const projectId = personal?.id ?? '';
      const title = named(lang, '키보드로 만든 업무', 'Made by keyboard', account.suffix);
      await page.goto(`/projects/${projectId}`);
      await expect(h1(page, personal?.name ?? '')).toBeVisible();
      const create = page.getByRole('main').getByRole('button', { name: t('task:list.create'), exact: true });
      const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
      const titleBox = dialog.getByRole('textbox', { name: t('task:form.title'), exact: true });

      await tabTo(page, create, 60);
      await page.keyboard.press('Enter');
      await expect(dialog).toBeVisible();
      await expect.poll(() => focusInside(dialog), { message: 'the focus moved into the dialog' }).toBe(true);
      for (let press = 1; press <= 30; press += 1) {
        await page.keyboard.press('Tab');
        expect(await focusInside(dialog), `still inside after Tab × ${press}`).toBe(true);
      }
      for (let press = 1; press <= 5; press += 1) {
        await page.keyboard.press('Shift+Tab');
        expect(await focusInside(dialog), `still inside after Shift+Tab × ${press}`).toBe(true);
      }
      // DEF-20261116-01: the walks below pass the native date inputs, whose Tab out the focus trap re-checks in a 0 ms
      // timer — so each walk reads the focus only once the page settled (see `settled`).
      await tabToSettled(page, titleBox, 40);
      await page.keyboard.press('Escape');
      await expect(dialog).toBeHidden();
      await expect(create, 'the focus is back on the button that opened the dialog').toBeFocused();

      await page.keyboard.press('Enter');
      await expect(dialog).toBeVisible();
      await expect(titleBox, 'the dialog gives its first field the focus').toBeFocused();
      await tabToSettled(page, titleBox, 40);
      await page.keyboard.type(title);
      const submit = dialog.getByRole('button', { name: t('task:form.submit'), exact: true });
      await tabToSettled(page, submit, 40);
      // The gate failure of P8-FIX-F4 cycle 1 (ko): the Tab out of the due date and the next one came within one timer
      // turn, the trap's late re-check pulled the focus back to "Cancel" and the Enter cancelled the dialog. Enter only
      // once the page settled and "Create" still has the focus.
      await settled(page);
      await expect(submit, 'the focus trap left the focus on "Create"').toBeFocused();
      await expect(titleBox, 'the typed title is still there').toHaveValue(title);
      const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${projectId}/tasks`, () =>
        page.keyboard.press('Enter'),
      );
      expect(created.status()).toBe(201);
      await expect(dialog).toBeHidden();
      expect((await projectTasks(page.request, projectId)).map((task) => task.title)).toEqual([title]);
    },
  );

  test(
    'DEF-20261116-01 the new-task dialog: two Tabs at once from the due date\'s last stop — the focus trap\'s late re-check leaves the focus on "Create", Enter creates the task',
    { tag: ['@NFR-082', '@SCR-09'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('p8k', testInfo, lang === 'ko' ? '경쟁' : 'Race');
      const me = await register(page.request, account, { locale: lang, timeZone });
      const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
      const projectId = personal?.id ?? '';
      const title = named(lang, '탭 두 번으로 만든 업무', 'Made by two Tabs', account.suffix);
      await page.goto(`/projects/${projectId}`);
      await expect(h1(page, personal?.name ?? '')).toBeVisible();
      const create = page.getByRole('main').getByRole('button', { name: t('task:list.create'), exact: true });
      const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
      const titleBox = dialog.getByRole('textbox', { name: t('task:form.title'), exact: true });
      const due = dialog.getByLabel(t('task:form.dueDate'), { exact: true });
      const cancel = dialog.getByRole('button', { name: t('common:actions.cancel'), exact: true });
      const submit = dialog.getByRole('button', { name: t('task:form.submit'), exact: true });

      await tabTo(page, create, 60);
      await page.keyboard.press('Enter');
      await expect(dialog).toBeVisible();
      await expect(titleBox, 'the dialog gives its first field the focus').toBeFocused();
      await page.keyboard.type(title);
      // The due date's own Tab stops (Chromium: its segments and the calendar button), counted from the one the Tab from
      // the start date enters to the Tab that leaves it for "Cancel" — each press read once the page settled.
      await tabToSettled(page, due, 40);
      let stops = 0;
      while (!(await hasFocus(cancel))) {
        expect(stops, 'Tab presses inside the due date').toBeLessThan(12);
        expect(await hasFocus(due), `the due date keeps the focus after ${stops} Tab presses`).toBe(true);
        await page.keyboard.press('Tab');
        stops += 1;
        await settled(page);
      }
      testInfo.annotations.push({ type: 'due date Tab stops', description: String(stops) });
      // Round the trap once more to the due date's first stop, then on to its last one — settled walks.
      await tabToSettled(page, due, 40);
      for (let stop = 1; stop < stops; stop += 1) {
        await page.keyboard.press('Tab');
        await settled(page);
      }
      expect(await hasFocus(due), "the walk is on the due date's last stop").toBe(true);
      // The race, forced: the Tab out of the due date (the browser moves the focus to "Cancel"; Mantine 9.7.3's trap
      // queues its 0 ms re-check) and the next Tab (the trap's own move, "Cancel" → "Create") are handled before that
      // re-check runs. One settle lets it run; the focus has to stay where the second Tab put it.
      await Promise.all([page.keyboard.press('Tab'), page.keyboard.press('Tab')]);
      await settled(page);
      const focused = String(await page.evaluate('document.activeElement?.textContent?.trim() ?? ""'));
      expect(await hasFocus(submit), `the focus is on "Create" once the re-check ran (it is on "${focused}")`).toBe(true);
      await expect(titleBox, 'the typed title is still there').toHaveValue(title);
      const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${projectId}/tasks`, () =>
        page.keyboard.press('Enter'),
      );
      expect(created.status()).toBe(201);
      await expect(dialog).toBeHidden();
      await expect(h1(page, title), 'the new task is shown (its page opens)').toBeVisible();
      expect((await projectTasks(page.request, projectId)).map((task) => task.title)).toEqual([title]);
    },
  );

  test(
    'K-3 the board: the card\'s "change status" → Enter → ↓ → Enter moves it (FR-064)',
    { tag: ['@NFR-082', '@SCR-10'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const { me, project, statuses, account } = await seedTeam(page, newApi, lang, testInfo);
      const [todo, doing] = statuses;
      const title = named(lang, '보드 키보드', 'Board by keyboard', account.suffix);
      const task = await createTask(page.request, project.id, { title, assigneeId: me.id });
      const main = page.getByRole('main');
      const name = (status: (typeof statuses)[number] | undefined) => statusNameIn(lang, status);
      const statusButton = (status: (typeof statuses)[number] | undefined) =>
        main
          .getByRole('region', { name: name(status), exact: true })
          .getByRole('button', { name: t('task:board.statusMenuFor', { title }) });
      await page.goto(`/projects/${project.id}/board`);
      await expect(h1(page, t('pages:projectBoard.title'))).toBeVisible();
      await tabTo(page, statusButton(todo), 80);
      await page.keyboard.press('Enter');
      const menu = page.getByRole('menu');
      const current = menu.getByRole('menuitemradio', { name: name(todo), exact: true });
      await expect(current).toBeFocused();
      await expect(current).toHaveAttribute('aria-checked', 'true');
      await page.keyboard.press('ArrowDown');
      await expect(menu.getByRole('menuitemradio', { name: name(doing), exact: true })).toBeFocused();
      const moved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${task.id}/status`, () => page.keyboard.press('Enter'));
      expect(moved.status()).toBe(200);
      await expect(menu).toBeHidden();
      await expect(statusButton(doing), 'the focus followed the card to its new column').toBeFocused();
      expect((await getTask(page.request, task.id)).status.id).toBe(doing?.id);
    },
  );

  test(
    'K-4 the gantt: Tab to the bar → Enter → the date dialog → Tab … Save (FR-104)',
    { tag: ['@NFR-082', '@SCR-11'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('p8k', testInfo, lang === 'ko' ? '일정' : 'Schedule');
      const me = await register(page.request, account, { locale: lang, timeZone });
      const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
      const { today } = await dashboardOverview(page.request);
      const title = named(lang, '간트 키보드', 'Gantt by keyboard', account.suffix);
      const task = await createTask(page.request, personal?.id ?? '', { title, startDate: addDays(today, 6), dueDate: addDays(today, 9) });
      const next = { startDate: addDays(today, 8), dueDate: addDays(today, 12) };
      await page.goto(`/projects/${personal?.id ?? ''}/timeline`);
      await expect(h1(page, t('pages:projectTimeline.title'))).toBeVisible();
      const bar = page.getByRole('grid').getByRole('button', { name: startingWith(`${title}, `) });
      await tabTo(page, bar, 80);
      await page.keyboard.press('Enter');
      const dialog = page.getByRole('dialog', { name: t('timeline:dialog.title', { title }) });
      await expect(dialog).toBeVisible();
      const start = dialog.getByLabel(t('timeline:dialog.startDate'), { exact: true });
      const due = dialog.getByLabel(t('timeline:dialog.dueDate'), { exact: true });
      await expect(start).toBeFocused();
      await start.fill(next.startDate);
      // DEF-20261116-01: both walks Tab out of a native date input, which the focus trap re-checks in a 0 ms timer.
      await tabToSettled(page, due, 12);
      await due.fill(next.dueDate);
      const save = dialog.getByRole('button', { name: t('common:actions.save'), exact: true });
      await tabToSettled(page, save, 12);
      await settled(page);
      await expect(save, 'the focus trap left the focus on "Save"').toBeFocused();
      await expect(start, 'the new start date is still there').toHaveValue(next.startDate);
      await expect(due, 'the new due date is still there').toHaveValue(next.dueDate);
      const saved = await apiResponseTo(page, 'PATCH', `/api/v1/tasks/${task.id}/schedule`, () => page.keyboard.press('Enter'));
      expect(saved.status()).toBe(200);
      await expect(dialog).toBeHidden();
      await expect(bar, 'the focus is back on the bar').toBeFocused();
      const stored = await getTask(page.request, task.id);
      expect({ startDate: stored.startDate, dueDate: stored.dueDate }).toEqual(next);
    },
  );

  test(
    'K-5 a file chosen, a comment written and a reply sent — keyboard only',
    { tag: ['@NFR-082', '@SCR-15'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const { project, otherApi, account } = await seedTeam(page, newApi, lang, testInfo);
      const title = named(lang, '댓글 키보드', 'Comments by keyboard', account.suffix);
      const task: Task = await createTask(page.request, project.id, { title });
      const theirBody = lang === 'ko' ? '확인 부탁드립니다.' : 'Please have a look.';
      const theirs = await createComment(otherApi, task.id, theirBody);
      const main = page.getByRole('main');
      const comments = main.getByRole('region', { name: t('comment:sectionTitle'), exact: true });
      const commentsPath = `/api/v1/tasks/${task.id}/comments`;
      await page.goto(`/tasks/${task.id}`);
      await expect(h1(page, title)).toBeVisible();

      await test.step('a file: Tab to "upload" → Enter → the file chooser', async () => {
        const upload = main
          .getByRole('region', { name: t('attachment:title'), exact: true })
          .getByRole('button', { name: t('attachment:upload.button'), exact: true });
        await tabTo(page, upload, 100);
        const png = pngFile('keyboard.png');
        const chooser = page.waitForEvent('filechooser');
        const uploaded = await apiResponseTo(page, 'POST', `/api/v1/tasks/${task.id}/attachments`, async () => {
          await page.keyboard.press('Enter');
          await (await chooser).setFiles(png);
        });
        expect(uploaded.status()).toBe(201);
      });

      const mine = lang === 'ko' ? '키보드로 쓴 댓글' : 'Written by keyboard';
      await test.step('a comment: Tab to the box → type → Tab → Enter', async () => {
        await tabTo(page, comments.getByRole('textbox', { name: t('comment:form.newLabel'), exact: true }), 60);
        await page.keyboard.type(mine);
        await page.keyboard.press('Tab');
        await expect(comments.getByRole('button', { name: t('comment:form.submit'), exact: true })).toBeFocused();
        const posted = await apiResponseTo(page, 'POST', commentsPath, () => page.keyboard.press('Enter'));
        expect(posted.status()).toBe(201);
        await expect(comments.getByRole('article').filter({ hasText: mine }), 'the new comment takes the focus').toBeFocused();
      });

      await test.step('a reply to the colleague: Tab to "reply" → Enter → type → Tab → Enter', async () => {
        const reply = lang === 'ko' ? '키보드로 쓴 답글' : 'A reply by keyboard';
        // The colleague's comment is older, so it comes before mine: back with Shift+Tab.
        const theirArticle = comments.getByRole('article').filter({ hasText: theirBody }).first();
        await shiftTabTo(page, theirArticle.getByRole('button', { name: t('comment:item.reply'), exact: true }).first(), 40);
        await page.keyboard.press('Enter');
        await expect(comments.getByRole('textbox', { name: t('comment:form.replyLabel'), exact: true })).toBeFocused();
        await page.keyboard.type(reply);
        await page.keyboard.press('Tab');
        await expect(comments.getByRole('button', { name: t('comment:form.replySubmit'), exact: true })).toBeFocused();
        const posted = await apiResponseTo(page, 'POST', commentsPath, () => page.keyboard.press('Enter'));
        expect(posted.status()).toBe(201);
        expect(await posted.json()).toMatchObject({ parentCommentId: theirs.id, body: reply });
        const thread = (await taskComments(page.request, task.id)).items.find((item) => item.id === theirs.id);
        expect(thread?.replies.map((item) => item.body)).toEqual([reply]);
      });
    },
  );

  test(
    'K-6 the user menu (arrows, Esc, Enter), the assignee combobox (arrows, Enter, Esc) and "mark as read" (Enter)',
    { tag: ['@NFR-082', '@NFR-083', '@SCR-09', '@SCR-16', '@SCR-17'] },
    async ({ page, newApi, t, lang }, testInfo) => {
      const { me, other, otherApi, project } = await seedTeam(page, newApi, lang, testInfo);
      const banner = page.getByRole('banner');

      await test.step('the user menu: Enter opens, ↓ ↓ ↑ walk, Esc closes back to its button, Enter follows an item', async () => {
        await page.goto('/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        const userMenu = banner.getByRole('button', { name: t('common:header.userMenu'), exact: true });
        const menu = page.getByRole('menu');
        const settings = menu.getByRole('menuitem', { name: t('common:header.accountSettings'), exact: true });
        const signOut = menu.getByRole('menuitem', { name: t('common:header.signOut'), exact: true });
        await tabTo(page, userMenu, 20);
        await page.keyboard.press('Enter');
        await expect(menu).toBeVisible();
        // Mantine moves the focus into the opened menu (its focus trap) — the arrows work from there.
        await expect.poll(() => focusInside(menu), { message: 'the focus moved into the menu' }).toBe(true);
        await page.keyboard.press('ArrowDown');
        await expect(settings).toBeFocused();
        await page.keyboard.press('ArrowDown');
        await expect(signOut).toBeFocused();
        await page.keyboard.press('ArrowUp');
        await expect(settings).toBeFocused();
        await page.keyboard.press('Escape');
        await expect(menu).toBeHidden();
        await expect(userMenu, 'Esc gives the focus back to the menu button').toBeFocused();
        await page.keyboard.press('Enter');
        await expect.poll(() => focusInside(menu), { message: 'the focus moved into the menu' }).toBe(true);
        await page.keyboard.press('ArrowDown');
        await expect(settings).toBeFocused();
        await page.keyboard.press('Enter');
        await expect(page).toHaveURL('/settings');
        await expect(h1(page, t('pages:settings.title'))).toBeVisible();
        // NFR-083: Mantine gives the focus back to the menu button 10 ms after the menu closed — a library's move, not
        // the user's; the new page's title still takes the focus (P8-FIX-F3 review c1-R1).
        await expect(h1(page, t('pages:settings.title')), 'the settings title has the focus').toBeFocused();
      });

      await test.step('the assignee combobox of a new task: ↓ opens, ↓ walks, Enter picks, Esc closes only the list', async () => {
        await page.goto(`/projects/${project.id}`);
        await expect(h1(page, project.name)).toBeVisible();
        await tabTo(page, page.getByRole('main').getByRole('button', { name: t('task:list.create'), exact: true }), 80);
        await page.keyboard.press('Enter');
        const dialog = page.getByRole('dialog', { name: t('task:form.createTitle') });
        await expect(dialog).toBeVisible();
        const titleBox = dialog.getByRole('textbox', { name: t('task:form.title'), exact: true });
        const assignee = dialog.getByRole('combobox', { name: t('task:form.assignee'), exact: true });
        // DEF-20261116-01: a settled dialog before the walk — its first field has the focus (the focus trap's initial
        // focus) and the assignee is enabled (the members came), so the walk is title → description → status → assignee
        // and does not pass the date inputs.
        await expect(titleBox, 'the dialog gives its first field the focus').toBeFocused();
        await expect(assignee, 'the assignee select is enabled once the members came').toBeEnabled();
        await tabToSettled(page, assignee, 30);
        await page.keyboard.press('ArrowDown');
        await expect(assignee).toHaveAttribute('aria-expanded', 'true');
        await expect(page.getByRole('listbox').getByRole('option').first()).toBeVisible();
        // The highlighted option is the one Enter picks: Mantine marks it `data-combobox-selected` in the same step as it
        // moves its index — after an ↓ inside the open list (the opening ↓ can run before the list exists).
        const highlighted = page.getByRole('listbox').locator('[data-combobox-selected]');
        let reached = false;
        for (let step = 0; step < 6 && !reached; step += 1) {
          await page.keyboard.press('ArrowDown');
          reached = ((await highlighted.textContent()) ?? '').includes(other.displayName);
        }
        expect(reached, 'the colleague is reached with ↓').toBe(true);
        // The combobox moves its option index in 0 ms timers when the list opens: Enter only after they ran.
        await settled(page);
        await expect(highlighted, 'the colleague is still the highlighted option').toContainText(other.displayName);
        await page.keyboard.press('Enter');
        // The option names the member and their email (src/features/tasks/member-options.ts).
        await expect(assignee).toHaveValue(startingWith(other.displayName));
        await page.keyboard.press('ArrowDown');
        await expect(assignee).toHaveAttribute('aria-expanded', 'true');
        await page.keyboard.press('Escape');
        await expect(page.getByRole('listbox')).toBeHidden();
        await expect(dialog, 'Esc closed the list, not the dialog').toBeVisible();
        await expect(assignee).toBeFocused();
        // A closing dialog is still visible during its transition, but closing resets the form at once: the picked
        // colleague stays only while the dialog stays open.
        await settled(page);
        await expect(assignee, 'Esc kept the dialog and its form (the colleague is still picked)').toHaveValue(
          startingWith(other.displayName),
        );
        await expect(dialog, 'the dialog is still open once the page settled').toBeVisible();
        await tabToSettled(page, titleBox, 30);
        const title = lang === 'ko' ? '키보드로 맡긴 업무' : 'Assigned by keyboard';
        await page.keyboard.type(title);
        const submit = dialog.getByRole('button', { name: t('task:form.submit'), exact: true });
        await tabToSettled(page, submit, 40);
        // DEF-20261116-01: the Tab out of the due date is re-checked by the focus trap in a 0 ms timer; Enter only once
        // that ran and "Create" still has the focus (the Enter of the failure reached "Cancel").
        await settled(page);
        await expect(submit, 'the focus trap left the focus on "Create"').toBeFocused();
        await expect(titleBox, 'the typed title is still there').toHaveValue(title);
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${project.id}/tasks`, () =>
          page.keyboard.press('Enter'),
        );
        expect(created.status()).toBe(201);
        expect(await created.json()).toMatchObject({ title, assigneeId: other.id });
      });

      await test.step('"mark as read": Tab to it → Enter', async () => {
        await createTask(otherApi, project.id, { title: lang === 'ko' ? '알림 키보드' : 'Notice by keyboard', assigneeId: me.id });
        expect(await unreadNotificationCount(page.request)).toBe(1);
        const [unread] = await notifications(page.request, { unreadOnly: true });
        await page.goto('/notifications');
        await expect(h1(page, t('pages:notifications.title'))).toBeVisible();
        const markRead = page.getByRole('main').getByRole('button', { name: startingWith(t('notification:markRead')) });
        await tabTo(page, markRead, 60);
        const read = await apiResponseTo(page, 'POST', `/api/v1/notifications/${unread?.id ?? ''}/read`, () =>
          page.keyboard.press('Enter'),
        );
        expect(read.status()).toBe(204);
        expect(await unreadNotificationCount(page.request)).toBe(0);
      });
    },
  );

  test(
    'K-6 the language: Tab to the header\'s language select → typing "E" switches Korean to English and saves it (FR-323)',
    { tag: ['@NFR-082', '@SCR-17'] },
    async ({ page }, testInfo) => {
      // The account is Korean in both projects, so the switch starts from Korean here too. English → Korean by keyboard
      // is not automatable in this browser (see the §11 record): macOS Chromium opens its own popup on the arrows,
      // and typed Hangul is inserted text, not a key the select's type-ahead sees.
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('p8k', testInfo, 'Language');
      await register(page.request, account, { locale: 'ko', timeZone });
      await page.goto('/');
      await expect(h1(page, translate('ko', 'pages:dashboard.title'))).toBeVisible();
      await expect(page.locator('html')).toHaveAttribute('lang', 'ko');
      const select = page.getByRole('banner').getByRole('combobox', { name: translate('ko', 'common:language.label') });
      await tabTo(page, select, 20);
      const saved = await apiResponseTo(page, 'PATCH', '/api/v1/auth/me', () => page.keyboard.type('E'));
      expect(saved.status()).toBe(200);
      await expect(page.locator('html')).toHaveAttribute('lang', 'en');
      await expect(h1(page, translate('en', 'pages:dashboard.title'))).toBeVisible();
      expect((await currentUser(page.request)).locale).toBe('en');
    },
  );

  test(
    'K-7 the focus is shown: every control Tab reaches is :focus-visible and looks different while focused',
    { tag: ['@NFR-083'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const skip = page.getByRole('link', { name: t('common:skipToContent') });
      await page.goto('/login');
      await expect(h1(page, t('pages:login.title'))).toBeVisible();
      const signedOut = await focusNotShown(page, skip, 30);
      const account = newAccount('p8k', testInfo, lang === 'ko' ? '포커스' : 'Focus');
      const me = await register(page.request, account, { locale: lang, timeZone });
      const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
      await createTask(page.request, personal?.id ?? '', { title: named(lang, '포커스 표시', 'Focus ring', account.suffix) });
      await page.goto(`/projects/${personal?.id ?? ''}`);
      await expect(h1(page, personal?.name ?? '')).toBeVisible();
      const signedIn = await focusNotShown(page, skip, 100);
      testInfo.annotations.push({
        type: 'K-7',
        description:
          `one full Tab cycle each — controls reached: sign-in ${signedOut.reached} (${signedOut.presses} Tab presses; ` +
          `${signedOut.end ?? 'did not come round'}), project overview ${signedIn.reached} (${signedIn.presses} Tab ` +
          `presses; ${signedIn.end ?? 'did not come round'})`,
      });
      expect(signedOut.reached + signedIn.reached, 'controls reached by Tab').toBeGreaterThanOrEqual(30);
      expect([...signedOut.problems, ...signedIn.problems], 'controls whose focus is not shown (NFR-083)').toEqual([]);
    },
  );

  test(
    'K-8 the first Tab is the skip link, and Enter on it moves the focus to the main content — signed out and in',
    { tag: ['@NFR-083'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const skip = page.getByRole('link', { name: t('common:skipToContent') });
      for (const signedIn of [false, true]) {
        if (signedIn) {
          await register(page.request, newAccount('p8k', testInfo, lang === 'ko' ? '건너뛰기' : 'Skip'), { locale: lang, timeZone });
        }
        const address = signedIn ? '/' : '/login';
        await page.goto(address);
        await expect(h1(page, t(signedIn ? 'pages:dashboard.title' : 'pages:login.title'))).toBeVisible();
        await page.keyboard.press('Tab');
        await expect(skip, 'the first Tab').toBeFocused();
        await expect(skip, 'shown while focused').toBeInViewport();
        await page.keyboard.press('Enter');
        await expect(page.getByRole('main'), 'Enter moves the focus to the main content').toBeFocused();
        await expect(page).toHaveURL(address);
      }
    },
  );

  test(
    'K-8 a route change moves the focus to the new page\'s title (h1)',
    { tag: ['@NFR-083'] },
    async ({ page, t, lang, watch }, testInfo) => {
      // The root route moves the focus on a change of page (`src/app/router/route-focus.ts` — DEF-20261113-05 fixed by
      // P8-FIX-F1); the first load leaves it alone (the skip link test above).
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      await register(page.request, newAccount('p8k', testInfo, lang === 'ko' ? '이동' : 'Route'), { locale: lang, timeZone });
      await page.goto('/');
      await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
      const link = page.getByRole('navigation', { name: t('nav:label') }).getByRole('link', { name: t('nav:items.myTasks'), exact: true });
      await tabTo(page, link, 20);
      await page.keyboard.press('Enter');
      await expect(page).toHaveURL('/my-tasks');
      const title = h1(page, t('pages:myTasks.title'));
      await expect(title, 'the new page is shown').toBeVisible();
      expect(watch.report(), 'automatic E2E checks').toEqual([]);
      await expect(title, 'the new page\'s title has the focus').toBeFocused();
      const ringShown = (heading: Locator) => heading.evaluate((element: unknown) => (element as { matches(selector: string): boolean }).matches(':focus-visible'));
      expect(await ringShown(title), 'the title shows the focus (:focus-visible — reached by keyboard)').toBe(true);
      // Back to the previous page counts like following a link.
      await page.goBack();
      await expect(page).toHaveURL('/');
      await expect(h1(page, t('pages:dashboard.title')), 'back: the previous page\'s title has the focus').toBeFocused();
    },
  );
});

/**
 * K-9 (WBS-13, AC-391): the list's WBS tree (D-132) by keyboard — one Tab stop for the grid, then its keys only. The
 * gantt's ← → on a summary bar are E2E-08's (`e2e-08-gantt-schedule.spec.ts`, the summary step) and not repeated here.
 */
test.describe('WBS-13 the list tree by keyboard (K-9 — AC-391, D-132)', () => {
  test(
    'K-9 the list tree: ↑ ↓ Home End go between rows, → ← expand, collapse and go to the parent, Alt+Shift+arrows move a task, Enter opens it',
    { tag: ['@NFR-082', '@AC-391', '@SCR-09'] },
    async ({ page, t, lang }, testInfo) => {
      const timeZone = testInfo.project.use.timezoneId ?? 'Asia/Seoul';
      const account = newAccount('p8k', testInfo, lang === 'ko' ? '트리' : 'Tree');
      const me = await register(page.request, account, { locale: lang, timeZone });
      const [personal] = await workspaceProjects(page.request, me.personalWorkspaceId);
      const projectId = personal?.id ?? '';
      const titled = (ko: string, en: string) => named(lang, ko, en, account.suffix);
      // 1 plan · 1.1 design · 1.1.1 sketch · 1.2 build · 2 release (WBS order — created in this order per parent).
      const plan = await createTask(page.request, projectId, { title: titled('계획', 'Plan') });
      const release = await createTask(page.request, projectId, { title: titled('출시', 'Release') });
      const design = await createTask(page.request, projectId, { title: titled('설계', 'Design'), parentTaskId: plan.id });
      const build = await createTask(page.request, projectId, { title: titled('구현', 'Build'), parentTaskId: plan.id });
      const sketch = await createTask(page.request, projectId, { title: titled('스케치', 'Sketch'), parentTaskId: design.id });
      await page.goto(`/projects/${projectId}/list`);
      await expect(h1(page, t('pages:projectTaskList.title'))).toBeVisible();
      const grid = page.getByRole('treegrid', { name: t('task:tree.caption') });
      const row = (task: Task) => grid.locator(`tr[data-task-id="${task.id}"]`);
      const code = (task: Task) => row(task).getByRole('gridcell').first();
      await expect(grid.getByRole('row').filter({ has: page.getByRole('rowheader') })).toHaveCount(5);
      await expect(code(sketch)).toHaveText('1.1.1');
      await expect(row(sketch)).toHaveAttribute('aria-level', '3');
      const press = async (key: string, focused: Task, why: string) => {
        await page.keyboard.press(key);
        await expect(row(focused), `${key}: ${why}`).toBeFocused();
      };

      await test.step('one Tab stop, then ↑ ↓ Home End between the rows', async () => {
        await tabTo(page, row(plan), 80);
        await press('ArrowDown', design, 'the next row');
        await press('ArrowDown', sketch, 'the next row, a level deeper');
        await press('ArrowDown', build, 'the next row, back a level');
        await press('ArrowDown', release, 'the last row');
        await press('ArrowDown', release, 'nothing after the last row');
        await press('ArrowUp', build, 'the row before');
        await press('Home', plan, 'the first row');
        await press('End', release, 'the last row');
        await press('Home', plan, 'the first row again');
      });

      await test.step('→ ← expand and collapse, go to the first child and to the parent', async () => {
        await press('ArrowRight', design, 'an expanded row goes to its first child');
        await expect(row(design)).toHaveAttribute('aria-expanded', 'true');
        await press('ArrowLeft', design, 'an expanded row collapses and keeps the focus');
        await expect(row(design)).toHaveAttribute('aria-expanded', 'false');
        await expect(row(sketch), 'a collapsed row\'s children are not shown').toHaveCount(0);
        await press('ArrowDown', build, 'the collapsed children are skipped');
        await press('ArrowUp', design, 'the row before');
        await press('ArrowLeft', plan, 'a collapsed row goes to its parent');
        await press('ArrowDown', design, 'the next row');
        await press('ArrowRight', design, 'a collapsed row expands and keeps the focus');
        await expect(row(design)).toHaveAttribute('aria-expanded', 'true');
        await press('ArrowRight', sketch, 'then to its first child');
        await press('ArrowRight', sketch, 'a leaf has nothing to expand');
        await press('ArrowLeft', design, 'a leaf goes to its parent');
      });

      await test.step('Alt+Shift+arrows move the focused task (D-132) and keep the focus on it', async () => {
        // The grid's polite live region (`TaskTreeGrid` — a status of its own, next to the refusal alert).
        const announced = page.locator('.tf-tree-moves');
        // A move stays pending until every view has reloaded (`use-tree-moves` — a key pressed before that is refused
        // as "busy"), so the next key waits for the reloaded tree and for no API request left in flight.
        const inFlight = new Set<Request>();
        const isApi = (request: Request) => new URL(request.url()).pathname.startsWith('/api/');
        const finished = (request: Request) => inFlight.delete(request);
        page.on('request', (request) => {
          if (isApi(request)) {
            inFlight.add(request);
          }
        });
        page.on('requestfinished', finished);
        page.on('requestfailed', finished);
        const treePath = `/api/v1/projects/${projectId}/task-tree`;
        const move = async (key: string, parent: Task, expected: string) => {
          const reloaded = page.waitForResponse(
            (response) => response.request().method() === 'GET' && new URL(response.url()).pathname === treePath,
          );
          const moved = await apiResponseTo(page, 'POST', `/api/v1/tasks/${build.id}/move`, () => page.keyboard.press(key));
          expect(moved.status(), key).toBe(200);
          await expect(code(build), `${key}: the new WBS code`).toHaveText(expected);
          await expect(row(build), `${key}: the moved task keeps the focus`).toBeFocused();
          await expect(announced, `${key}: announced`).toContainText(
            t('task:tree.move.movedUnder', { title: build.title, parent: parent.title, code: expected }),
          );
          await reloaded;
          await expect.poll(() => inFlight.size, { message: `${key}: every view reloaded` }).toBe(0);
          await settled(page);
          await expect(row(build), `${key}: the focus is still on the moved task once it has settled`).toBeFocused();
        };
        await press('ArrowDown', sketch, 'the next row');
        await press('ArrowDown', build, 'the next row');
        await move('Alt+Shift+ArrowUp', plan, '1.1');
        await expect(code(design), 'the sibling it passed').toHaveText('1.2');
        await move('Alt+Shift+ArrowDown', plan, '1.2');
        await expect(code(design)).toHaveText('1.1');
        await move('Alt+Shift+ArrowRight', design, '1.1.2');
        await expect(row(build)).toHaveAttribute('aria-level', '3');
        await move('Alt+Shift+ArrowLeft', plan, '1.2');
        await expect(row(build)).toHaveAttribute('aria-level', '2');
        expect((await getTask(page.request, build.id)).parentTaskId, 'the API agrees').toBe(plan.id);
      });

      await test.step('Enter opens the focused task', async () => {
        await page.keyboard.press('Enter');
        await expect(page).toHaveURL(`/tasks/${build.id}`);
        await expect(h1(page, build.title)).toBeVisible();
      });
    },
  );
});
