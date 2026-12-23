import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { expect, test } from '@playwright/test';
import type { Frame, Page } from '@playwright/test';
import type { ListingPreview } from '../../src/api/client';
import { amazon, etsy, pictures } from '../../src/preview/sample';
import * as fixtures from './fixtures';

/**
 * "Xem trước" of a listing (ADR-121) at 1280 and 390 px under the policies of AppWebPolicy, as the server sends them: nothing breaks a policy, nothing scrolls
 * sideways in the page or in the frame, the frame asks for pictures and for nothing else, and it leads nowhere. `LG_PREVIEW_SHOTS=<folder>` also writes the
 * pictures.
 */
const axePath = createRequire(import.meta.url).resolve('axe-core/axe.min.js');
type Locale = 'vi' | 'en';
type Axe = { run: (context: object, options: object) => Promise<{ violations: { id: string; impact: string; nodes: { target: unknown[] }[] }[] }> };
const root = new URL('../../../', import.meta.url);
const resources = new URL('api/src/main/resources/', root);

const shots = process.env.LG_PREVIEW_SHOTS;

// a scroll bar that takes its own room, as on Windows: what is as wide as the window scrolls sideways beside it
test.use({ launchOptions: { executablePath: process.env.LG_CHROMIUM_PATH, ignoreDefaultArgs: shots ? [] : ['--hide-scrollbars'] } });

async function messages(locale: Locale) {
  const text = await readFile(new URL(locale === 'vi' ? 'messages_vi.properties' : 'messages.properties', resources), 'utf8');
  return Object.fromEntries(text.split(/\r?\n/).filter(line => line.startsWith('app.')).map(line => {
    const at = line.indexOf('=');
    return [line.slice(0, at), line.slice(at + 1)];
  }));
}

