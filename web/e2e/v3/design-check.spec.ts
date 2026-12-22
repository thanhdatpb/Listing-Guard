import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

/**
 * "Kiểm thiết kế" (ADR-111) at 1440 and 390 px, in both languages and themes: the list with the form of a person who only checks designs, a result whose
 * picture was not read in full (never "Ổn"), and the result a lead sees with what was found and the attachment to a listing. The caveat is on every page,
 * nothing overflows and axe finds nothing serious. The list is also seen with several designs of which one was refused (ADR-120). Every answer and picture is made up here. `LG_DESIGN_CHECK_SHOTS=<folder>` also writes the pictures.
 */
const axePath = createRequire(import.meta.url).resolve('axe-core/axe.min.js');
type Locale = 'vi' | 'en';
type Who = 'designer' | 'lead';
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
const project = 'b0000000-0000-4000-8000-000000000001';
const link = (code: string, label: string, href: string) => ({ item: coded(code, label), tabs: [{ item: coded(code, label), href }], counts: [] });

function frame(who: Who, locale: Locale, words: Record<string, string>) {
  const english = locale === 'en';
  const check = link('DESIGN_CHECK', words['app.nav.designcheck'], '/app/design-check');
  const designer = who === 'designer';
  const roleLabel = designer ? words['app.web.role.designer'] : english ? 'Project lead' : 'Quản lý project';
  return {
    csrfToken: 'synthetic',
    nav: {
      home: designer ? '/app/design-check' : '/app/review', project: designer ? 'all' : project, locale, clientDisplayName: 'Demo', roleLabel,
      displayName: designer ? 'Mai' : 'Huy', screens: { DESIGN_ONLY: designer },
      groups: designer ? [check] : [link('PROJECT_STATUS', english ? 'Overview' : 'Tổng quan', '/app/overview'), link('REVIEW', english ? 'Review' : 'Duyệt', '/app/review'),
        link('LISTINGS', english ? 'Listings' : 'Listing', '/app/listings'), check],
      viewer: { accountId: 'a', email: designer ? 'mai@example.test' : 'huy@example.test', clientRole: coded('MEMBER', english ? 'Member' : 'Thành viên'),
        projects: designer ? [] : [{ id: project, name: 'Project Global', code: 'GLOBAL', enabled: true, role: coded('LEAD', roleLabel) }] },
    },
  };
}

