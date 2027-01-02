import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import * as fixtures from './fixtures';
import type { Role } from './fixtures';

/**
 * Every screen aligned to the v3 sketches, at 1440 and 390 px: no horizontal overflow, no row of tabs, menu or settings menu that breaks into a second
 * line, and no serious axe finding in light or dark.
 */
const axePath = createRequire(import.meta.url).resolve('axe-core/axe.min.js');
type Locale = 'vi' | 'en';
type Axe = { run: (context: Document, options: object) => Promise<{ violations: { id: string; impact: string; nodes: { target: unknown[] }[] }[] }> };
const root = new URL('../../../', import.meta.url);
const shots = fileURLToPath(new URL('docs/ui-baseline/2026-12-v3-alignment/', root));
const resources = new URL('api/src/main/resources/', root);

/** App strings from the same bundles used by /app-api/messages. */
async function messages(locale: Locale) {
  const text = await readFile(new URL(locale === 'vi' ? 'messages_vi.properties' : 'messages.properties', resources), 'utf8');
  return Object.fromEntries(text.split(/\r?\n/).filter(line => line.startsWith('app.')).map(line => {
    const at = line.indexOf('=');
    return [line.slice(0, at), line.slice(at + 1).replace(/\\u([0-9a-fA-F]{4})/g, (_all, hex) => String.fromCharCode(parseInt(hex, 16)))];
  }));
}

/** A grey 3:4 picture: the sketches draw pictures as placeholders too. */
const picture = '<svg xmlns="http://www.w3.org/2000/svg" width="300" height="400"><rect width="300" height="400" fill="#eceae5"/></svg>';

async function serve(page: Page, role: Role, locale: Locale, baseURL: string, peeking = false) {
  const words = await messages(locale);
  const origin = new URL(baseURL).origin;
  await page.route(url => url.origin !== origin, route => route.abort('blockedbyclient'));
  await page.route('**/brand/**', async route => {
    const path = new URL(route.request().url()).pathname.slice(1);
    const type = path.endsWith('.svg') ? 'image/svg+xml' : path.endsWith('.woff2') ? 'font/woff2' : 'application/octet-stream';
    try {
      await route.fulfill({ body: await readFile(new URL('static/' + path, resources)), contentType: type });
    } catch {
      await route.fulfill({ status: 404, body: '' });
    }
  });
  await page.route('**/app-api/**', async route => {
    const url = new URL(route.request().url());
    const path = url.pathname.replace('/app-api', '');
    const post = route.request().method() === 'POST';
    const data = (value: unknown) => route.fulfill({ json: { data: value, meta: {} } });
    if (path === '/nav') return route.fulfill({ json: fixtures.frame(role, locale) });
    if (path === '/messages') return route.fulfill({ json: { locale, messages: words } });
    if (path === '/listings') return data(fixtures.listings);
    if (path === '/listings/jrs') return data(peeking ? fixtures.peekPage : fixtures.listingPage);
    if (path === '/listings/jrs/findings/jrs') return data(fixtures.peekFindings);
    if (path === '/listings/jrs/copilot/jrs') {
      const copilot = fixtures.copilot(locale);
      return data(!post ? copilot.panel : route.request().postDataJSON().action === 'REWRITE_PREVIEW' ? copilot.rewrite : copilot.why);
    }
    if (path === '/listings/jrs/history') return data(fixtures.peekHistory);
    if (path === '/check/keywords/history') return data(fixtures.keywordPast);
    if (path.startsWith('/check/keywords/k/phrase/')) return data(fixtures.keywordDetail);
    if (path === '/listings/jrs/images') return data(role === 'lead' ? fixtures.listingImagesTakedown : fixtures.listingImages);
    if (path.endsWith('/file')) return route.fulfill({ body: picture, contentType: 'image/svg+xml' });
    if (path === '/trademark/report' && role === 'trademark-reviewer') return data({ asked: 1, refused: 0 });
    if (path === '/trademark' && role === 'trademark-reviewer') {
      const project = url.searchParams.get('project');
      if (project && project !== 'all' && !fixtures.trademarkProjects.some(assigned => assigned.id === project)) {
        return route.fulfill({ status: 404, json: {} });
      }
      const query = url.searchParams.get('q')?.toLowerCase();
      return data({ ...fixtures.trademark, can: { lead: false, toggleEmail: false },
        marks: fixtures.trademark.marks.filter(mark => !query || mark.label.toLowerCase().includes(query)).map(mark => ({ ...mark, fix: null })) });
    }
    if (path === '/trademark') return data(fixtures.trademark);
    if (path === '/check/keywords') return data(post ? fixtures.keywordResult : fixtures.keywordContext);
    if (path === '/check/history') return data(fixtures.checkHistory);
    if (path === '/review') return data(fixtures.reviewQueue);
    if (path === '/settings/accounts') return data(fixtures.settingsAccounts);
    if (path === '/settings/trademark-data' && role === 'owner') return data(fixtures.trademarkData(locale));
    return route.fulfill({ status: 404, json: {} });
  });
}