/** The two policies, from the class the server takes them from. */
async function policies() {
  const source = await readFile(new URL('api/src/main/java/com/thanhdatpb/listingguard/api/app/web/AppWebPolicy.java', root), 'utf8');
  const value = /String VALUE = ((?:\s*\+?\s*"[^"]*")+);/.exec(source)![1];
  const page = [...value.matchAll(/"([^"]*)"/g)].map(part => part[1]).join('');
  const [, from, to] = /FRAME_VALUE = VALUE\.replace\("([^"]*)", "([^"]*)"\)/.exec(source)!;
  expect(page).toContain("style-src 'self';");
  return { page, frame: page.replace(from, to) };
}

const picture = '<svg xmlns="http://www.w3.org/2000/svg" width="1200" height="1200"><rect width="1200" height="1200" fill="#e7ded0"/><circle cx="600" cy="600" r="380" fill="#b9a68b"/></svg>';

async function open(page: Page, locale: Locale, preview: ListingPreview, query = '') {
  const words = await messages(locale);
  const policy = await policies();
  const violations: string[] = [];
  const asked: string[] = [];
  const origin = new URL(test.info().project.use.baseURL!).origin;
  await page.exposeFunction('violated', (what: string) => { violations.push(what); });
  await page.addInitScript(() => document.addEventListener('securitypolicyviolation', event =>
    (window as unknown as { violated: (what: string) => void }).violated(`${event.violatedDirective} in ${location.pathname}: ${event.blockedURI} ${event.sample}`)));
  await page.addInitScript({ path: axePath });
  page.on('request', request => {
    if (!request.isNavigationRequest() && request.frame() !== page.mainFrame()) asked.push(new URL(request.url()).pathname);
  });
  await page.route(url => url.origin !== origin, route => { asked.push(route.request().url()); return route.abort('blockedbyclient'); });
  await page.route(url => url.pathname.startsWith('/app/') && !url.pathname.startsWith('/app/assets/'), async route => {
    const response = await route.fetch();
    const frame = new URL(route.request().url()).pathname === '/app/preview-frame';
    await route.fulfill({ response, headers: { ...response.headers(), 'content-security-policy': frame ? policy.frame : policy.page, 'x-frame-options': frame ? 'SAMEORIGIN' : 'DENY' } });
  });
  await page.route('**/brand/**', async route => {
    const path = new URL(route.request().url()).pathname.slice(1);
    await route.fulfill({ body: await readFile(new URL('static/' + path, resources)), contentType: path.endsWith('.svg') ? 'image/svg+xml' : 'font/woff2' });
  });
  await page.route('**/app-api/**', async route => {
    const path = new URL(route.request().url()).pathname.replace('/app-api', '');
    const data = (value: unknown) => route.fulfill({ json: { data: value, meta: {} } });
    if (path === '/nav') return route.fulfill({ json: fixtures.frame('seller', locale) });
    if (path === '/messages') return route.fulfill({ json: { locale, messages: words } });
    if (path === '/listings/jrs') return data(fixtures.listingPage);
    if (path === '/listings/jrs/preview') return data({ ...preview, id: 'jrs' });
    if (/^\/listings\/[^/]+\/images\/[^/]+\/file$/.test(path)) return route.fulfill({ body: picture, contentType: 'image/svg+xml' });
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto('/app/listings/jrs/preview' + query);
  await expect(page.locator('html')).toHaveAttribute('lang', locale);
  const inside = page.frameLocator('iframe');
  await expect(inside.getByRole('heading', { level: 1, name: preview.product.title! })).toBeVisible();
  const frame = page.frames().find(found => found.url().endsWith('/app/preview-frame'))!;
  return { words, violations, asked, inside, frame };
}

/** How far a document scrolls sideways, and what sticks out of it. */
async function straight(where: Frame, name: string) {
  const found = await where.evaluate(() => {
    const width = document.documentElement.clientWidth;
    return { over: document.documentElement.scrollWidth - width, outside: [...document.querySelectorAll('body *')].filter(element => element.getBoundingClientRect().right > width + 0.5)
      .map(element => `${element.tagName.toLowerCase()}.${String(element.className)}`).slice(0, 6) };
  });
  expect(found.over, `${name} scrolls sideways: ${found.outside.join(' | ')}`).toBeLessThanOrEqual(0);
}

const serious = (where: Frame, exclude: string[]) => where.evaluate(async exclude => (await (window as unknown as { axe: Axe }).axe.run({ include: ['html'], exclude }, { resultTypes: ['violations'] })).violations
  .filter(found => found.impact === 'serious' || found.impact === 'critical')
  .map(found => `${found.id}: ${found.nodes.slice(0, 5).map(node => node.target.join(' ')).join(' | ')} (${found.nodes.length})`), exclude);

/** What stays in the frame as the Studio draws it: the scenery that nobody can reach, and two pale greys, of the words of an empty slot and of one line above a heading. */
const scenery = ['[inert]', '[data-zone][title]', '.tracking-wider'];

const sizes = [{ width: 1280, height: 900 }, { width: 390, height: 844 }];
const listings = { amazon: { ...amazon, pictures: pictures(7) }, etsy: { ...etsy, pictures: pictures(3) } };

test('the zoom panel of an Amazon picture lies above the columns beside it, in both layouts that have one', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const { words, inside, frame } = await open(page, 'en', listings.amazon);
  for (const code of ['HOME_VERTICAL', 'HOME_HORIZONTAL']) {
    await page.getByRole('combobox', { name: words['app.preview.layout'] }).selectOption(code);
    await page.mouse.move(0, 0);
    await expect(inside.getByTestId('zoom-panel')).toHaveCount(0);
    await inside.locator('[data-amazon-gallery-column] [style*="crosshair"]').filter({ visible: true }).hover();
    await expect(inside.getByTestId('zoom-panel')).toBeVisible();
    const found = await frame.evaluate(() => {
      const panel = document.querySelector('[data-testid="zoom-panel"]')!;
      const box = panel.getBoundingClientRect();
      const beside = document.querySelector('[data-amazon-gallery-column]')!.nextElementSibling!.getBoundingClientRect();
      const points = [0.05, 0.35, 0.65, 0.95].flatMap(x => [0.05, 0.35, 0.65, 0.95].map(y => [box.left + box.width * x, box.top + box.height * y]))
        .filter(([x, y]) => x < window.innerWidth && y < window.innerHeight);
      return { over: Math.min(box.right, beside.right) - Math.max(box.left, beside.left), seen: points.length, covered: points.filter(([x, y]) => !panel.contains(document.elementFromPoint(x, y))).length };
    });
    expect(found.over, `${code}: the panel opens over the next column`).toBeGreaterThan(100);
    expect(found.seen, code).toBeGreaterThan(7);
    expect(found.covered, `${code}: places of the panel that something covers`).toBe(0);
  }
});

test('on a phone the price, the title and the choices of an Etsy listing come before the reviews and the shop, on a computer they stand beside them', async ({ page }) => {
  const preview = { ...listings.etsy, variants: amazon.variants };
  const { words, inside } = await open(page, 'en', preview);
  const main = inside.getByRole('main');
  const places = { price: main.getByText('$18.00').first(), title: main.getByRole('heading', { level: 1 }), size: main.getByRole('combobox', { name: 'Size' }), asked: main.getByText('Type the name to print'),
    reviews: main.getByRole('heading', { name: 'Reviews for this item' }), shop: main.getByRole('heading', { name: 'Kestrel Lane' }) };
  const where = async () => Object.fromEntries(await Promise.all(Object.entries(places).map(async ([name, place]) => [name, (await place.boundingBox())!] as const)));
  const wide = await where();
  expect(wide.title.x, 'beside the gallery').toBeGreaterThan(wide.reviews.x + 300);
  expect(wide.title.y).toBeLessThan(wide.reviews.y);
  await page.getByRole('button', { name: words['app.preview.device.phone'], exact: true }).click();
  await expect.poll(async () => { const { title, reviews } = await where(); return Math.abs(title.x - reviews.x) < 40; }).toBe(true);
  const narrow = await where();
  const order = ['price', 'title', 'size', 'asked', 'reviews', 'shop'];
  expect(Object.keys(narrow).sort((a, b) => narrow[a].y - narrow[b].y)).toEqual(order);
});

for (const [name, preview] of Object.entries(listings)) {
  for (const size of sizes) {
    for (const locale of ['vi', 'en'] as const) {
      test(`${name} at ${size.width}, ${locale}: no policy is broken and nothing scrolls sideways`, async ({ page }) => {
        await page.setViewportSize(size);
        const { words, violations, asked, inside, frame } = await open(page, locale, preview);
        await expect(page.getByRole('link', { name: words['app.preview.tab'], exact: true })).toHaveAttribute('aria-current', 'page');

        for (const device of ['desktop', 'phone'] as const) {
          await page.getByRole('button', { name: words['app.preview.device.' + device], exact: true }).click();
          await expect.poll(() => frame.evaluate(() => window.innerWidth)).toBe(device === 'phone' ? 390 : 1280);
          for (const layout of preview.layouts.length > 0 ? preview.layouts : [{ code: '' }]) {
            if (layout.code) await page.getByRole('combobox', { name: words['app.preview.layout'] }).selectOption(layout.code);
            const shown = `${name}, ${device} ${layout.code}`;
            // every picture that is drawn has arrived
            await expect.poll(() => frame.evaluate(() => [...document.images].filter(image => image.getClientRects().length > 0 && image.naturalWidth === 0).length), shown).toBe(0);
            await frame.evaluate(() => document.fonts.ready);
            await straight(page.mainFrame(), shown + ', the tab');
            await straight(frame, shown + ', the frame');
            if (shots) {
              await page.screenshot({ path: `${shots}/${name}-${size.width}-${locale}-${device}${layout.code && '-' + layout.code.toLowerCase()}.png`, fullPage: true, animations: 'disabled' });
            }
          }
        }

        for (const colorScheme of ['light', 'dark'] as const) {
          await page.emulateMedia({ colorScheme });
          expect.soft(await serious(page.mainFrame(), ['iframe']), `axe on the tab, ${colorScheme}`).toEqual([]);
        }
        expect.soft(await serious(frame, scenery), 'axe in the frame').toEqual([]);

        // an issue is chosen from the keyboard, at the end of the page and with the marks off: they come back and the frame goes to the place
        const marks = page.getByRole('checkbox', { name: words['app.preview.marks'], exact: true });
        await marks.click();
        await expect(marks).not.toBeChecked();
        await expect(inside.locator('mark')).toHaveCount(0);
        await frame.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
        await expect(inside.getByRole('heading', { level: 1 }).filter({ visible: true })).not.toBeInViewport();
        await page.getByRole('button', { name: /registered mark/ }).focus();
        await page.keyboard.press('Enter');
        await expect(inside.locator('mark[data-focus]').filter({ visible: true }).first()).toBeInViewport();

        // the way past the frame, and none of its links and buttons leads anywhere
        await page.getByRole('button', { name: words['app.preview.skip'], exact: true }).focus();
        await page.keyboard.press('Enter');
        await expect(page.getByRole('complementary', { name: words['app.preview.issues'], exact: true })).toBeFocused();
        await frame.evaluate(() => document.querySelectorAll<HTMLElement>('a, button').forEach(control => control.click()));
        expect(new URL(frame.url()).pathname + new URL(frame.url()).hash).toBe('/app/preview-frame');
        expect(page.frames()).toHaveLength(2);
        expect(asked.filter(path => !/^\/(app\/assets|brand\/fonts)\/|^\/app-api\/listings\/[^/]+\/images\/[^/]+\/file$/.test(path)), 'what the frame asks for').toEqual([]);

        expect(violations).toEqual([]);
        // the policies were in force all along: a style of the kind that they forbid is refused and noticed in both
        for (const where of [page.mainFrame(), frame]) {
          await where.evaluate(() => document.head.append(Object.assign(document.createElement('style'), { textContent: 'body { outline: 0 }' })));
        }
        await expect.poll(() => violations.length).toBe(2);
      });
    }
  }
}