function data(locale: Locale, words: Record<string, string>) {
  const english = locale === 'en';
  const level = (code: string) => words['app.level.' + code.toLowerCase()];
  const unreadLabel = english ? 'Not read yet' : 'Chưa đọc';
  const list = {
    projects: [{ id: project, name: 'Project Global', enabled: true, everyone: false }], canUpload: true, maxMegabytes: 10, maxMegapixels: 25, nameMax: 120,
    textMax: 2000, batchMax: 20, readingOn: true, pending: false, objectsOn: false, newest: 200, cut: false,
    filters: [['ALL', words['app.designcheck.filter.all'], 3], ['FIX', level('FIX'), 1], ['WATCH', level('WATCH'), 1], ['OK', level('OK'), 1],
      ['UNFINISHED', words['app.designcheck.filter.unfinished'], 1]].map(([code, label, count]) => ({ code, label, count })),
    items: [
      { id: 'unread', name: 'Spring mug, front', project: 'Project Global', marketplace: 'ETSY', level: 'WATCH', levelLabel: level('WATCH'), unfinished: true, readFull: false,
        readLabel: unreadLabel, createdAt: '22/12/2026 10:05', uploader: null },
      { id: 'found', name: 'Quilt night tee', project: 'Project Global', marketplace: 'AMAZON', level: 'FIX', levelLabel: level('FIX'), unfinished: false, readFull: true,
        readLabel: english ? 'Read' : 'Đã đọc', createdAt: '22/12/2026 09:40', uploader: null },
      { id: 'ok', name: 'Plain words poster', project: 'Project Global', marketplace: 'ETSY', level: 'OK', levelLabel: level('OK'), unfinished: false, readFull: true,
        readLabel: english ? 'Read' : 'Đã đọc', createdAt: '21/12/2026 16:20', uploader: null },
    ],
  };
  const groups = (watch: object[], fix: object[] = []) => [
    { level: 'FIX', label: level('FIX'), findings: fix }, { level: 'WATCH', label: level('WATCH'), findings: watch }, { level: 'OK', label: level('OK'), findings: [] }];
  const unreadNote = words['app.designcheck.note.unread'];
  const unread = {
    id: 'unread', name: 'Spring mug, front', projectId: project, project: 'Project Global', marketplace: 'ETSY', level: 'WATCH', levelLabel: level('WATCH'),
    complete: false, notes: [unreadNote], readStatus: 'UNREAD', readLabel: unreadLabel, readFull: false, lines: [], typedText: 'Spring is here\nsince forever',
    groups: groups([{ levelLabel: english ? 'Warning' : 'Cảnh báo', message: unreadNote, where: words['app.designcheck.where.picture'],
      source: english ? 'Text on the picture' : 'Chữ trên ảnh', mark: null, suggestion: null }]),
    width: 900, height: 1200, kilobytes: 84, createdAt: '22/12/2026 10:05', checkedAt: '22/12/2026 10:05', uploader: null, pending: false,
    canRecheck: true, canReadAgain: false, canAttach: false,
  };
  const found = {
    ...unread, id: 'found', name: 'Quilt night tee', marketplace: 'AMAZON', level: 'FIX', levelLabel: level('FIX'), complete: true, notes: [], readStatus: 'DONE',
    readLabel: english ? 'Read' : 'Đã đọc', readFull: true, lines: [{ text: 'ZORVEX QUILT', unsure: false }, { text: 'night owl club', unsure: true }],
    typedText: 'Zorvex Quilt\nnight owl club', uploader: 'mai@example.test', canAttach: true,
    // ADR-119: like a design that was taken down, with the form of a lead and one line that was taken back
    takenDown: { level: 'WATCH', levelLabel: level('WATCH'), message: words['app.takedown.near'].replace('{0}', '01/12/2026'), href: '/design-check/ok' },
    takedowns: {
      canRecord: true, marketplace: 'AMAZON', today: '2026-12-22', noteMax: 300,
      reasons: ['trademark', 'copyright', 'likeness', 'other'].map(code => ({ code: code.toUpperCase(), label: words['app.takedown.reason.' + code] })),
      entries: [{ id: 'd2', facts: 'Amazon · 20/12/2026 · ' + words['app.takedown.reason.trademark'], note: 'A made-up note about a made-up case', compared: words['app.takedown.compared'].replace('{0}', '1'),
        recorded: words['app.takedown.recorded.by'].replace('{0}', '21/12/2026 09:10').replace('{1}', 'huy@example.test'), undone: null },
      { id: 'd1', facts: 'Etsy · 18/12/2026 · ' + words['app.takedown.reason.other'], note: null, compared: words['app.takedown.compared'].replace('{0}', '1'),
        recorded: words['app.takedown.recorded.by'].replace('{0}', '19/12/2026 08:00').replace('{1}', 'huy@example.test'),
        undone: words['app.takedown.undone.by'].replace('{0}', '19/12/2026 08:05').replace('{1}', 'huy@example.test') }],
    },
    groups: groups([], [
      { levelLabel: english ? 'High' : 'Cao', message: english ? 'The printed text contains a mark on the watchlist.' : 'Chữ in trên thiết kế có nhãn hiệu trong danh sách theo dõi.',
        where: words['app.designcheck.where.typed'], source: english ? 'Watchlist' : 'Danh sách theo dõi', mark: 'Zorvex Quilt',
        suggestion: english ? 'Remove the mark from the design.' : 'Bỏ nhãn hiệu khỏi thiết kế.' },
      { levelLabel: english ? 'High' : 'Cao', message: english ? 'The text on the picture contains a mark on the watchlist.' : 'Chữ trên ảnh có nhãn hiệu trong danh sách theo dõi.',
        where: words['app.designcheck.where.picture'], source: english ? 'Watchlist' : 'Danh sách theo dõi', mark: 'Zorvex Quilt', suggestion: null }]),
  };
  return { list, unread, found };
}