type Screen = { shot: string; role: Role; path: string; peeking?: boolean; ready: (page: Page, locale: Locale) => Promise<unknown> };

const heading = (name: string | RegExp) => (page: Page) => expect(page.getByRole('heading', { level: 1, name })).toBeVisible();

const screens: Screen[] = [
  { shot: '10-check-history', role: 'seller', path: '/app/check/history', ready: async page => {
    await expect(page.getByRole('table')).toBeVisible();
    await expect(page.getByText('SYNTHETIC-001')).toBeVisible();
  } },
  { shot: '04-listing', role: 'seller', path: '/app/listings', ready: async (page, locale) => {
    await heading(locale === 'vi' ? 'Listing' : 'Listings')(page);
    await expect(page.getByRole('main').getByText(/JRS-0412 ·/)).toBeVisible();
  } },
  { shot: '04b-listing-ngan-keo', role: 'seller', path: '/app/listings', peeking: true, ready: async page => {
    await page.getByRole('button', { name: /^(Xem nhanh|Summary of) .*Áo jersey/ }).click();
    await expect(page.getByRole('dialog').getByText('lan@example.test · 02/12 09:00')).toBeVisible();
    await expect(page.getByRole('dialog').getByText('Sunvale', { exact: false }).first()).toBeVisible();
  } },
  { shot: '06-sua-listing-noi-dung', role: 'seller', path: '/app/listings/jrs', ready: heading(/JRS-0412|Áo jersey/) },
  { shot: '07-sua-listing-anh', role: 'seller', path: '/app/listings/jrs/images', ready: page => expect(page.getByRole('img').nth(6)).toBeVisible() },
  { shot: '07b-sua-listing-anh-bi-go', role: 'lead', path: '/app/listings/jrs/images', ready: async (page, locale) => {
    const pictures = page.getByRole('group', { name: (await messages(locale))['app.takedown.pictures'] });
    await expect(pictures.getByRole('checkbox')).toHaveCount(7);
    await expect(pictures.getByRole('checkbox', { checked: true })).toHaveCount(0);
  } },
  { shot: '08-trademark', role: 'seller', path: '/app/trademark', ready: async page => {
    await heading('Trademark')(page);
    await expect(page.getByRole('heading', { name: /^SUNVALE ·/ })).toBeVisible();
  } },
  { shot: '09-kiem-tu-khoa', role: 'seller', path: '/app/check/keywords', ready: async page => {
    await page.getByRole('heading', { level: 1, name: /^(Kiểm từ khóa|Keyword check)$/i }).waitFor();
    await page.getByRole('textbox', { name: /^(Cụm từ|Phrases)$/i }).fill('game day crop top\nsunvale jersey women\nretro football tee\nnorthpeak hiking mug');
    await page.getByRole('button', { name: /^(Kiểm 4 dòng|Check 4 lines)$/ }).click();
    await expect(page.getByRole('button', { name: 'sunvale jersey women', exact: true })).toBeVisible();
  } },
  { shot: '09b-tu-khoa-ngan-keo', role: 'seller', path: '/app/check/keywords', ready: async page => {
    await page.getByRole('textbox', { name: /^(Kiểm một cụm từ|Check one phrase)$/ }).fill('sunvale jersey women');
    await page.keyboard.press('Enter');
    await page.getByRole('button', { name: 'sunvale jersey women', exact: true }).first().click();
    await expect(page.getByRole('dialog').getByText('SUNVALE SPORT')).toBeVisible();
  } },
  { shot: '11-lead-duyet', role: 'lead', path: '/app/review', ready: async (page, locale) => {
    await heading(locale === 'vi' ? 'Duyệt' : 'Review')(page);
    await expect(page.getByRole('main').getByText(/TEE-0907/)).toBeVisible();
  } },
  { shot: '13-lead-cai-dat', role: 'lead', path: '/app/projects/accounts', ready: page => expect(page.getByText('Kestrel Lane').first()).toBeVisible() },
  { shot: '14-catalog-operations', role: 'owner', path: '/app/admin/trademark-data', ready: async (page, locale) => {
    await expect(page.getByRole('heading', { name: locale === 'vi' ? 'Vận hành catalog nhãn hiệu' : 'Trademark catalog operations' })).toBeVisible();
    await expect(page.getByText('fixture-a-0123456789ab').first()).toBeVisible();
    await expect(page.getByText('fixture-b-a0123456789b')).toBeVisible();
  } },
];

