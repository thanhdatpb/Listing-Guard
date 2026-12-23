import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

/**
 * "Kiểm thiết kế" (ADR-111, ADR-123) at 1440 and 390 px, in both languages and themes: the list of pictures with the form of a person who only checks designs, a
 * result whose picture was not read in full (never "Ổn"), and the result a lead sees with numbered marks on the picture, the things to do with the same numbers and
 * the attachment to a listing. The caveat is on every page, nothing overflows and axe finds nothing serious. The list is also seen with several designs of which one
 * was refused (ADR-120). Every answer and picture is made up here. `LG_DESIGN_CHECK_SHOTS=<folder>` also writes the pictures.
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
  const say = (key: string, ...values: (string | number)[]) => values.reduce<string>((text, value, at) => text.replace(`{${at}}`, String(value)), words['app.designcheck.' + key]);
  const unreadLabel = english ? 'Could not read' : 'Không đọc được ảnh';
  const watchlist = english ? 'Watchlist' : 'Danh sách theo dõi';
  const list = {
    projects: [{ id: project, name: 'Project Global', enabled: true, everyone: false }], canUpload: true, maxMegabytes: 10, maxMegapixels: 25, nameMax: 120,
    textMax: 2000, batchMax: 20, readingOn: true, pending: false, objectsOn: false, newest: 200, cut: false,
    filters: [['FIX', 1], ['ANSWER', 1], ['CHECKING', 0], ['OK', 1], ['ALL', 3]].map(([code, count]) => ({ code, label: say('filter.' + String(code).toLowerCase()), count })),
    items: [
      { id: 'unread', name: 'Spring mug, front', step: 'ANSWER', level: 'WATCH', levelLabel: level('WATCH'), why: say('missing.read'), next: say('do.self'), createdAt: '22/12/2026 10:05' },
      { id: 'found', name: 'Quilt night tee', step: 'FIX', level: 'FIX', levelLabel: level('FIX'), why: say('why.more', say('why.mark', 'Zorvex Quilt', watchlist), 1), next: say('do.fix'),
        createdAt: '22/12/2026 09:40', project: 'Project Global', uploader: 'a-designer-with-a-long-name@example.test' },
      { id: 'ok', name: 'Plain words poster', step: 'OK', level: 'OK', levelLabel: level('OK'), why: say('why.ok'), next: say('do.self'), createdAt: '21/12/2026 16:20' },
    ],
  };
  const unreadNote = words['app.designcheck.note.unread'];
  const unread = {
    id: 'unread', name: 'Spring mug, front', projectId: project, project: 'Project Global', marketplace: 'ETSY', level: 'WATCH', levelLabel: level('WATCH'),
    complete: false, notes: [unreadNote], readStatus: 'FAILED', readLabel: unreadLabel, readFull: false, lines: [], typedText: 'Spring is here\nsince forever',
    heading: say('todo.self'), tasks: [] as object[], marks: [] as object[], clear: { label: say('clear.texts'), notes: [] as object[], objects: [] as string[] },
    width: 900, height: 1200, kilobytes: 84, createdAt: '22/12/2026 10:05', checkedAt: '22/12/2026 10:05', uploader: null, pending: false,
    canRecheck: true, canReadAgain: true, canAttach: false,
  };
  const task = (number: number, kind: string, risk: string, title: string, where: string | null, reasons: object[], object: string | null = null) =>
    ({ number, kind, level: risk, levelLabel: level(risk), title, question: object !== null, where, reasons, object });
  const reason = (message: string, source: string, extra: object = {}) => ({ message, source, date: null, suggestion: null, link: null, ...extra });
  const near = words['app.takedown.near'].replace('{0}', '01/12/2026');
  const phone = english ? 'a smartphone' : 'điện thoại';
  const headline = words['app.objects.headline'].replace('{0}', phone);
  const mark = (number: number, risk: string, what: string, left: number, top: number, right: number, bottom: number) =>
    ({ number, level: risk, label: words['app.picture.mark'].replace('{0}', String(number)).replace('{1}', what).replace('{2}', level(risk)), left, top, right, bottom });
  const found = {
    ...unread, id: 'found', name: 'Quilt night tee', marketplace: 'AMAZON', level: 'FIX', levelLabel: level('FIX'), complete: true, notes: [], readStatus: 'DONE',
    readLabel: english ? 'Read' : 'Đã đọc', readFull: true, lines: [{ text: 'ZORVEX QUILT', unsure: false }, { text: 'night owl club', unsure: true }],
    typedText: 'Zorvex Quilt\nnight owl club', uploader: 'mai@example.test', canAttach: true, canReadAgain: false,
    heading: say('todo.fix', 1).charAt(0).toUpperCase() + say('todo.fix', 1).slice(1) + ', ' + say('todo.answer', 1) + ', ' + say('todo.look', 2),
    tasks: [
      task(1, 'WORDS', 'FIX', 'Zorvex Quilt', words['app.designcheck.where.picture'] + ', ' + words['app.designcheck.where.typed'], [
        reason(english ? 'The printed text contains a mark on the watchlist.' : 'Chữ in trên thiết kế có nhãn hiệu trong danh sách theo dõi.', watchlist,
          { date: words['app.finding.checked_on'].replace('{0}', '22/12/2026'), suggestion: english ? 'Remove the mark from the design.' : 'Bỏ nhãn hiệu khỏi thiết kế.' }),
        reason(english ? 'The text on the picture is a mark of the register.' : 'Chữ trên ảnh trùng một nhãn trong sổ đăng ký.', english ? 'Catalog' : 'Danh mục nhãn hiệu',
          { date: words['app.finding.data_of'].replace('{0}', '20/12/2026'), link: 'https://tsdr.uspto.gov/#caseNumber=90000001&caseSearchType=US_APPLICATION' })]),
      task(2, 'OBJECT', 'WATCH', phone, null, [reason(headline, say('source.objects', '2026-12'))], 'smartphone'),
      task(3, 'WORDS', 'WATCH', 'night owl club', words['app.designcheck.where.picture'], [reason(english ? 'An ordinary phrase that is also a mark.' : 'Cụm từ thường, cũng là một nhãn.', watchlist)]),
      task(4, 'LIKE', 'WATCH', near, null, [reason(say('like.near'), english ? 'Taken down' : 'Thiết kế bị gỡ')]),
    ],
    marks: [mark(1, 'FIX', 'Zorvex Quilt', 270, 520, 630, 600), mark(3, 'WATCH', 'night owl club', 270, 520, 630, 600), mark(2, 'WATCH', phone, 0, 0, 880, 400), mark(1, 'FIX', 'Zorvex Quilt', 350, 630, 900, 1200)],
    clear: { label: say('clear', say('clear.lines', 3)), notes: [reason(english ? 'Only noted.' : 'Chỉ ghi nhận.', watchlist)], objects: [] },
    objects: {
      status: 'DONE', level: 'WATCH', levelLabel: level('WATCH'), note: words['app.objects.caveat'], logoNote: words['app.objects.logos.empty'], pending: false, canLookAgain: false,
      objects: [{ code: 'smartphone', name: phone, headline, level: 'WATCH', levelLabel: level('WATCH'), canAnswer: true, answered: false, answeredBy: null, answeredAt: null,
        fix: english ? 'Draw another phone.' : 'Vẽ điện thoại khác.', link: null, number: 2, questions: [{ code: 'apple_logo', text: english ? 'Is there an apple logo?' : 'Có logo quả táo không?', answer: null }] }],
    },
    // ADR-119: like a design that was taken down, with the form of a lead and one line that was taken back
    takenDown: { level: 'WATCH', levelLabel: level('WATCH'), message: near, href: '/design-check/ok' },
    takedowns: {
      canRecord: true, marketplace: 'AMAZON', today: '2026-12-22', noteMax: 300,
      reasons: ['trademark', 'copyright', 'likeness', 'other'].map(code => ({ code: code.toUpperCase(), label: words['app.takedown.reason.' + code] })),
      entries: [{ id: 'd2', facts: 'Amazon · 20/12/2026 · ' + words['app.takedown.reason.trademark'], note: 'A made-up note about a made-up case', compared: words['app.takedown.compared'].replace('{0}', '1'),
        recorded: words['app.takedown.recorded.by'].replace('{0}', '21/12/2026 09:10').replace('{1}', 'huy@example.test'), undone: null },
      { id: 'd1', facts: 'Etsy · 18/12/2026 · ' + words['app.takedown.reason.other'], note: null, compared: words['app.takedown.compared'].replace('{0}', '1'),
        recorded: words['app.takedown.recorded.by'].replace('{0}', '19/12/2026 08:00').replace('{1}', 'huy@example.test'),
        undone: words['app.takedown.undone.by'].replace('{0}', '19/12/2026 08:05').replace('{1}', 'huy@example.test') }],
    },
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
    if (path.endsWith('/file') || path.endsWith('/small')) return route.fulfill({ body: picture, contentType: 'image/svg+xml' });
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
        await expect(main.getByRole('note')).toHaveText(words[screen.name === 'found' ? 'app.designcheck.caveat.objects' : 'app.designcheck.caveat']);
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
          await expect(main.getByRole('link', { name: 'Spring mug, front', exact: true })).toBeVisible();
          await expect(main.getByRole('button', { name: words['app.designcheck.upload.submit'] })).toBeVisible();
          await expect(main.getByRole('tab')).toHaveText(['fix', 'answer', 'checking', 'ok', 'all'].map(code => new RegExp('^' + words['app.designcheck.filter.' + code])));
          await expect(main.getByRole('link', { name: words['app.designcheck.do.fix'] + ': Quilt night tee' })).toHaveAttribute('href', '/app/design-check/found');
        } else if (screen.name === 'unread') {
          await expect(main.locator('.design-check-level')).toHaveAttribute('data-risk', 'WATCH');
          await expect(main.getByRole('heading', { level: 2, name: words['app.designcheck.todo.self'] })).toBeVisible();
          await expect(main.getByText(words['app.designcheck.note.unread'], { exact: true })).toBeVisible();
          await expect(main.locator('.design-check-typed')).toBeHidden();
          await main.getByText(words['app.designcheck.clear.texts'], { exact: true }).click();
          await expect(main.locator('.design-check-typed')).toHaveCSS('white-space', 'pre-wrap');
        } else {
          await expect(main.locator('.design-check-level')).toHaveAttribute('data-risk', 'FIX');
          await expect(main.locator('q').first()).toHaveText('Zorvex Quilt');
          // the numbers stand where the words do, at any size, and lead to the words about them
          await expect(main.locator('.marked-place')).toHaveText(['13', '2', '1']);
          const places = await main.locator('.marked-picture').evaluate(node => {
            const drawn = node.querySelector('img')!.getBoundingClientRect();
            return [...node.querySelectorAll('.marked-place')].map(place => {
              const box = place.getBoundingClientRect();
              return [(box.left - drawn.left) / drawn.width, (box.top - drawn.top) / drawn.height, (box.right - drawn.left) / drawn.width, (box.bottom - drawn.top) / drawn.height];
            });
          });
          for (const [at, box] of [[270 / 900, 520 / 1200, 630 / 900, 600 / 1200], [0, 0, 880 / 900, 400 / 1200], [350 / 900, 630 / 1200, 1, 1]].entries()) {
            box.forEach((part, side) => expect(places[at][side], `side ${side} of place ${at}`).toBeCloseTo(part, 1));
          }
          const third = main.getByRole('link', { name: new RegExp('^3: night owl club') });
          await third.focus();
          await page.keyboard.press('Enter');
          await expect(main.locator('#design-task-3')).toBeFocused();
          await expect(main.locator('#design-task-3')).toBeInViewport();
          await expect(page).toHaveURL('/app/design-check/found');
          await expect(main.getByRole('link', { name: words['app.takedown.open'] })).toHaveAttribute('href', '/app/design-check/ok');
          await expect(main.getByRole('button', { name: words['app.takedown.submit'] })).toBeVisible();
          await expect(main.getByRole('link', { name: words['app.designcheck.previous'] + ': Spring mug, front' })).toHaveAttribute('href', '/app/design-check/unread');
          await expect(main.getByRole('link', { name: words['app.designcheck.next'] + ': Plain words poster' })).toHaveAttribute('href', '/app/design-check/ok');
        }
        await expect(main.locator('img')).toHaveCount(screen.name === 'list' || screen.name === 'batch' ? 3 : 1);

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