/** A made-up design: a plain card with two lines of made-up words. */
const picture = '<svg xmlns="http://www.w3.org/2000/svg" width="900" height="1200" viewBox="0 0 900 1200"><rect width="900" height="1200" fill="#f3efe6"/>'
  + '<rect x="150" y="300" width="600" height="600" rx="40" fill="#2f4858"/><text x="450" y="580" font-family="sans-serif" font-size="64" fill="#f3efe6" '
  + 'text-anchor="middle">SPRING</text><text x="450" y="670" font-family="sans-serif" font-size="40" fill="#f3efe6" text-anchor="middle">is here</text></svg>';

async function serve(page: Page, who: Who, locale: Locale, baseURL: string, sent: unknown[]) {
  const words = await messages(locale);
  const made = data(locale, words);
  const origin = new URL(baseURL).origin;
  await page.route(url => url.origin !== origin, route => route.abort('blockedbyclient'));
  await page.route('**/app-api/**', async route => {
    const url = new URL(route.request().url());
    const path = url.pathname.replace('/app-api', '');
    const answer = (value: unknown) => route.fulfill({ json: { data: value, meta: {} } });
    if (path === '/nav') return route.fulfill({ json: frame(who, locale, words) });
    if (path === '/messages') return route.fulfill({ json: { locale, messages: words } });
    if (path === '/design-checks' && route.request().method() === 'POST') {
      // the name the person gave decides; the body is searched for the name of a file, which must not be there
      const body = route.request().postDataBuffer()?.toString('utf8') ?? '';
      sent.push(body);
      return answer(body.includes('Night owl') ? { outcome: 'REJECTED', notice: words['app.designcheck.error.busy'], id: null, listingId: null }
        : { outcome: 'DONE', notice: 'ok', id: 'found', listingId: null });
    }
    if (path === '/design-checks') return answer(made.list);
    if (path.endsWith('/file')) return route.fulfill({ body: picture, contentType: 'image/svg+xml' });
    if (path === '/design-checks/unread') return answer(made.unread);
    if (path === '/design-checks/found') return answer(made.found);
    if (path === '/design-checks/found/listings') {
      return answer({ items: [{ listingId: 'jrs', sku: url.searchParams.get('sku'), account: 'Kestrel Lane', marketplace: 'Amazon US' }] });
    }
    if (path === '/design-checks/found/attach') {
      sent.push(route.request().postDataJSON());
      return answer({ outcome: 'DONE', notice: words['app.designcheck.attach.text'], id: 'found', listingId: 'jrs' });
    }
    return route.fulfill({ status: 404, json: {} });
  });
}

const screens = [
  { name: 'list', who: 'designer' as Who, path: '/app/design-check' },
  { name: 'batch', who: 'designer' as Who, path: '/app/design-check' },
  { name: 'unread', who: 'designer' as Who, path: '/app/design-check/unread' },
  { name: 'found', who: 'lead' as Who, path: '/app/design-check/found' },
];