const sizes = [{ width: 1440, height: 980 }, { width: 390, height: 844 }];
const themes = { light: 'rgb(247, 247, 245)', dark: 'rgb(17, 18, 20)' } as const;

async function audit(page: Page, width: number, theme: string) {
  // the elements that stick out, to name the cause of a failure; what scrolls inside its own box is not one
  const outside = await page.evaluate(width => [...document.querySelectorAll('body *')]
    .filter(element => {
      if (element.getBoundingClientRect().right <= width + 0.5) return false;
      const absolute = getComputedStyle(element).position === 'absolute';
      for (let box = element.parentElement; box && box !== document.body; box = box.parentElement) {
        // an absolutely placed element escapes a scrolling box that is not itself positioned
        const style = getComputedStyle(box);
        if (style.overflowX !== 'visible' && (!absolute || style.position !== 'static')) return false;
      }
      return true;
    })
    .map(element => `${element.tagName.toLowerCase()}.${element.className} ${Math.round(element.getBoundingClientRect().right)}`).slice(0, 8), width);
  expect(await page.evaluate(() => document.documentElement.scrollWidth), 'horizontal overflow: ' + outside.join(', ')).toBeLessThanOrEqual(width);
  // one row: every item of a row of tabs, of the main menu and (on a wide screen it is a column) of the settings menu starts at the same height
  const rows = '[role="tablist"], .nav, .tabs' + (width >= 900 ? '' : ', .side-menu');
  const wrapped = await page.evaluate(selector => [...document.querySelectorAll(selector)]
    .filter(row => new Set([...row.children].map(child => Math.round(child.getBoundingClientRect().top))).size > 1)
    .map(row => row.getAttribute('aria-label') ?? row.className), rows);
  expect(wrapped, 'rows that wrap').toEqual([]);
  if (width === 1440) await expect(page.locator('.top details:not(.personal)'), 'no overflow chevron').toHaveCount(0);
  const serious = await page.evaluate(async () => (await (window as unknown as { axe: Axe }).axe.run(document, { resultTypes: ['violations'] })).violations
    .filter(found => found.impact === 'serious' || found.impact === 'critical')
    .map(found => `${found.id}: ${found.nodes.slice(0, 4).map(node => node.target.join(' ')).join(' | ')} (${found.nodes.length})`));
  expect.soft(serious, `axe, ${theme}`).toEqual([]);
}

