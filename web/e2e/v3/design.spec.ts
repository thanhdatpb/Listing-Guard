import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import * as fixtures from './fixtures';
import type { Role } from './fixtures';

/**
 * "Chữ in trên thiết kế" (ADR-107) on the listing and on the review of a set, at 1440 and 390 px, in both languages and themes: the text keeps its lines,
 * the pictures are the ones of the listing, a confirmation is sent with the identity on the page, nothing overflows and axe finds nothing serious.
 * `LG_DESIGN_SHOTS=<folder>` also writes the pictures.
 */
const axePath = createRequire(import.meta.url).resolve('axe-core/axe.min.js');
type Locale = 'vi' | 'en';
type Axe = { run: (context: Document, options: object) => Promise<{ violations: { id: string; impact: string }[] }> };
const resources = new URL('../../../api/src/main/resources/', import.meta.url);

async function messages(locale: Locale) {
  const text = await readFile(new URL(locale === 'vi' ? 'messages_vi.properties' : 'messages.properties', resources), 'utf8');
  return Object.fromEntries(text.split(/\r?\n/).filter(line => line.startsWith('app.')).map(line => {
    const at = line.indexOf('=');
    return [line.slice(0, at), line.slice(at + 1)];
  }));
}

const coded = (code: string, label: string) => ({ code, label });
const detail = {
  id: 'jrs', sku: 'JRS-0412', textState: coded('ENTERED', 'Đã nhập chữ in'), state: coded('CHANGED', 'Thiết kế đã thay đổi'),
  text: 'Morning fuel\nBắt đầu ngày mới', noText: false, textConfirmed: 'dung@example.test đã gõ chữ này và xác nhận lúc 01/12 09:00.', approved: true, approvedAt: '01/12 10:00', previousKnown: true, previousText: 'Morning fuel\nEvening rest',
  diff: [{ kind: 'SAME', text: 'Morning fuel' }, { kind: 'REMOVED', text: 'Evening rest' }, { kind: 'ADDED', text: 'Bắt đầu ngày mới' }],
  pictures: { count: 1, addedSinceApproval: ['p1'], removedSinceApproval: 1, addedSinceReview: [], removedSinceReview: 0 },
  warnings: [coded('PICTURE_NO_TEXT', 'Không đọc thấy chữ trong một ảnh. Điều này không có nghĩa thiết kế an toàn.')],
  canDeclare: false, canConfirm: true, canRevoke: true, whyNot: null, identity: 'seen-identity',
  history: [{ outcome: coded('CONFIRMED', 'Đã xác nhận'), by: 'huy@example.test', at: '01/12 10:00', text: 'Morning fuel\nEvening rest', noText: false, pictures: 1 }],
};
const design = { required: true, rows: [{ id: 'jrs', sku: 'JRS-0412', state: detail.state }, { id: 'red', sku: 'JRS-0412-RED', state: coded('NOT_REVIEWED', 'Chưa xác nhận thiết kế') }], selected: detail };
const images = {
  id: 'jrs', sku: 'JRS-0412', canEdit: false, canAdd: false, max: 8, maxMegabytes: 10, maxMegapixels: 40, aiDeclaration: false, pending: false,
  items: [{ id: 'p1', kind: 'DESIGN', kindLabel: 'Thiết kế', mime: 'image/png', width: 900, height: 1200, kilobytes: 80, containsAiPerson: null, aiFinding: null, marks: [],
    text: { status: 'EMPTY', statusLabel: 'Không đọc thấy chữ', canReread: false, lines: [], checked: true, findings: [] } }],
};
const review = {
  id: 'jrs', project: 'b0000000-0000-4000-8000-000000000001', sku: 'JRS-0412', title: 'Áo jersey crop top nữ', account: 'Kestrel Lane', marketplace: 'Amazon US',
  brand: '', statusCode: 'IN_REVIEW', status: 'Chờ duyệt', round: 'r1', sentBy: 'lan@example.test', sentAt: '02/12 09:00', own: false, canOpenGate: false,
  blockedRows: [], unapproved: 1, fresh: 0, changed: 1, newComments: 0, allColumns: false, columns: [], rows: [], grid: [], next: 0, comments: [], sentences: [],
  canManageSentences: false, nextSet: null, setHref: '/app/listings/jrs',
};

