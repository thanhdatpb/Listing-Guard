import { readFile } from 'node:fs/promises';
import { expect } from '@playwright/test';
import type { Page } from '@playwright/test';

/** Sets a password by the link that the development server writes to its log, which signs in. Synthetic accounts only. */
export async function signIn(page: Page, email: string, next?: string) {
  const log = process.env.LG_WEB_E2E_LOG;
  if (!log) throw new Error('Set LG_WEB_E2E_LOG to the local development server log.');
  const offset = (await readFile(log, 'utf8')).length;
  await page.goto(next ? '/login?' + new URLSearchParams({ next }) : '/login');
  await page.goto('/login/forgot');
  await page.locator('input[name=email]').fill(email);
  await page.locator('form:has(input[name=email]) button[type=submit]').click();
  let link: string | undefined;
  await expect.poll(async () => {
    link = (await readFile(log, 'utf8')).slice(offset).match(/Development sign-in link\D*?(https?:\/\/\S+)/)?.[1];
    return Boolean(link);
  }).toBe(true);
  const verify = new URL(link!);
  await page.goto(verify.pathname + verify.search);
  await page.locator('input[name=password]').fill('synthetic-password-1');
  await page.locator('input[name=confirm]').fill('synthetic-password-1');
  await page.locator('form[action="/login/verify"] button[type=submit]').click();
}

export const ROLES = [
  { role: 'SELLER', email: 'perf-owner-1@example.test' },
  { role: 'LEAD', email: 'perf-owner-3@example.test' },
  { role: 'OWNER', email: 'perf-admin@example.test' },
] as const;