for (const locale of ['vi', 'en'] as const) {
  test.describe(locale, () => {
    test.beforeEach(async ({ page }) => {
      await page.addInitScript({ path: axePath });
    });

    for (const screen of screens) {
      for (const size of sizes) {
        test(`${screen.shot} at ${size.width}: no overflow, no wrapping row of tabs`, async ({ page, baseURL }) => {
          await page.setViewportSize(size);
          await serve(page, screen.role, locale, baseURL!, screen.peeking);
          if (process.env.LG_V3_SHOTS || process.env.LG_V3_SHOTS_DIR) {
            await page.clock.setFixedTime(new Date('2026-12-04T12:00:00Z'));
          }
          await page.goto(screen.path);
          await screen.ready(page, locale);
          await expect(page.locator('html')).toHaveAttribute('lang', locale);
          await expect(page.getByRole('navigation', { name: locale === 'vi' ? 'Điều hướng chính' : 'Main navigation' })).toBeVisible();
          await page.evaluate(() => document.fonts.ready);

          for (const colorScheme of ['light', 'dark'] as const) {
            await page.emulateMedia({ colorScheme });
            await expect(page.locator('html')).toHaveCSS('background-color', themes[colorScheme]);
            await audit(page, size.width, colorScheme);
            const captureDir = process.env.LG_V3_SHOTS_DIR;
            const shotPath = captureDir ? `${captureDir}/${screen.shot}-${size.width}-${locale}-${colorScheme}.png`
              : process.env.LG_V3_SHOTS && locale === 'vi' && colorScheme === 'light' ? `${shots}${screen.shot}-${size.width}.png` : undefined;
            if (shotPath) {
              await page.waitForLoadState('networkidle');
              await page.screenshot({ path: shotPath, fullPage: true, animations: 'disabled', caret: 'hide' });
            }
          }
        });
      }
    }
  });
}

const stateCopy = {
  vi: {
    loading: 'Đang tải…', empty: 'Không có listing nào cần xử lý.', failed: 'Không tải được trang',
    retry: 'Thử lại', forbidden: 'Không có quyền', skip: 'Đến nội dung', search: 'Tìm nhanh',
    partial: 'Chưa kiểm đủ', none: 'Chưa kiểm', ok: 'Ổn',
  },
  en: {
    loading: 'Loading…', empty: 'No listing needs attention.', failed: 'Could not load the page',
    retry: 'Try again', forbidden: 'Access denied', skip: 'Skip to content', search: 'Quick search',
    partial: 'Not fully checked', none: 'Not checked', ok: 'OK',
  },
} as const;

