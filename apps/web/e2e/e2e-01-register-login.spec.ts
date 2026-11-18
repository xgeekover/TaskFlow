/**
 * E2E-01 회원가입 및 로그인 (testing-strategy §5.4) — AC-301, AC-304, AC-306, plus the password reset request (AC-309,
 * outside the 13 required flows). Runs in Korean and, tagged `@en`, in English with a New York browser time zone.
 */
import type { Page } from '@playwright/test';

import { apiGetProblem, currentUser, newAccount, register, workspaceMembers, workspaces } from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import { intlLocale } from './support/i18n';
import { mailTo, readMail, redactToken } from './support/mail';

/**
 * The run mode decides the cookie names (P8-T26, D-100). A full-stack run (`E2E_BASE_URL` set without
 * `E2E_STACK=e2e` — the production profile behind nginx, P8-T15) gets the `__Host-` names; the E2E launcher's API
 * (development/test profile — also behind the preview server, `E2E_STACK=e2e`, e2e/support/run-preview.ts) the plain
 * names. Exactly one name per mode: never "either".
 */
const PRODUCTION_PROFILE = Boolean(process.env['E2E_BASE_URL']) && process.env['E2E_STACK'] !== 'e2e';

/** D-012: the session cookie name of this run mode. Its value is a session id — compared, never printed. */
const SESSION_COOKIE = PRODUCTION_PROFILE ? '__Host-TASKFLOW_SESSION' : 'TASKFLOW_SESSION';

