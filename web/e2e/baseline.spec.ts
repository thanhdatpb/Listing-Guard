import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import { ROLES, signIn } from './support';

/**
 * The baseline of the React-only app (step 9): every screen of /app for every role, on a synthetic fixture.
 * It measures time to a usable page (p50, p95), the SQL statements of each /app-api request (counted from the PostgreSQL log),
 * and checks axe (no serious or critical finding) and horizontal overflow at 1440 and 390 px, light and dark.
 * It writes aggregate numbers to LG_BASELINE_OUT (default test-results/baseline.json) and fails on a finding.
 */
const ROUTES = [
  '/app/listings', '/app/import', '/app/export', '/app/export/sets', '/app/export/changes', '/app/export/posted',
  '/app/review', '/app/overview', '/app/overview/report', '/app/trademark',
  '/app/check', '/app/check/keywords', '/app/check/history', '/app/check/reaudit',
  '/app/projects', '/app/projects/members', '/app/projects/brands', '/app/projects/nice-classes', '/app/projects/sku-patterns',
  '/app/projects/rules', '/app/projects/accounts', '/app/projects/requirements', '/app/projects/audit', '/app/projects/watchlist',
  '/app/projects/keys',
];
const TIMED = ['/app/listings', '/app/review', '/app/overview', '/app/trademark', '/app/check', '/app/export', '/app/projects', '/app/projects/keys'];
const REPEATS = 5;
const SQL_BUDGET = 15;
// the report of the company reads a week of each pack, the top lists, the verdicts and the re-audits in one request; its budget is its own
const SQL_EXCEPTIONS: Record<string, number> = { '/app-api/overview/report': 25 };
const SIZES = [{ width: 1440, height: 900 }, { width: 390, height: 844 }];
const SCHEMES = ['light', 'dark'] as const;

const require = createRequire(import.meta.url);
const axePath = require.resolve('axe-core/axe.min.js');

type Axe = { run: (context: Document, options: object) => Promise<{ violations: { id: string; impact: string; nodes: unknown[] }[] }> };

const results = {
  generated: new Date().toISOString(),
  timing: [] as { role: string; route: string; p50: number; p95: number; runs: number[] }[],
  sql: [] as { role: string; request: string; statements: number }[],
  axe: [] as { role: string; route: string; width: number; scheme: string; serious: { id: string; impact: string; nodes: number }[] }[],
  overflow: [] as { role: string; route: string; width: number; scheme: string; scrollWidth: number }[],
  pages: 0,
};

const percentile = (values: number[], q: number) => {
  const sorted = [...values].sort((a, b) => a - b);
  return sorted[Math.min(sorted.length - 1, Math.ceil(q * sorted.length) - 1)];
};

async function open(page: Page, route: string) {
  const started = Date.now();
  const response = await page.goto(route + (route.includes('?') ? '&' : '?') + 'lang=vi');
  expect(response?.status(), route).toBe(200);
  await page.locator('main').first().waitFor();
  await page.waitForLoadState('networkidle');
  return Date.now() - started;
}

async function statements(): Promise<number> {
  const log = process.env.LG_PG_LOG;
  if (!log) return 0;
  const text = await readFile(log, 'utf8');
  return (text.match(/LOG:\s+(statement|execute [^:]*):/g) ?? []).length;
}

for (const { role, email } of ROLES) {
  test.describe(role, () => {
    test.setTimeout(30 * 60_000);

    test(`${role}: time, SQL per request, axe and overflow`, async ({ page }) => {
      // an init script is not an inline script of the page: the Content-Security-Policy of /app lets it run
      await page.addInitScript({ path: axePath });
      await page.setViewportSize(SIZES[0]);
      await page.emulateMedia({ colorScheme: 'light' });
      await signIn(page, email);

      // the /app-api requests each screen makes, to replay one by one for the SQL count
      const requests = new Set<string>();
      page.on('request', request => {
        const url = new URL(request.url());
        if (request.method() === 'GET' && url.pathname.startsWith('/app-api/') && !url.pathname.startsWith('/app-api/messages')) {
          requests.add(url.pathname + url.search);
        }
      });

      for (const route of TIMED) {
        const runs: number[] = [];
        for (let i = 0; i < REPEATS; i++) runs.push(await open(page, route));
        results.timing.push({ role, route, p50: percentile(runs, 0.5), p95: percentile(runs, 0.95), runs });
      }

      for (const size of SIZES) {
        for (const scheme of SCHEMES) {
          await page.setViewportSize(size);
          await page.emulateMedia({ colorScheme: scheme });
          for (const route of ROUTES) {
            await open(page, route);
            results.pages++;
            const scrollWidth = await page.evaluate(() => document.documentElement.scrollWidth);
            if (scrollWidth > size.width) results.overflow.push({ role, route, width: size.width, scheme, scrollWidth });
            const found = await page.evaluate(async () =>
              (await (window as unknown as { axe: Axe }).axe.run(document, { resultTypes: ['violations'] })).violations);
            const serious = found.filter(v => v.impact === 'serious' || v.impact === 'critical')
              .map(v => ({ id: v.id, impact: v.impact, nodes: v.nodes.length }));
            if (serious.length) results.axe.push({ role, route, width: size.width, scheme, serious });
          }
        }
      }

      await page.setViewportSize(SIZES[0]);
      for (const request of requests) {
        const before = await statements();
        const response = await page.request.get(request);
        expect(response.status(), request).toBeLessThan(500);
        await page.waitForTimeout(300);
        results.sql.push({ role, request: request.split('?')[0], statements: (await statements()) - before });
      }
    });
  });
}

test.afterAll(async () => {
  const out = process.env.LG_BASELINE_OUT ?? 'test-results/baseline.json';
  await mkdir(path.dirname(out), { recursive: true });
  await writeFile(out, JSON.stringify(results, null, 2));
  expect(results.axe, 'axe: serious or critical findings').toEqual([]);
  expect(results.overflow, 'horizontal overflow').toEqual([]);
  if (process.env.LG_PG_LOG) {
    expect(results.sql.filter(entry => entry.statements > (SQL_EXCEPTIONS[entry.request] ?? SQL_BUDGET)), `requests over ${SQL_BUDGET} statements`).toEqual([]);
  }
});