for (const locale of ['vi', 'en'] as const) {
  const copy = stateCopy[locale];
  test.describe(`${locale} states and keyboard`, () => {
    test.use({ viewport: sizes[1], colorScheme: 'dark' });

    test.beforeEach(async ({ page, baseURL }) => {
      await serve(page, 'seller', locale, baseURL!);
      await page.addInitScript({ path: axePath });
    });

    test('listing loading, failure, keyboard retry and empty results', async ({ page }) => {
      let release: () => void = () => {};
      const pending = new Promise<void>(resolve => { release = resolve; });
      let requests = 0;
      await page.route(url => url.pathname === '/app-api/listings', async route => {
        if (++requests === 1) {
          await pending;
          return route.fulfill({ status: 500, contentType: 'application/problem+json', json: {
            title: 'Internal Server Error', status: 500,
          } });
        }
        return route.fulfill({ json: { data: {
          ...fixtures.listings, strip: null, rows: [], empty: { code: 'TAB' },
          tabs: fixtures.listings.tabs.map(tab => tab.code === 'ATTENTION' ? { ...tab, count: 0 } : tab),
          page: { number: 1, size: 50, totalItems: 0, totalPages: 0 },
        }, meta: {} } });
      });

      await page.goto('/app/listings');
      try {
        await expect(page.getByRole('status', { name: copy.loading })).toBeVisible();
        await expect(page.getByText(/JRS-0412 ·/)).toHaveCount(0);
        await audit(page, sizes[1].width, 'dark loading');
      } finally {
        release();
      }
      await expect(page.getByRole('alert')).toContainText(copy.failed);
      await audit(page, sizes[1].width, 'dark failure');
      const retry = page.getByRole('button', { name: copy.retry, exact: true });
      await retry.focus();
      await page.keyboard.press('Enter');
      await expect(page.getByText(copy.empty, { exact: true })).toBeVisible();
      await expect(page.getByRole('alert')).toHaveCount(0);
      await audit(page, sizes[1].width, 'dark empty');
    });

    test('forbidden navigation never renders the project shell', async ({ page }) => {
      await page.route(url => url.pathname === '/app-api/nav', route => route.fulfill({
        status: 403, contentType: 'application/problem+json', json: { title: 'Forbidden', status: 403 },
      }));
      await page.goto('/app/listings');
      await expect(page.getByRole('heading', { name: copy.forbidden, exact: true })).toBeVisible();
      await expect(page.getByRole('navigation')).toHaveCount(0);
      await expect(page.getByRole('combobox', { name: 'Project' })).toHaveCount(0);
      await audit(page, sizes[1].width, 'dark forbidden');
    });

    test('partial and missing listing checks render their own risk labels', async ({ page }) => {
      const partial = { code: 'PARTIAL', label: copy.partial };
      const none = { code: 'NONE', label: copy.none };
      const rows = [partial, none].map((risk, i) => ({
        ...fixtures.listingPage.rows[i + 1], risk, errors: 0, warnings: 0, hasFindings: false,
      }));
      await page.route(url => url.pathname === '/app-api/listings/jrs', route => route.fulfill({ json: { data: {
        ...fixtures.listingPage, risk: partial, rows, head: { children: 2, ok: 0, watch: 0, fix: 0, unchecked: 2, pending: 0 },
        gate: { active: false, lines: [], reasonMax: fixtures.listingPage.gate.reasonMax },
      }, meta: {} } }));
      await page.goto('/app/listings/jrs');
      for (const row of rows) {
        const status = page.getByRole('rowheader', { name: new RegExp(row.sku) });
        await expect(status.getByText(row.risk.label, { exact: true })).toBeVisible();
        await expect(status.getByText(copy.ok, { exact: true })).toHaveCount(0);
      }
      await expect(page.locator('[data-risk="OK"]')).toHaveCount(0);
      await audit(page, sizes[1].width, 'dark incomplete checks');
    });

    test('keyboard reaches main content and opens and dismisses named search', async ({ page }) => {
      await page.goto('/app/listings');
      await expect(page.getByRole('heading', { name: locale === 'vi' ? 'Listing' : 'Listings', exact: true })).toBeVisible();
      await page.keyboard.press('Tab');
      const skip = page.getByRole('link', { name: copy.skip, exact: true });
      await expect(skip).toBeFocused();
      await page.keyboard.press('Enter');
      await expect(page.getByRole('main')).toBeFocused();
      await page.keyboard.press('Control+k');
      const dialog = page.getByRole('dialog', { name: copy.search, exact: true });
      await expect(dialog.getByRole('combobox', { name: copy.search, exact: true })).toBeFocused();
      await audit(page, sizes[1].width, 'dark search');
      await page.keyboard.press('Escape');
      await expect(dialog).toBeHidden();
      await expect(page.getByRole('main')).toBeFocused();
    });
  });
}