for (const locale of ['vi', 'en'] as const) {
  for (const screen of screens) {
    for (const size of [{ width: 1440, height: 980 }, { width: 390, height: 844 }]) {
      test(`design check ${screen.name} in ${locale} at ${size.width}`, async ({ page, baseURL }) => {
        const sent: unknown[] = [];
        const words = await messages(locale);
        await page.addInitScript({ path: axePath });
        await page.setViewportSize(size);
        await serve(page, screen.who, locale, baseURL!, sent);
        await page.goto(screen.path);
        const main = page.locator('main');
        await expect(main.getByRole('note')).toHaveText(words['app.designcheck.caveat']);
        if (screen.who === 'designer') {
          // nothing to pick and nothing to search for a person who only checks designs
          await expect(page.locator('select.project')).toHaveCount(0);
          await expect(page.locator('header.top nav a')).toHaveCount(1);
        }
        if (screen.name === 'batch') {
          const files = ['secret-one.png', 'secret-two.png', 'secret-three.png'].map(name => ({ name, mimeType: 'image/png', buffer: Buffer.from([137, 80, 78, 71]) }));
          await main.getByLabel(words['app.designcheck.upload.file']).setInputFiles(files);
          await main.getByLabel(words['app.designcheck.upload.name'] + ' 1', { exact: true }).fill('Spring mug, back, with a name that is long enough to need two lines on a phone');
          await main.getByLabel(words['app.designcheck.upload.name'] + ' 2', { exact: true }).fill('Night owl');
          await main.getByRole('button', { name: words['app.designcheck.upload.submit'] }).click();
          await expect(main.getByText(words['app.designcheck.error.busy'])).toBeVisible();
          await expect(main.getByRole('button', { name: words['app.designcheck.batch.retry'].replace('{0}', '1') })).toBeVisible();
          await expect(main.getByRole('link', { name: new RegExp('^' + words['app.designcheck.batch.open']) })).toHaveCount(2);
          expect(sent).toHaveLength(3);
          expect(sent.join('\n')).not.toContain('secret-');
        } else if (screen.name === 'list') {
          await expect(main.getByRole('link', { name: 'Spring mug, front' })).toBeVisible();
          await expect(main.getByRole('button', { name: words['app.designcheck.upload.submit'] })).toBeVisible();
        } else if (screen.name === 'unread') {
          await expect(main.locator('.design-check-level')).toHaveAttribute('data-risk', 'WATCH');
          await expect(main.locator('.design-check-verdict .files-warn')).toHaveText(words['app.designcheck.note.unread']);
          await expect(main.locator('.design-check-typed')).toHaveCSS('white-space', 'pre-wrap');
        } else {
          await expect(main.locator('.design-check-level')).toHaveAttribute('data-risk', 'FIX');
          await expect(main.locator('q').first()).toHaveText('Zorvex Quilt');
          await expect(main.getByRole('link', { name: words['app.takedown.open'] })).toHaveAttribute('href', '/app/design-check/ok');
          await expect(main.getByRole('button', { name: words['app.takedown.submit'] })).toBeVisible();
          await expect(main.getByRole('link', { name: words['app.designcheck.previous'] + ': Spring mug, front' })).toHaveAttribute('href', '/app/design-check/unread');
          await expect(main.getByRole('link', { name: words['app.designcheck.next'] + ': Plain words poster' })).toHaveAttribute('href', '/app/design-check/ok');
        }
        await expect(main.locator('img')).toHaveCount(screen.name === 'list' || screen.name === 'batch' ? 0 : 1);

        for (const colorScheme of ['light', 'dark'] as const) {
          await page.emulateMedia({ colorScheme });
          expect(await page.evaluate(() => document.documentElement.scrollWidth), 'horizontal overflow').toBeLessThanOrEqual(size.width);
          const serious = await page.evaluate(async () => (await (window as unknown as { axe: Axe }).axe.run(document, { resultTypes: ['violations'] })).violations
            .filter(found => found.impact === 'serious' || found.impact === 'critical').map(found => found.id));
          expect.soft(serious, `axe, ${colorScheme}`).toEqual([]);
          if (process.env.LG_DESIGN_CHECK_SHOTS) {
            await page.screenshot({ path: `${process.env.LG_DESIGN_CHECK_SHOTS}/design-check-${screen.name}-${size.width}-${locale}-${colorScheme}.png`, fullPage: true });
          }
        }

        if (screen.name === 'found') {
          await main.getByLabel(words['app.designcheck.attach.sku']).fill('JRS-0412');
          await main.getByRole('button', { name: words['app.designcheck.attach.find'] }).click();
          await main.getByRole('button', { name: words['app.designcheck.attach.submit'] }).click();
          await expect(main.getByRole('link', { name: words['app.designcheck.attach.open'] })).toHaveAttribute('href', '/app/listings/jrs');
          expect(sent).toEqual([{ listingId: 'jrs' }]);
        }
      });
    }
  }
}
