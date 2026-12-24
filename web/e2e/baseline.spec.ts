import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import { ROLES, signIn } from './support';
import type { Frame, ListingIndex } from '../src/api/client';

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
  '/app/projects/keys', '/app/admin', '/app/admin/people', '/app/admin/trademark-data',
];
const TIMED = ['/app/listings', '/app/review', '/app/overview', '/app/trademark', '/app/check', '/app/export', '/app/projects', '/app/projects/keys', '/app/admin', '/app/admin/people'];
const REPEATS = 5;
const SQL_BUDGET = 15;
// the report of the company reads a week of each pack, the top lists, the verdicts and the re-audits in one request; its budget is its own
const SQL_EXCEPTIONS: Record<string, number> = { '/app-api/overview/report': 25 };
const SIZES = [{ width: 1440, height: 900 }, { width: 390, height: 844 }];
const SCHEMES = ['light', 'dark'] as const;

const require = createRequire(import.meta.url);
const axePath = require.resolve('axe-core/axe.min.js');
const output = process.env.LG_BASELINE_OUT ?? 'test-results/baseline.json';

type Axe = { run: (context: Document, options: object) => Promise<{ violations: { id: string; impact: string; nodes: unknown[] }[] }> };

const results = {
  generated: new Date().toISOString(),
  timing: [] as { role: string; route: string; p50: number; p95: number; runs: number[] }[],
  sql: [] as { role: string; request: string; status: number; statements: number }[],
  axe: [] as { role: string; route: string; width: number; scheme: string; serious: { id: string; impact: string; nodes: number }[] }[],
  overflow: [] as { role: string; route: string; width: number; scheme: string; scrollWidth: number }[],
  views: [] as { role: string; route: string; finalPath: string; heading: string; width: number; scheme: string }[],
  access: [] as { role: string; home: string; menu: string[]; projects: string[]; scopedAccounts?: string[];
    deniedProject?: string; deniedStatus?: number }[],
  pages: 0,
};

test.beforeAll(async () => {
  // Playwright replaces a worker after a failed test. Keep the earlier roles' measurements in the next worker.
  if (test.info().workerIndex === 0) return;
  const previous = await readFile(output, 'utf8').catch((error: NodeJS.ErrnoException) => {
    if (error.code !== 'ENOENT') throw error;
  });
  if (previous) Object.assign(results, JSON.parse(previous));
});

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
            const heading = await page.evaluate(() => document.querySelector('main h1')?.textContent?.trim() ?? '');
            results.views.push({ role, route, finalPath: new URL(page.url()).pathname, heading,
              width: size.width, scheme });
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
        const status = response.status();
        expect.soft(status, request).toBeLessThan(500);
        await page.waitForTimeout(300);
        results.sql.push({ role, request: request.split('?')[0], status, statements: (await statements()) - before });
      }

      expect.soft(results.axe.filter(view => view.role === role), 'axe: serious or critical findings').toEqual([]);
      expect.soft(results.overflow.filter(view => view.role === role), 'horizontal overflow').toEqual([]);
      if (process.env.LG_PG_LOG) {
        const counts = results.sql.filter(entry => entry.role === role);
        expect.soft(counts.some(entry => entry.statements > 0), 'SQL activity was captured').toBe(true);
        expect.soft(counts.filter(entry => entry.statements > (SQL_EXCEPTIONS[entry.request] ?? SQL_BUDGET)),
          'requests over their SQL statement budget').toEqual([]);
      }
    });
  });
}