for (const size of sizes) {
  test(`the tabs of one listing at ${size.width}: the row and the text that is not saved go along, and leaving asks first`, async ({ page, baseURL }) => {
    const words = await messages('vi');
    const child = fixtures.listingPage.rows[2];
    await page.setViewportSize(size);
    await page.addInitScript({ path: axePath });
    await serve(page, 'seller', 'vi', baseURL!);
    await page.route(url => url.pathname === `/app-api/listings/${child.id}/images`, route => route.fulfill({ json: {
      data: { ...fixtures.listingImages, id: child.id, sku: child.sku, items: [] }, meta: {} } }));
    await page.goto('/app/listings');
    await page.getByRole('button', { name: 'Sửa ngay', exact: true }).click();
    const text = page.getByRole('textbox', { name: `Title (${child.sku})`, exact: true });
    await text.fill('Chữ vừa gõ');
    const content = page.getByRole('link', { name: new RegExp('^' + words['app.listing.tab.content']) });
    await expect(content).toContainText(words['app.listing.row.unsaved']);

    await page.getByRole('link', { name: new RegExp('^' + words['app.listing.images.open']) }).click();
    const rows = page.getByRole('combobox', { name: words['app.images.row'], exact: true });
    await expect(rows).toHaveValue('jrs');
    await expect(rows.getByRole('option').nth(0)).toHaveText(words['app.images.row.shared']);
    await expect(rows.getByRole('option').nth(2)).toHaveText(`Red / M · ${child.sku}`);
    await audit(page, size.width, 'pictures of the parent');
    await rows.selectOption(child.id);
    await expect(page).toHaveURL(`/app/listings/jrs/images?row=${child.id}`);
    await expect(page.getByText(words['app.images.row.borrows'], { exact: true })).toBeVisible();
    await audit(page, size.width, 'pictures of a child');
    await content.click();
    await expect(page).toHaveURL(`/app/listings/jrs?row=${child.id}`);
    await expect(text).toHaveValue('Chữ vừa gõ');

    // another address: the question stands over the listing, and "stay" gives its address back
    const list = page.getByRole('navigation', { name: words['app.web.navigation'], exact: true }).getByRole('link', { name: /^Listing/ });
    const question = page.getByRole('dialog', { name: words['app.listing.leave.title'], exact: true });
    await list.click();
    await expect(question.getByRole('button', { name: words['app.listing.leave.stay'], exact: true })).toBeFocused();
    await audit(page, size.width, 'the question');
    await page.keyboard.press('Enter');
    await expect(question).toHaveCount(0);
    await expect(page).toHaveURL(`/app/listings/jrs?row=${child.id}`);
    await expect(text).toHaveValue('Chữ vừa gõ');

    // the way back of the browser: from tab to tab nothing is asked; to the list, which is another load of the app, the browser asks for itself
    await page.goBack();
    await expect(rows).toHaveValue(child.id);
    await page.goBack();
    await expect(page).toHaveURL('/app/listings/jrs');
    await expect(text).toHaveValue('Chữ vừa gõ');
    await expect(question).toHaveCount(0);
    const asked = page.waitForEvent('dialog');
    await page.evaluate(() => window.history.back());
    const own = await asked;
    expect(own.type()).toBe('beforeunload');
    await own.dismiss();
    await expect(page).toHaveURL('/app/listings/jrs');
    await expect(text).toHaveValue('Chữ vừa gõ');

    await list.click();
    await question.getByRole('button', { name: words['app.listing.leave.go'], exact: true }).click();
    await heading('Listing')(page);
    await expect(page).toHaveURL('/app/listings');
    await page.goBack();
    await expect(text).toHaveValue(child.title);
    await expect(content).not.toContainText(words['app.listing.row.unsaved']);

    // forward again to the list, inside the same load: asked, and Escape stays
    await text.fill('Gõ lại');
    await page.goForward();
    await expect(question).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(question).toHaveCount(0);
    await expect(page).toHaveURL('/app/listings/jrs');
    await expect(text).toHaveValue('Gõ lại');
    const kept = await page.evaluate(() => JSON.stringify([{ ...localStorage }, { ...sessionStorage }, history.state]));
    expect(kept, 'what was typed is not kept in the browser').not.toContain('Gõ lại');
    expect(kept).not.toContain('Chữ vừa gõ');
  });
}