async function serve(page: Page, role: Role, locale: Locale, baseURL: string, sent: unknown[]) {
  const words = await messages(locale);
  const origin = new URL(baseURL).origin;
  await page.route(url => url.origin !== origin, route => route.abort('blockedbyclient'));
  await page.route('**/app-api/**', async route => {
    const path = new URL(route.request().url()).pathname.replace('/app-api', '');
    const data = (value: unknown) => route.fulfill({ json: { data: value, meta: {} } });
    if (path === '/nav') return route.fulfill({ json: fixtures.frame(role, locale) });
    if (path === '/messages') return route.fulfill({ json: { locale, messages: words } });
    if (path === '/listings/jrs') return data(fixtures.listingPage);
    if (path === '/review/jrs') return data(review);
    if (path === '/listings/jrs/design') return data(design);
    if (path === '/listings/jrs/images') return data(images);
    if (path === '/listings/jrs/design/confirm') {
      sent.push(route.request().postDataJSON());
      return data({ outcome: 'DONE', notice: 'Đã xác nhận thiết kế.' });
    }
    if (path.endsWith('/file')) {
      return route.fulfill({ body: '<svg xmlns="http://www.w3.org/2000/svg" width="300" height="400"><rect width="300" height="400" fill="#eceae5"/></svg>', contentType: 'image/svg+xml' });
    }
    return route.fulfill({ status: 404, json: {} });
  });
}

const screens = [
  { name: 'listing', role: 'seller' as Role, path: '/app/listings/jrs', closed: true },
  { name: 'review', role: 'lead' as Role, path: '/app/review/jrs', closed: false },
];

for (const locale of ['vi', 'en'] as const) {
  for (const screen of screens) {
    for (const size of [{ width: 1440, height: 980 }, { width: 390, height: 844 }]) {
      test(`design of the ${screen.name} in ${locale} at ${size.width}`, async ({ page, baseURL }) => {
        const sent: unknown[] = [];
        await page.addInitScript({ path: axePath });
        await page.setViewportSize(size);
        await serve(page, screen.role, locale, baseURL!, sent);
        await page.goto(screen.path);
        const panel = page.locator('details.design');
        if (screen.closed) await panel.locator('summary').click();
        const current = panel.locator('h3 + .design-text').first();
        await expect(current).toHaveText('Morning fuel\nBắt đầu ngày mới', { useInnerText: true });
        await expect(current).toHaveCSS('white-space', 'pre-wrap');
        await expect(panel.getByText('dung@example.test đã gõ chữ này và xác nhận')).toBeVisible();
        await expect(panel.locator('del')).toContainText('Evening rest');
        await expect(panel.locator('ins')).toContainText('Bắt đầu ngày mới');
        await expect(panel.locator('img')).toHaveAttribute('src', '/app-api/listings/jrs/images/p1/file');

        for (const colorScheme of ['light', 'dark'] as const) {
          await page.emulateMedia({ colorScheme });
          expect(await page.evaluate(() => document.documentElement.scrollWidth), 'horizontal overflow').toBeLessThanOrEqual(size.width);
          const serious = await page.evaluate(async () => (await (window as unknown as { axe: Axe }).axe.run(document, { resultTypes: ['violations'] })).violations
            .filter(found => found.impact === 'serious' || found.impact === 'critical').map(found => found.id));
          expect.soft(serious, `axe, ${colorScheme}`).toEqual([]);
          if (process.env.LG_DESIGN_SHOTS) {
            await panel.screenshot({ path: `${process.env.LG_DESIGN_SHOTS}/design-${screen.name}-${size.width}-${locale}-${colorScheme}.png` });
          }
        }

        await panel.getByRole('button', { name: (await messages(locale))['app.design.confirm'] }).click();
        await expect(panel.getByRole('status')).toContainText('Đã xác nhận thiết kế.');
        expect(sent).toEqual([{ identity: 'seen-identity' }]);
      });
    }
  }
}