/** A pattern matching `text` anywhere (an accessible description joins the hint and the error message). */
function containing(text: string): RegExp {
  return new RegExp(text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
}

async function sessionCookie(page: Page) {
  return (await page.context().cookies()).find((cookie) => cookie.name === SESSION_COOKIE);
}

test.describe('E2E-01 registration and sign-in', () => {
  test(
    'E2E-01 registers, lands signed in in the personal workspace, signs out and signs back in',
    { tag: ['@E2E-01', '@en', '@AC-301', '@AC-304', '@AC-306'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const account = newAccount('01', testInfo, lang === 'ko' ? '가입자' : 'Signup');
      // The registration screen sends the browser's zone (RegisterRequest.timeZone): the project's `timezoneId`.
      const timeZone = testInfo.project.use.timezoneId ?? '';
      const switcher = page.getByRole('combobox', { name: t('workspace:switcher.label') });
      const email = page.getByRole('textbox', { name: t('auth:fields.email'), exact: true });
      const password = page.getByRole('textbox', { name: t('auth:fields.password'), exact: true });

      await test.step('register', async () => {
        await page.goto('/register');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:register.title') })).toBeVisible();
        await expect(page.locator('html')).toHaveAttribute('lang', lang);
        await checkScreen(page, 'register');
        // Capitals on purpose: the server stores the normalised, lower-case address (AC-301).
        await email.fill(account.email.toUpperCase());
        await page.getByRole('textbox', { name: t('auth:fields.displayName'), exact: true }).fill(account.displayName);
        await password.fill(account.password);
        await page.getByRole('textbox', { name: t('auth:fields.passwordConfirm'), exact: true }).fill(account.password);
        // The account language is the screen language (FR-322).
        await expect(page.getByRole('combobox', { name: t('auth:fields.accountLanguage') })).toHaveValue(lang);
        await page.getByRole('button', { name: t('auth:register.submit'), exact: true }).click();
      });

      const me =
        await test.step('registration signs in and opens the dashboard in the personal workspace', async () => {
          await expect(page).toHaveURL('/');
          await expect(page.getByRole('heading', { level: 1, name: t('pages:dashboard.title') })).toBeVisible();
          await expect(switcher).toHaveValue(t('workspace:personalName'));

          const user = await currentUser(page.request);
          expect(user).toMatchObject({
            email: account.email,
            displayName: account.displayName,
            locale: lang,
            timeZone,
          });
          expect(await workspaces(page.request)).toEqual([
            expect.objectContaining({
              id: user.personalWorkspaceId,
              type: 'PERSONAL',
              myRole: 'OWNER',
              memberCount: 1,
            }),
          ]);
          const session = await sessionCookie(page);
          expect({ httpOnly: session?.httpOnly, sameSite: session?.sameSite }, 'session cookie flags').toEqual({
            httpOnly: true,
            sameSite: 'Lax',
          });
          return { user, sessionId: session?.value };
        });

      await test.step('sign out from the user menu', async () => {
        await page.getByRole('button', { name: t('common:header.userMenu') }).click();
        const menu = page.getByRole('menu');
        await expect(menu).toContainText(account.displayName);
        await expect(menu).toContainText(account.email);
        await menu.getByRole('menuitem', { name: t('common:header.signOut') }).click();

        await expect(page).toHaveURL('/login');
        await expect(page.getByRole('status').filter({ hasText: t('auth:notice.signedOut') })).toBeVisible();
        expect((await apiGetProblem(page.request, '/auth/me', 401)).code).toBe('AUTHENTICATION_REQUIRED');
      });

      await test.step('a protected page sends a signed-out visitor to sign in first', async () => {
        await page.goto('/workspaces');
        await expect(page).toHaveURL('/login?returnTo=%2Fworkspaces');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:login.title') })).toBeVisible();
      });

      await test.step('a wrong password and an unknown email get the same answer', async () => {
        watch.allowApiError('POST', /^\/api\/v1\/auth\/login$/, 401);
        const submit = page.getByRole('button', { name: t('auth:login.submit'), exact: true });
        const signIn = async (address: string, secret: string) => {
          const answer = page.waitForResponse(
            (r) => r.request().method() === 'POST' && r.url().endsWith('/api/v1/auth/login'),
          );
          await email.fill(address);
          await password.fill(secret);
          await submit.click();
          const response = await answer;
          expect(response.status()).toBe(401);
          // `traceId` and `instance` differ per request; everything else must not tell the two cases apart (AC-304).
          const body = (await response.json()) as Record<string, unknown>;
          return Object.fromEntries(Object.entries(body).filter(([key]) => key !== 'traceId' && key !== 'instance'));
        };

        const wrongPassword = await signIn(account.email, `${account.password}-wrong`);
        const alert = page.getByRole('alert').filter({ hasText: t('apiErrors:code.INVALID_CREDENTIALS') });
        await expect(alert).toBeVisible();
        await checkScreen(page, 'login with an error');
        const unknownEmail = await signIn(`unknown-${account.email}`, account.password);
        await expect(alert).toBeVisible();
        expect(unknownEmail).toEqual(wrongPassword);
        expect(wrongPassword['code']).toBe('INVALID_CREDENTIALS');
      });

      await test.step('signing in returns to the page that asked for it, with a new session', async () => {
        await email.fill(account.email);
        await password.fill(account.password);
        await page.getByRole('button', { name: t('auth:login.submit'), exact: true }).click();
        await expect(page).toHaveURL('/workspaces');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:workspaces.title') })).toBeVisible();
        const session = await sessionCookie(page);
        expect(session?.httpOnly, 'session cookie is HttpOnly').toBe(true);
        expect(session !== undefined && session.value !== me.sessionId, 'a new session id after signing in').toBe(true);
      });

      await test.step('the session survives a reload', async () => {
        await page.reload();
        await expect(page.getByRole('heading', { level: 1, name: t('pages:workspaces.title') })).toBeVisible();
        await expect(switcher).toHaveValue(t('workspace:personalName'));
        await page.getByRole('button', { name: t('common:header.userMenu') }).click();
        await expect(page.getByRole('menu')).toContainText(account.displayName);
        await page.keyboard.press('Escape');
        await expect(page.getByRole('menu')).toBeHidden();
      });

      await test.step('times are shown in the account time zone', async () => {
        await page.goto('/settings');
        await expect(page.getByRole('combobox', { name: t('settings:profile.timeZone') })).toHaveValue(timeZone);

        // When I joined my personal workspace: the API's UTC instant, shown in my zone and language (D-007, FR-324).
        await page.goto(`/workspaces/${me.user.personalWorkspaceId}`);
        const [membership] = await workspaceMembers(page.request, me.user.personalWorkspaceId);
        const expected = await page.evaluate(
          ({ instant, zone, locale }) =>
            new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short', timeZone: zone }).format(
              new Date(instant),
            ),
          { instant: membership?.joinedAt ?? '', zone: timeZone, locale: intlLocale(lang) },
        );
        const myRow = page.getByRole('row').filter({ hasText: account.email });
        await expect(myRow.getByRole('cell').last()).toHaveText(expected);
      });
    },
  );

  test(
    'E2E-01 registration refuses a registered email and a too-short password',
    { tag: ['@E2E-01', '@en'] },
    async ({ page, playwright, baseURL, t, lang, watch }, testInfo) => {
      const existing = newAccount('01', testInfo, lang === 'ko' ? '기존' : 'Existing');
      const api = await playwright.request.newContext({ baseURL });
      try {
        await register(api, existing, { locale: lang });
      } finally {
        await api.dispose();
      }
      let registrations = 0;
      page.on('request', (request) => {
        if (request.method() === 'POST' && request.url().endsWith('/api/v1/auth/register')) {
          registrations += 1;
        }
      });

      await page.goto('/register');
      const email = page.getByRole('textbox', { name: t('auth:fields.email'), exact: true });
      const password = page.getByRole('textbox', { name: t('auth:fields.password'), exact: true });
      const confirmation = page.getByRole('textbox', { name: t('auth:fields.passwordConfirm'), exact: true });
      const submit = page.getByRole('button', { name: t('auth:register.submit'), exact: true });

      await test.step('a registered email is reported at the email field', async () => {
        watch.allowApiError('POST', /^\/api\/v1\/auth\/register$/, 409);
        await email.fill(existing.email);
        await page.getByRole('textbox', { name: t('auth:fields.displayName'), exact: true }).fill(existing.displayName);
        await password.fill(existing.password);
        await confirmation.fill(existing.password);
        await submit.click();
        await expect(email).toHaveAttribute('aria-invalid', 'true');
        await expect(email).toHaveAccessibleDescription(containing(t('apiErrors:code.EMAIL_ALREADY_REGISTERED')));
        await expect(page).toHaveURL('/register');
        expect(registrations).toBe(1);
      });

      await test.step('a 7-character password is refused before anything is sent', async () => {
        await password.fill('Abc123!');
        await confirmation.fill('Abc123!');
        await submit.click();
        await expect(password).toHaveAttribute('aria-invalid', 'true');
        await expect(password).toHaveAccessibleDescription(containing(t('validation:passwordLength')));
        expect(registrations).toBe(1);
      });
    },
  );

  test(
    'E2E-01 password reset request answers the same for any email and mails a link with the token in the fragment',
    { tag: ['@E2E-01', '@en', '@AC-309'] },
    async ({ page, playwright, baseURL, t, lang }, testInfo) => {
      const account = newAccount('01', testInfo, lang === 'ko' ? '재설정' : 'Reset');
      const unregistered = newAccount('01', testInfo, 'unused').email;
      const api = await playwright.request.newContext({ baseURL });
      try {
        await register(api, account, { locale: lang });
      } finally {
        await api.dispose();
      }

      await test.step('the sign-in screen leads to the reset request', async () => {
        await page.goto('/login');
        await page.getByRole('link', { name: t('auth:login.forgotPassword') }).click();
        await expect(page).toHaveURL('/password-reset');
        await expect(page.getByRole('heading', { level: 1, name: t('pages:passwordReset.title') })).toBeVisible();
        await checkScreen(page, 'password reset request');
      });

      // The unregistered address goes first: mail leaves through one background queue in request order (D-044), so
      // once the registered account's mail has arrived, a mail for the first address would have arrived too.
      for (const address of [unregistered, account.email]) {
        const which = address === unregistered ? 'an unregistered' : 'a registered';
        await test.step(`request a reset for ${which} email`, async () => {
          await page.goto('/password-reset');
          await page.getByRole('textbox', { name: t('auth:fields.email'), exact: true }).fill(address);
          const answer = page.waitForResponse((r) => r.url().endsWith('/api/v1/auth/password-reset/request'));
          await page.getByRole('button', { name: t('auth:passwordReset.submit'), exact: true }).click();
          expect((await answer).status()).toBe(202);
          await expect(page.getByRole('status').filter({ hasText: t('auth:passwordReset.sent') })).toBeVisible();
        });
      }

      await test.step('only the registered account gets a mail, in its language, token in the fragment', async () => {
        await expect
          .poll(async () => (await mailTo(account.email)).length, { message: 'reset mail in Mailpit', timeout: 15_000 })
          .toBe(1);
        expect(await mailTo(unregistered), 'mail for an unregistered email').toHaveLength(0);

        const [summary] = await mailTo(account.email);
        const mail = await readMail(summary?.ID ?? '');
        // The subject follows the account locale (AC-309): Hangul for ko, none for en.
        expect(/[가-힣]/.test(mail.Subject), `subject in ${lang}`).toBe(lang === 'ko');
        const link = /\S*\/password-reset\/confirm\S*/.exec(mail.Text)?.[0] ?? '';
        // Only redacted values are asserted: a failing assertion prints them, and a live token must not reach a log.
        expect(redactToken(link), 'reset link (D-044: token only in the fragment)').toBe(
          `${baseURL}/password-reset/confirm#token=<token>`,
        );
        const token = new URLSearchParams(link.slice(link.indexOf('#') + 1)).get('token') ?? '';
        expect(/^[A-Za-z0-9_-]{43}$/.test(token), 'the token is 256 random bits in base64url').toBe(true);
      });
    },
  );
});
