import { readFile } from 'node:fs/promises';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

const roles = [
  { role: 'SELLER', email: 'perf-owner-1@example.test', heading: 'Listing', group: 'Listing' },
  { role: 'LEAD', email: 'perf-owner-3@example.test', heading: 'Duyệt', group: 'Duyệt' },
  { role: 'OWNER', email: 'perf-admin@example.test', heading: 'Tổng quan', group: 'Tổng quan' },
];

async function signIn(page: Page, email: string, next?: string) {
  const log = process.env.LG_WEB_E2E_LOG;
  if (!log) throw new Error('Set LG_WEB_E2E_LOG to the local development server log.');
  const offset = (await readFile(log, 'utf8')).length;
  await page.goto(next ? '/login?' + new URLSearchParams({ next }) : '/login');
  await page.locator('input[name=email]').fill(email);
  await page.locator('form:has(input[name=email]) button[type=submit]').click();
  let link: string | undefined;
  await expect.poll(async () => {
    link = (await readFile(log, 'utf8')).slice(offset).match(/Development sign-in link\D*?(https?:\/\/\S+)/)?.[1];
    return Boolean(link);
  }).toBe(true);
  const verify = new URL(link!);
  await page.goto(verify.pathname + verify.search);
  await page.locator('form[action="/login/verify"] button[type=submit]').click();
}

for (const { role, email, heading, group } of roles) {
  test(`${role} opens the app and sees its menu`, async ({ page }) => {
    await signIn(page, email);
    await page.addInitScript(() => {
      const observation = { lcp: 0 };
      Object.assign(window, { observation });
      new PerformanceObserver(entries => {
        observation.lcp = entries.getEntries().at(-1)?.startTime ?? observation.lcp;
      }).observe({ type: 'largest-contentful-paint', buffered: true });
    });
    const response = await page.goto('/app?lang=vi');
    expect(response?.status()).toBe(200);
    await expect(page.getByRole('heading', { name: heading, exact: true })).toBeVisible();
    await expect(page.getByRole('navigation').getByRole('link', { name: new RegExp(group) }).first()).toBeVisible();
    await expect(page.getByRole('link', { name: 'Về bản cũ' })).toBeVisible();
    await expect.poll(() => page.evaluate(() =>
      (window as Window & { observation?: { lcp: number } }).observation?.lcp ?? 0)).toBeGreaterThan(0);
  });
}

for (const [colorScheme, ground] of [['light', 'rgb(247, 247, 245)'], ['dark', 'rgb(17, 18, 20)']] as const) {
  test(`the app follows a ${colorScheme} system and offers no theme picker`, async ({ page }) => {
    await page.emulateMedia({ colorScheme });
    await signIn(page, 'perf-owner-1@example.test');
    await page.goto('/app/listings?lang=vi');
    await page.getByLabel('Menu cá nhân').click();
    await expect(page.getByRole('combobox', { name: 'Ngôn ngữ' })).toBeVisible();
    await expect(page.getByRole('combobox', { name: 'Giao diện' })).toHaveCount(0);
    await expect(page.locator('body')).toHaveCSS('background-color', ground);
    await page.goto('/console?lang=vi');
    await expect(page.locator('[data-console-theme-switch]')).toHaveCount(0);
    await expect(page.locator('body')).toHaveCSS('background-color', ground);
  });
}

test('switch project, find a missing page and recover a session', async ({ page, context }) => {
  await signIn(page, 'perf-owner-1@example.test');
  await page.goto('/app/listings?lang=vi');
  const project = page.getByRole('combobox', { name: 'Project' });
  const choice = await project.locator('option').nth(1).getAttribute('value');
  expect(choice).toBeTruthy();
  await project.selectOption(choice!);
  await expect(page).toHaveURL(new RegExp(`project=${choice}`));
  await expect(project).toHaveValue(choice!);
  await page.keyboard.press('Control+k');
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.keyboard.press('Escape');

  await page.goto('/app/khong-co');
  await expect(page.getByRole('heading', { name: 'Không tìm thấy trang' })).toBeVisible();
  await context.clearCookies();
  await page.goto('/app/listings?project=' + choice);
  await expect(page).toHaveURL(/\/login\?next=/);
  expect(new URL(page.url()).searchParams.get('next')).toBe('/app/listings?project=' + choice);
  await signIn(page, 'perf-owner-1@example.test', '/app/listings?project=' + choice);
  await expect(page).toHaveURL(new RegExp(`/app/listings\\?project=${choice}`));
});
