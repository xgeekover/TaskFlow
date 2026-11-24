/**
 * E2E-14 colour scheme (D-121): dark by default, a menu of exactly 다크 / 라이트 / 시스템 (Dark / Light / System) in the
 * auth screens' header and the signed-in header, applied at once, remembered in this browser only, set before the first
 * paint; the brand bar of the TaskFlow mark (D-122) takes the scheme's `--tf-brand` in both headers. Runs in both
 * projects; each test sets the stored scheme itself (the `en` project starts with light stored, playwright.config.ts).
 */
import type { Locator, Page, Route } from '@playwright/test';

import { COLOR_SCHEME_STORAGE_KEY } from '../src/app/providers/color-scheme-config';
import { newAccount, register } from './support/api';
import { checkScreen, expect, test, type Translate } from './support/fixtures';
import { tabTo } from './support/ui';

const ATTRIBUTE = 'data-mantine-color-scheme';
/** Mantine 9.7.3 indigo.3 / indigo.7 — the focus ring in dark / light (providers/theme.ts `--tf-focus-ring`). */
const DARK_RING = 'rgb(145, 167, 255)';
const LIGHT_RING = 'rgb(66, 99, 235)';
/**
 * Mantine 9.7.3 indigo.4 / indigo.7 — the brand bar of the TaskFlow mark in dark / light (providers/theme.ts
 * `--tf-brand`, D-122). jsdom cannot resolve `var()`, so only the browser proves the bar takes the token.
 */
const DARK_BRAND = 'rgb(116, 143, 252)';
const LIGHT_BRAND = 'rgb(66, 99, 235)';
/** The app's module entry: the dev server's source module or the build's bundle (`npm run e2e:preview`). */
const ENTRY_SCRIPT = /\/(src\/main\.tsx|assets\/index-[\w-]+\.js)(\?.*)?$/;

/** The page's `localStorage`, typed without the DOM library (the E2E code runs in Node; these callbacks in the page). */
interface PageStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}
type PageGlobals = {
  localStorage: PageStorage;
  getComputedStyle(element: unknown): { outlineColor: string; fill: string };
};

const h1 = (page: Page, name: string) => page.getByRole('heading', { level: 1, name });
const html = (page: Page) => page.locator('html');

function themeButton(page: Page, t: Translate): Locator {
  return page.getByRole('banner').getByRole('button', { name: t('common:colorScheme.label'), exact: true });
}

/** The computed fill of the brand bar (the mark's third bar) inside the banner's `TaskFlow` link (D-122). */
function brandBarFill(page: Page, t: Translate): Promise<string> {
  return page
    .getByRole('banner')
    .getByRole('link', { name: t('common:appName'), exact: true })
    .locator('svg rect')
    .nth(2)
    .evaluate((element) => (globalThis as unknown as PageGlobals).getComputedStyle(element).fill);
}

function choiceNames(t: Translate): string[] {
  return [t('common:colorScheme.dark'), t('common:colorScheme.light'), t('common:colorScheme.system')];
}

/** What this browser has stored (null: nothing). */
async function storedScheme(page: Page): Promise<string | null> {
  return page.evaluate((key) => (globalThis as unknown as PageGlobals).localStorage.getItem(key), COLOR_SCHEME_STORAGE_KEY);
}

/** This browser without a stored scheme (the language choice stays), then `path` loaded afresh. */
async function withoutStoredScheme(page: Page, path: string): Promise<void> {
  await page.goto(path);
  await page.evaluate((key) => (globalThis as unknown as PageGlobals).localStorage.removeItem(key), COLOR_SCHEME_STORAGE_KEY);
  await page.reload();
}

