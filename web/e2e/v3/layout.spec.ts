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
type Axe = { run: (context: Document, options: object) => Promise<{ violations: { id: string; impact: string; nodes: { target: unknown[] }[] }[] }> };
const root = new URL('../../../', import.meta.url);
const shots = fileURLToPath(new URL('docs/ui-baseline/2026-12-v3-alignment/', root));
const resources = new URL('api/src/main/resources/', root);

/** The app words of the Vietnamese bundle, as /app-api/messages serves them. */
async function messages() {
  const text = await readFile(new URL('messages_vi.properties', resources), 'utf8');
  return Object.fromEntries(text.split(/\r?\n/).filter(line => line.startsWith('app.')).map(line => {
    const at = line.indexOf('=');
    return [line.slice(0, at), line.slice(at + 1).replace(/\\u([0-9a-fA-F]{4})/g, (_all, hex) => String.fromCharCode(parseInt(hex, 16)))];
  }));
}

/** A grey 3:4 picture: the sketches draw pictures as placeholders too. */
const picture = '<svg xmlns="http://www.w3.org/2000/svg" width="300" height="400"><rect width="300" height="400" fill="#eceae5"/></svg>';

async function serve(page: Page, role: Role) {
  const words = await messages();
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
    const path = new URL(route.request().url()).pathname.replace('/app-api', '');
    const post = route.request().method() === 'POST';
    const data = (value: unknown) => route.fulfill({ json: { data: value, meta: {} } });
    if (path === '/nav') return route.fulfill({ json: fixtures.frame(role) });
    if (path === '/messages') return route.fulfill({ json: { locale: 'vi', messages: words } });
    if (path === '/listings') return data(fixtures.listings);
    if (path === '/listings/jrs') return data(fixtures.listingPage);
    if (path === '/listings/jrs/images') return data(fixtures.listingImages);
    if (path.endsWith('/file')) return route.fulfill({ body: picture, contentType: 'image/svg+xml' });
    if (path === '/trademark') return data(fixtures.trademark);
    if (path === '/check/keywords') return data(post ? fixtures.keywordResult : fixtures.keywordContext);
    if (path === '/review') return data(fixtures.reviewQueue);
    if (path === '/settings/accounts') return data(fixtures.settingsAccounts);
    return route.fulfill({ status: 404, json: {} });
  });
}

type Screen = { shot: string; role: Role; path: string; ready: (page: Page) => Promise<unknown> };

const heading = (name: string | RegExp) => (page: Page) => expect(page.getByRole('heading', { level: 1, name })).toBeVisible();

const screens: Screen[] = [
  { shot: '04-listing', role: 'seller', path: '/app/listings', ready: heading('Listing') },
  { shot: '06-sua-listing-noi-dung', role: 'seller', path: '/app/listings/jrs', ready: heading(/JRS-0412|Áo jersey/) },
  { shot: '07-sua-listing-anh', role: 'seller', path: '/app/listings/jrs/images', ready: page => expect(page.getByRole('img').nth(6)).toBeVisible() },
  { shot: '08-trademark', role: 'seller', path: '/app/trademark', ready: heading('Trademark') },
  { shot: '09-kiem-tu-khoa', role: 'seller', path: '/app/check/keywords', ready: async page => {
    await page.getByRole('textbox').first().fill('game day crop top\nsunvale jersey women\nretro football tee\nnorthpeak hiking mug');
    await page.locator('[data-primary]').click();
    await expect(page.getByText('sunvale jersey women', { exact: true })).toBeVisible();
  } },
  { shot: '11-lead-duyet', role: 'lead', path: '/app/review', ready: heading('Duyệt') },
  { shot: '13-lead-cai-dat', role: 'lead', path: '/app/projects/accounts', ready: page => expect(page.getByText('Kestrel Lane').first()).toBeVisible() },
];

for (const screen of screens) {
  for (const size of [{ width: 1440, height: 980 }, { width: 390, height: 844 }]) {
    test(`${screen.shot} at ${size.width}: no overflow, no wrapping row of tabs`, async ({ page }) => {
      await page.setViewportSize(size);
      await page.emulateMedia({ colorScheme: 'light' });
      await serve(page, screen.role);
      await page.addInitScript({ path: axePath });
      await page.goto(screen.path);
      await screen.ready(page);
      await page.evaluate(() => document.fonts.ready);
      await page.waitForLoadState('networkidle');
      if (process.env.LG_V3_SHOTS) await page.screenshot({ path: `${shots}${screen.shot}-${size.width}.png`, fullPage: true });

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
        .map(element => `${element.tagName.toLowerCase()}.${element.className} ${Math.round(element.getBoundingClientRect().right)}`).slice(0, 8), size.width);
      expect(await page.evaluate(() => document.documentElement.scrollWidth), 'horizontal overflow: ' + outside.join(', ')).toBeLessThanOrEqual(size.width);
      // one row: every item of a row of tabs, of the main menu and (on a wide screen it is a column) of the settings menu starts at the same height
      const rows = '[role="tablist"], .nav, .tabs' + (size.width >= 900 ? '' : ', .side-menu');
      const wrapped = await page.evaluate(selector => [...document.querySelectorAll(selector)]
        .filter(row => new Set([...row.children].map(child => Math.round(child.getBoundingClientRect().top))).size > 1)
        .map(row => row.getAttribute('aria-label') ?? row.className), rows);
      expect(wrapped, 'rows that wrap').toEqual([]);
      if (size.width === 1440) await expect(page.locator('.top details:not(.personal)'), 'no overflow chevron').toHaveCount(0);
      for (const colorScheme of ['light', 'dark'] as const) {
        await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' });
        const serious = await page.evaluate(async () => (await (window as unknown as { axe: Axe }).axe.run(document, { resultTypes: ['violations'] })).violations
          .filter(found => found.impact === 'serious' || found.impact === 'critical')
          .map(found => `${found.id}: ${found.nodes.slice(0, 4).map(node => node.target.join(' ')).join(' | ')} (${found.nodes.length})`));
        expect.soft(serious, `axe, ${colorScheme}`).toEqual([]);
      }
    });
  }
}