test('trademark investigator sees assigned projects, searches alerts and reports with a reason', async ({ page, baseURL }) => {
  await page.setViewportSize({ width: 1440, height: 950 });
  await serve(page, 'trademark-reviewer', 'vi', baseURL!);
  await page.goto('/app/');
  await expect(page).toHaveURL(/\/app\/trademark$/);
  const nav = page.getByRole('navigation', { name: (await messages('vi'))['app.web.navigation'] });
  await expect(nav.getByRole('link')).toHaveCount(4);
  await expect(nav.getByRole('link', { name: 'Xuất file' })).toHaveCount(0);
  const projects = page.getByRole('combobox', { name: 'Dự án được giao' });
  await expect(projects.getByRole('option')).toHaveCount(3);
  await expect(projects.getByRole('option', { name: 'Project Alpha' })).toHaveCount(1);
  await expect(projects.getByRole('option', { name: 'Project Gamma' })).toHaveCount(1);
  const search = page.getByRole('searchbox', { name: 'Tìm cảnh báo nhãn hiệu' });
  await search.fill('SUNVALE');
  await search.press('Enter');
  await expect(page.getByRole('button', { name: 'SUNVALE', exact: true })).toBeVisible();
  await expect(page.getByText('KICKOFF KINGS', { exact: false })).toHaveCount(0);
  await page.getByRole('button', { name: (await messages('vi'))['app.trademark.report'], exact: true }).click();
  await page.getByRole('textbox', { name: (await messages('vi'))['app.trademark.report.reason'] }).fill('Đối chiếu ảnh và ngữ cảnh design');
  const sent = page.waitForRequest(request => request.url().endsWith('/app-api/trademark/report'));
  await page.getByRole('button', { name: (await messages('vi'))['app.trademark.report.send'], exact: true }).click();
  expect((await sent).postDataJSON()).toMatchObject({ reason: 'Đối chiếu ảnh và ngữ cảnh design' });
  const shots = process.env.LG_V3_SHOTS_DIR;
  if (shots) await page.screenshot({ path: shots + '/trademark-reviewer-vi.png', fullPage: true, animations: 'disabled' });
  await page.goto('/app/trademark?project=b0000000-0000-4000-8000-000000000002');
  await expect(page.getByText((await messages('vi'))['app.trademark.forbidden'])).toBeVisible();
  await page.goto('/app/export');
  await expect(page.getByRole('heading', { name: (await messages('vi'))['app.web.forbidden'] })).toBeVisible();
});

for (const size of sizes) {
  for (const locale of ['vi', 'en'] as const) {
    test(`the Copilot of a row answers with evidence and fits at ${size.width}px in ${locale}`, async ({ page, baseURL }) => {
      await page.setViewportSize(size);
      await page.addInitScript({ path: axePath });
      await serve(page, 'seller', locale, baseURL!);
      const words = await messages(locale);
      const answers = fixtures.copilot(locale);
      await page.goto('/app/listings/jrs');
      await page.locator('#row-jrs').getByRole('button', { name: words['app.listing.findings.show'] }).click();
      await page.getByRole('button', { name: `${words['app.copilot.open']}: JRS-0412` }).click();
      const copilot = page.getByRole('region', { name: `${words['app.copilot.title']}: JRS-0412` });
      const look = async (shot: string) => {
        await page.evaluate(() => document.fonts.ready);
        for (const colorScheme of ['light', 'dark'] as const) {
          await page.emulateMedia({ colorScheme });
          await expect(page.locator('html')).toHaveCSS('background-color', themes[colorScheme]);
          await audit(page, size.width, colorScheme);
          if (process.env.LG_V3_SHOTS_DIR) {
            await page.screenshot({ path: `${process.env.LG_V3_SHOTS_DIR}/${shot}-${size.width}-${locale}-${colorScheme}.png`, fullPage: true, animations: 'disabled', caret: 'hide' });
          }
        }
      };
      await copilot.getByRole('button', { name: answers.panel.questions[0].label }).click();
      // from a finding to its evidence with the keyboard: the full list opens and holds the focus
      await copilot.getByRole('button', { name: `${words['app.copilot.head.evidence']} F1` }).first().press('Enter');
      await expect(copilot.locator('li#copilot-jrs-F1')).toBeFocused();
      await expect(copilot.getByRole('link', { name: `${words['app.copilot.opensource']}: F1` })).toHaveAttribute('rel', 'noopener noreferrer');
      await look('copilot');
      await copilot.getByRole('button', { name: answers.panel.questions[3].label }).click();
      await expect(copilot.getByText(answers.rewrite.rewrites[0].title!)).toBeVisible();
      await look('copilot-rewrite');
    });
  }
}