/** Opens the theme menu by mouse and checks its three items in order, `checked` the only aria-checked one. */
async function openAndCheckMenu(page: Page, t: Translate, checked: 0 | 1 | 2): Promise<Locator> {
  await themeButton(page, t).click();
  const menu = page.getByRole('menu');
  await expect(menu).toBeVisible();
  const items = menu.getByRole('menuitemradio');
  await expect(items).toHaveText(choiceNames(t));
  for (let index = 0; index < 3; index += 1) {
    await expect(items.nth(index)).toHaveAttribute('aria-checked', String(index === checked));
  }
  return menu;
}

async function choose(page: Page, t: Translate, index: 0 | 1 | 2): Promise<void> {
  await page.getByRole('menu').getByRole('menuitemradio', { name: choiceNames(t)[index], exact: true }).click();
  await expect(page.getByRole('menu')).toBeHidden();
}

test.describe('E2E-14 colour scheme (D-121)', () => {
  test(
    'E2E-14 dark by default on the sign-in screen and signed in; the menu holds exactly Dark, Light, System',
    { tag: ['@E2E-14', '@D-121'] },
    async ({ page, t, lang }, testInfo) => {
      await test.step('sign-in screen, nothing stored: dark, the menu next to the language select', async () => {
        await withoutStoredScheme(page, '/login');
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'dark');
        await expect(page.getByRole('banner').getByRole('combobox', { name: t('common:language.label') })).toBeVisible();
        await expect(themeButton(page, t)).toHaveAttribute('aria-haspopup', 'menu');
        await expect.poll(() => brandBarFill(page, t), { message: 'the brand bar above the card, dark (D-122)' }).toBe(DARK_BRAND);
        await openAndCheckMenu(page, t, 0);
        await checkScreen(page, `SCR-01 theme menu open, dark (${lang})`);
        await page.keyboard.press('Escape');
        await expect(page.getByRole('menu')).toBeHidden();
        expect(await storedScheme(page), 'looking at the menu stores nothing').toBeNull();
      });

      await test.step('signed in: dark, the menu in the header next to the language select', async () => {
        const account = newAccount('14', testInfo, lang === 'ko' ? '테마' : 'Theme');
        await register(page.request, account, { locale: lang, timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul' });
        await page.goto('/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'dark');
        await expect(page.getByRole('banner').getByRole('combobox', { name: t('common:language.label') })).toBeVisible();
        await expect.poll(() => brandBarFill(page, t), { message: 'the brand bar in the header, dark (D-122)' }).toBe(DARK_BRAND);
        await openAndCheckMenu(page, t, 0);
        await checkScreen(page, `SCR-04 theme menu open, dark (${lang})`);
      });
    },
  );

  test(
    'E2E-14 a choice applies at once and stays across a reload, a second page and signing out and in; never sent to the API',
    { tag: ['@E2E-14', '@D-121'] },
    async ({ page, t, lang }, testInfo) => {
      const account = newAccount('14', testInfo, lang === 'ko' ? '선택' : 'Choice');
      await register(page.request, account, { locale: lang, timeZone: testInfo.project.use.timezoneId ?? 'Asia/Seoul' });
      // Only whether an API request mentions the scheme is kept — never a request's body (it may hold a password).
      const apiMentions: string[] = [];
      page.on('request', (request) => {
        const url = new URL(request.url());
        const text = `${url.pathname}${url.search} ${request.postData() ?? ''}`;
        if (url.pathname.startsWith('/api/') && /color-?scheme|"auto"|taskflow\.color/i.test(text)) {
          apiMentions.push(`${request.method()} ${url.pathname}`);
        }
      });

      await test.step('Light: applied and stored without a reload', async () => {
        await withoutStoredScheme(page, '/');
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        await openAndCheckMenu(page, t, 0);
        await choose(page, t, 1);
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
        expect(await storedScheme(page)).toBe('light');
        await expect.poll(() => brandBarFill(page, t), { message: 'the brand bar in the header, light (D-122)' }).toBe(LIGHT_BRAND);
        await openAndCheckMenu(page, t, 1);
        await checkScreen(page, `SCR-04 theme menu open, light (${lang})`);
        await page.keyboard.press('Escape');
      });

      await test.step('after a reload and in a second page of this browser', async () => {
        await page.reload();
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
        const second = await page.context().newPage();
        await second.goto('/');
        await expect(h1(second, t('pages:dashboard.title'))).toBeVisible();
        await expect(html(second)).toHaveAttribute(ATTRIBUTE, 'light');
        await second.close();
      });

      await test.step('after signing out and back in', async () => {
        const banner = page.getByRole('banner');
        await banner.getByRole('button', { name: t('common:header.userMenu'), exact: true }).click();
        await page.getByRole('menuitem', { name: t('common:header.signOut'), exact: true }).click();
        await expect(h1(page, t('pages:login.title'))).toBeVisible();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
        await expect.poll(() => brandBarFill(page, t), { message: 'the brand bar above the card, light (D-122)' }).toBe(LIGHT_BRAND);
        await page.getByRole('textbox', { name: t('auth:fields.email'), exact: true }).fill(account.email);
        await page.getByRole('textbox', { name: t('auth:fields.password'), exact: true }).fill(account.password);
        await page.getByRole('button', { name: t('auth:login.submit'), exact: true }).click();
        await expect(h1(page, t('pages:dashboard.title'))).toBeVisible();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
      });

      await test.step('Dark, then System: "auto" stored, the OS scheme shown and followed while the page is open', async () => {
        await openAndCheckMenu(page, t, 1);
        await choose(page, t, 0);
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'dark');
        expect(await storedScheme(page)).toBe('dark');

        await page.emulateMedia({ colorScheme: 'light' });
        await openAndCheckMenu(page, t, 0);
        await choose(page, t, 2);
        expect(await storedScheme(page)).toBe('auto');
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
        await page.emulateMedia({ colorScheme: 'dark' });
        await expect(html(page), 'the OS turned dark while the page is open').toHaveAttribute(ATTRIBUTE, 'dark');
        await page.emulateMedia({ colorScheme: 'light' });
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
        await openAndCheckMenu(page, t, 2);
        await page.keyboard.press('Escape');
      });

      expect(apiMentions, 'no API request carries the colour scheme (browser only)').toEqual([]);
    },
  );

  test(
    'E2E-14 no flash: with the app module held, <html> already carries the stored scheme',
    { tag: ['@E2E-14', '@D-121'] },
    async ({ openPage, t }) => {
      const cases: { stored: string | null; os: 'light' | 'dark'; expected: 'light' | 'dark' }[] = [
        { stored: null, os: 'light', expected: 'dark' },
        { stored: 'light', os: 'dark', expected: 'light' },
        { stored: 'auto', os: 'light', expected: 'light' },
        { stored: 'auto', os: 'dark', expected: 'dark' },
      ];
      for (const { stored, os, expected } of cases) {
        await test.step(`stored ${stored ?? 'nothing'}, OS ${os} → ${expected} before the app runs`, async () => {
          const page = await openPage();
          await page.addInitScript(
            ([key, value]) => {
              const { localStorage } = globalThis as unknown as PageGlobals;
              if (value === null) localStorage.removeItem(key);
              else localStorage.setItem(key, value);
            },
            [COLOR_SCHEME_STORAGE_KEY, stored] as const,
          );
          await page.emulateMedia({ colorScheme: os });
          let release: () => void = () => undefined;
          const gate = new Promise<void>((resolve) => {
            release = resolve;
          });
          let held = 0;
          await page.route(ENTRY_SCRIPT, async (route: Route) => {
            held += 1;
            await gate;
            await route.continue();
          });

          await page.goto('/login', { waitUntil: 'commit' });
          await expect.poll(() => held, { message: 'the app module is being held' }).toBeGreaterThan(0);
          await expect(html(page)).toHaveAttribute(ATTRIBUTE, expected);
          await expect(page.locator('#root > *'), 'nothing of the app rendered yet').toHaveCount(0);

          release();
          await expect(h1(page, t('pages:login.title'))).toBeVisible();
          await expect(html(page)).toHaveAttribute(ATTRIBUTE, expected);
        });
      }
    },
  );

  test(
    'E2E-14 keyboard: Tab to the button, Enter / Space / ArrowDown open, arrows walk, Enter picks, Esc returns; ring visible',
    { tag: ['@E2E-14', '@D-121', '@NFR-082', '@NFR-083'] },
    async ({ page, t }) => {
      await withoutStoredScheme(page, '/login');
      await expect(h1(page, t('pages:login.title'))).toBeVisible();
      const button = themeButton(page, t);
      const menu = page.getByRole('menu');
      const item = (name: string) => menu.getByRole('menuitemradio', { name, exact: true });
      const dark = item(t('common:colorScheme.dark'));
      const light = item(t('common:colorScheme.light'));
      const system = item(t('common:colorScheme.system'));
      const ring = () =>
        button.evaluate((element) => (globalThis as unknown as PageGlobals).getComputedStyle(element).outlineColor);

      await test.step('Tab reaches the button; its ring is indigo.3 in dark', async () => {
        await tabTo(page, button, 6);
        await expect.poll(ring, { message: 'the dark focus ring (D-121, at least 3:1)' }).toBe(DARK_RING);
      });

      await test.step('Enter opens on the checked item; ↓ ↓ ↑ walk; Enter picks Light and closes', async () => {
        await page.keyboard.press('Enter');
        await expect(menu).toBeVisible();
        await expect(dark).toBeFocused();
        await page.keyboard.press('ArrowDown');
        await expect(light).toBeFocused();
        await page.keyboard.press('ArrowDown');
        await expect(system).toBeFocused();
        await page.keyboard.press('ArrowUp');
        await expect(light).toBeFocused();
        await page.keyboard.press('Enter');
        await expect(menu).toBeHidden();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
        await expect(button).toBeFocused();
      });

      await test.step('Space opens, Esc closes back to the button without a change; ArrowDown opens too', async () => {
        await page.keyboard.press('Space');
        await expect(menu).toBeVisible();
        await expect(light, 'the menu opens on the checked item').toBeFocused();
        await page.keyboard.press('Escape');
        await expect(menu).toBeHidden();
        await expect(button).toBeFocused();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');

        await page.keyboard.press('ArrowDown');
        await expect(menu).toBeVisible();
        await expect(light).toBeFocused();
        await page.keyboard.press('ArrowUp');
        await expect(dark).toBeFocused();
        await page.keyboard.press('Enter');
        await expect(menu).toBeHidden();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'dark');
        await expect(button, 'the next step presses Enter on the button').toBeFocused();
      });

      await test.step('the ring in light is the primary filled colour, as before the dark scheme', async () => {
        await page.keyboard.press('Enter');
        await expect(menu).toBeVisible();
        await light.click();
        await expect(html(page)).toHaveAttribute(ATTRIBUTE, 'light');
        // DEF-20261124-01: Mantine 9.7.3 (useFocusReturn) gives the focus back to the button in a 10 ms timer after
        // the menu closes, and any Tab keydown (Shift+Tab too) cancels that timer. A Shift+Tab sent right after the
        // click left the focus in the closing menu, so the Tab did not come back to the button. Wait for the menu to
        // go and the focus to return first. That return is scripted after a mouse pick; the ring checked below comes
        // from the keyboard walk away and back (`:focus-visible`), each press checked before the next.
        await expect(menu).toBeHidden();
        await expect(button, 'the focus is back on the button after the mouse pick').toBeFocused();
        await page.keyboard.press('Shift+Tab');
        await expect(button, 'Shift+Tab left the button').not.toBeFocused();
        await page.keyboard.press('Tab');
        await expect(button).toBeFocused();
        await expect.poll(ring, { message: 'the light focus ring' }).toBe(LIGHT_RING);
      });
    },
  );
});
