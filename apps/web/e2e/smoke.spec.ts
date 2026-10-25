import { expect, test } from '@playwright/test';

// Smoke check of the front-end skeleton only: no backend is needed (placeholders make no API calls).
test('login screen loads and the language can be switched and is remembered', async ({ page }) => {
  await page.goto('/login');

  await expect(page.getByRole('heading', { level: 1, name: '로그인' })).toBeVisible();
  await expect(page.locator('html')).toHaveAttribute('lang', 'ko');
  await expect(page).toHaveTitle('로그인 · TaskFlow');

  await page.getByRole('combobox', { name: '언어' }).selectOption('en');

  await expect(page.getByRole('heading', { level: 1, name: 'Sign in' })).toBeVisible();
  await expect(page.locator('html')).toHaveAttribute('lang', 'en');
  await expect(page).toHaveTitle('Sign in · TaskFlow');

  await page.reload();

  await expect(page.getByRole('heading', { level: 1, name: 'Sign in' })).toBeVisible();
  await expect(page.getByRole('combobox', { name: 'Language' })).toHaveValue('en');
});