test('role navigation and project isolation on the synthetic fixture', async ({ browser, baseURL }) => {
  const roles = [
    { ...ROLES[2], home: '/app/overview', heading: 'Tổng quan', menu: ['/app/overview', '/app/trademark', '/app/overview/report', '/app/admin'],
      projects: ['PERFA', 'PERFB', 'PERFD', 'PERFG'], denied: undefined },
    { ...ROLES[0], home: '/app/listings', heading: 'Listing', menu: ['/app/listings', '/app/trademark', '/app/check/keywords', '/app/export'],
      projects: ['PERFA', 'PERFB'], denied: 'PERFG' },
    { ...ROLES[1], home: '/app/review', heading: 'Duyệt', menu: ['/app/overview', '/app/review', '/app/listings', '/app/trademark', '/app/projects/members'],
      projects: ['PERFB'], denied: 'PERFA' },
  ];
  const projectIds = new Map<string, string>();

  for (const { role, email, home, heading, menu, projects, denied } of roles) {
    const page = await browser.newPage({ baseURL });
    try {
      await signIn(page, email);
      const navResponse = await page.request.get('/app-api/nav?project=all');
      expect(navResponse.status(), role).toBe(200);
      const { nav } = await navResponse.json() as Frame;
      for (const project of nav?.viewer?.projects ?? []) {
        if (project.code && project.id) projectIds.set(project.code, project.id);
      }
      const visibleProjects = (nav?.viewer?.projects ?? []).flatMap(project => project.code ? [project.code] : []).sort();

      await page.goto('/app?project=all&lang=vi');
      await expect(page.getByRole('heading', { level: 1, name: heading, exact: true })).toBeVisible();
      await expect(page).toHaveURL(url => url.pathname === home);
      const links = page.getByRole('navigation', { name: 'Điều hướng chính', exact: true }).getByRole('link');
      const destinations = await links.evaluateAll(items => items.map(item => new URL((item as HTMLAnchorElement).href).pathname));
      expect.soft(destinations, role).toEqual(menu);
      expect.soft(visibleProjects, role).toEqual(projects);
      const menuHrefs = await links.evaluateAll(items => items.map(item => (item as HTMLAnchorElement).href));
      for (const href of menuHrefs) {
        await page.goto(href);
        await expect(page.getByRole('main').getByRole('heading', { level: 1 })).toBeVisible();
        await expect(page.getByRole('main').getByRole('heading', { level: 1 }), `${role} menu link ${href}`)
          .not.toHaveText('Không tìm thấy trang');
      }
      await page.goto('/app?project=all&lang=vi');

      const picker = page.getByRole('combobox', { name: 'Project', exact: true });
      const beta = projectIds.get('PERFB')!;
      expect(beta, 'Perf Beta must exist in the fixture').toBeTruthy();
      if (await picker.inputValue() !== beta) await picker.selectOption(beta);
      await expect(picker).toHaveValue(beta);
      const selected = await page.request.get('/app-api/nav?project=' + beta);
      expect(selected.status(), role).toBe(200);
      expect((await selected.json() as Frame).nav?.project, role).toBe(beta);

      let scopedAccounts: string[] | undefined;
      let deniedStatus: number | undefined;
      if (denied) {
        const listings = await page.request.get(`/app-api/listings?project=${beta}&tab=ALL&owner=all`);
        expect(listings.status(), role).toBe(200);
        const { data } = await listings.json() as { data: ListingIndex };
        scopedAccounts = [...new Set(data.rows.map(row => row.account.name))];
        expect.soft(scopedAccounts, `${role} accounts in Perf Beta`).toEqual(['Perf Account 02 · Synthetic Brand 2']);

        const foreign = projectIds.get(denied)!;
        expect(foreign, `${denied} must exist in the fixture`).toBeTruthy();
        await expect(picker.locator(`option[value="${foreign}"]`)).toHaveCount(0);
        const response = await page.request.get('/app-api/listings?project=' + foreign);
        deniedStatus = response.status();
        expect.soft(deniedStatus, `${role} listing access outside membership`).toBe(404);
      }
      results.access.push({ role, home, menu: destinations, projects: visibleProjects, scopedAccounts, deniedProject: denied, deniedStatus });
    } finally {
      await page.close();
    }
  }
});

test.afterAll(async () => {
  await mkdir(path.dirname(output), { recursive: true });
  await writeFile(output, JSON.stringify(results, null, 2));
});