for (const size of sizes) {
  test(`Quick Check rewrite is opt-in and fits at ${size.width}px`, async ({ page, baseURL }) => {
    await page.setViewportSize(size);
    await page.addInitScript({ path: axePath });
    await serve(page, 'seller', 'vi', baseURL!);
    const offered = { code: 'synthetic-fix', source: 'ADR-037', field: 'title', action: 'REWRITE',
      before: 'Mug mug', after: 'Ceramic mug', description: 'Gợi ý đã kiểm tra' };
    const id = '00000000-0000-4000-8000-000000000001';
    let rewrites = 0;
    await page.route(/\/app-api\/check\/listings(?:\/|$)/, route => {
      const path = new URL(route.request().url()).pathname;
      const endpoint = path.slice('/app-api/check/listings'.length);
      const data = (value: unknown) => route.fulfill({ json: { data: value, meta: {} } });
      if (endpoint === '') return data({ marketplaces: [{ code: 'AMAZON', label: 'Amazon' }], productTypes: [{ code: '', label: 'Mug' }],
        marketplace: 'AMAZON', productType: '', maxRows: 10, rewriteEnabled: true, disclaimer: 'Chỉ tham khảo.' });
      if (endpoint === '/scan') return data({ id, marketplace: 'AMAZON', counts: { total: 1, ready: 0, warning: 0, blocked: 1, unreadable: 0 },
        cachedRows: 0, estimate: { findings: 1, minutes: 2 }, rows: [{ index: 1, line: 2, level: 'BLOCKED', fixes: [],
          findings: [{ position: -1, pack: 'listing-rules', ruleId: 'repeat', level: 'error', field: 'title', message: 'Từ lặp', evidence: 'Mug mug' }] }] });
      if (endpoint === '/rewrite') {
        expect(route.request().postDataJSON()).toEqual({ id, row: 1 });
        rewrites++;
        return data([offered]);
      }
      if (endpoint === '/preview-fix') return data({ levelBefore: 'BLOCKED', levelAfter: 'READY', verification: 'RECHECKED',
        before: { title: 'Mug mug' }, after: { title: 'Ceramic mug' }, applicable: true, resolved: [], remaining: [], newWords: [] });
      return route.fulfill({ status: 404, json: {} });
    });

    await page.goto('/app/check');
    await page.getByRole('textbox', { name: 'Bảng listing' }).fill('SKU\tTitle\nSAMPLE-1\tMug mug');
    await page.getByRole('button', { name: 'Kiểm listing', exact: true }).click();
    await expect(page.getByText('Từ lặp')).toBeVisible();
    expect(rewrites).toBe(0);
    await page.getByRole('button', { name: 'Gợi ý chỉnh sửa' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'Đã hoàn thành' })).toBeVisible();
    expect(rewrites).toBe(1);
    await page.getByRole('button', { name: 'Kiểm tra lại' }).click();
    await expect(page.getByRole('button', { name: 'Áp dụng sửa' })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(size.width);
    const serious = await page.evaluate(async () =>
      (await (window as unknown as { axe: Axe }).axe.run(document, { resultTypes: ['violations'] })).violations
        .filter(violation => violation.impact === 'serious' || violation.impact === 'critical').map(violation => violation.id));
    expect(serious).toEqual([]);
  });
}
