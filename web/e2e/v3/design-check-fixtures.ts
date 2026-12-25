import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { expect } from '@playwright/test';
import type { Page } from '@playwright/test';

/** What the browser tests of the design check share (ADR-111, ADR-123, ADR-124): made-up people, designs, answers and one drawn picture. */
export const axePath = createRequire(import.meta.url).resolve('axe-core/axe.min.js');
export type Locale = 'vi' | 'en';
export type Who = 'designer' | 'lead' | 'seller';
type Axe = { run: (context: Document, options: object) => Promise<{ violations: { id: string; impact: string }[] }> };
const resources = new URL('../../../api/src/main/resources/', import.meta.url);

/** Every text of the server, to make up its answers with the real words. */
export async function bundle(locale: Locale): Promise<Record<string, string>> {
  const text = await readFile(new URL(locale === 'vi' ? 'messages_vi.properties' : 'messages.properties', resources), 'utf8');
  return Object.fromEntries(text.split(/\r?\n/).filter(line => /^[a-z]/.test(line)).map(line => {
    const at = line.indexOf('=');
    return [line.slice(0, at), line.slice(at + 1)];
  }));
}

/** The texts the browser is given. */
export async function messages(locale: Locale) {
  return Object.fromEntries(Object.entries(await bundle(locale)).filter(([key]) => key.startsWith('app.')));
}

export const coded = (code: string, label: string) => ({ code, label });
export const project = 'b0000000-0000-4000-8000-000000000001';
export const link = (code: string, label: string, href: string) => ({ item: coded(code, label), tabs: [{ item: coded(code, label), href }], counts: [] });

export function frame(who: Who, locale: Locale, words: Record<string, string>) {
  const english = locale === 'en';
  const seller = who === 'seller';
  const check = { ...link('DESIGN_CHECK', words[seller ? 'app.nav.designs_given' : 'app.nav.designcheck'], '/app/design-check'), counts: seller ? [4] : [] };
  const designer = who === 'designer';
  const roleLabel = designer ? words['app.web.role.designer'] : seller ? (english ? 'Seller' : 'Người bán') : english ? 'Project lead' : 'Quản lý project';
  const listings = link('LISTINGS', english ? 'Listings' : 'Listing', '/app/listings');
  return {
    csrfToken: 'synthetic',
    nav: {
      home: designer ? '/app/design-check' : seller ? '/app/listings' : '/app/review', project: designer ? 'all' : project, locale, clientDisplayName: 'Demo', roleLabel,
      displayName: designer ? 'Mai' : seller ? 'Lan' : 'Huy', screens: { DESIGN_ONLY: designer, DESIGNS_GIVEN: seller },
      groups: designer ? [check] : seller ? [listings, check] : [link('PROJECT_STATUS', english ? 'Overview' : 'Tổng quan', '/app/overview'), link('REVIEW', english ? 'Review' : 'Duyệt', '/app/review'),
        listings, check],
      viewer: { accountId: 'a', email: designer ? 'mai@example.test' : seller ? 'lan@example.test' : 'huy@example.test', clientRole: coded('MEMBER', english ? 'Member' : 'Thành viên'),
        projects: designer ? [] : [{ id: project, name: 'Project Global', code: 'GLOBAL', enabled: true, role: coded(seller ? 'SELLER' : 'LEAD', roleLabel) }] },
    },
  };
}

export type Say = (key: string, ...values: (string | number)[]) => string;

/** The words of the design check with their places filled. */
export const saying = (words: Record<string, string>): Say => (key, ...values) =>
  values.reduce<string>((text, value, at) => text.replace(`{${at}}`, String(value)), words['app.designcheck.' + key]);

/** Where a version stands between a designer and a seller (ADR-124); by default the only version, given to nobody, and nothing may be done. */
export const handed = (say: Say, extra: object = {}) => ({
  label: say('version', 1), versions: [{ id: 'only', label: say('version', 1) }], newest: true, state: null, line: null, note: null, confirmed: null, canConfirm: false,
  canKeep: false, parts: [] as object[], canGive: false, left: null as string | null, sellers: [] as object[], canRevise: false, canTakeBack: false, canReturn: false,
  canCreate: false, noteMax: 500, steps: [] as string[], ...extra,
});

/** Why something to look at stays: nobody wrote it yet. */
export const keep = (subject: string, extra: object = {}) => ({ subject, label: null, reason: null, by: null, earlier: null, ...extra });

export function data(locale: Locale, words: Record<string, string>) {
  const english = locale === 'en';
  const level = (code: string) => words['app.level.' + code.toLowerCase()];
  const say = saying(words);
  const unreadLabel = english ? 'Could not read' : 'Không đọc được ảnh';
  const watchlist = english ? 'Watchlist' : 'Danh sách theo dõi';
  const list = {
    projects: [{ id: project, name: 'Project Global', enabled: true, everyone: false }], canUpload: true, maxMegabytes: 10, maxMegapixels: 25, nameMax: 120,
    textMax: 2000, batchMax: 20, readingOn: true, pending: false, objectsOn: false, newest: 200, cut: false,
    // ADR-134: every product of the served ruleset, so that the longest form is the one that is measured
    products: ['apparel', 'mug', 'poster', 'sticker', 'phone_case', 'jewelry', 'bag', 'furniture_decor', 'fabric', 'toy'].map(code => coded(code, words['app.check.type.' + code])),
    filters: [['FIX', 1], ['ANSWER', 1], ['CHECKING', 0], ['OK', 1], ['GIVEN', 0], ['ALL', 3]].map(([code, count]) => ({ code, label: say('filter.' + String(code).toLowerCase()), count })),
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
    canRecheck: true, canReadAgain: true, canAttach: false, products: null as string | null,
    handoff: handed(say, { canKeep: true, canGive: true, canRevise: true, left: say('left', say('left.confirm')) }),
  };
  const task = (number: number, kind: string, risk: string, title: string, where: string | null, reasons: object[], object: string | null = null) =>
    ({ number, kind, level: risk, levelLabel: level(risk), title, question: object !== null, where, reasons, object, keep: risk === 'FIX' || object ? null : keep(title) });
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
    products: words['app.designcheck.products.line'].replace('{0}', words['app.check.type.apparel'] + ', ' + words['app.check.type.mug']),
    handoff: handed(say, { canKeep: true, canGive: true, canRevise: true,
      left: say('left', [say('todo.fix', 1), say('todo.answer', 1), say('left.reason', 2)].join(', ')), steps: [say('step.version', say('version', 1), 'mai@example.test', '22/12/2026 09:40')] }),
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
export const picture = '<svg xmlns="http://www.w3.org/2000/svg" width="900" height="1200" viewBox="0 0 900 1200"><rect width="900" height="1200" fill="#f3efe6"/>'
  + '<rect x="150" y="300" width="600" height="600" rx="40" fill="#2f4858"/><text x="450" y="580" font-family="sans-serif" font-size="64" fill="#f3efe6" '
  + 'text-anchor="middle">SPRING</text><text x="450" y="670" font-family="sans-serif" font-size="40" fill="#f3efe6" text-anchor="middle">is here</text></svg>';

/** What a test answers itself: the data of a request, or nothing for one it leaves to the answers every screen shares. */
export type Own = (path: string, method: string, body: () => unknown, url: URL) => unknown;

export async function serve(page: Page, who: Who, locale: Locale, baseURL: string, sent: unknown[], own?: Own) {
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
    const mine = own?.(path, route.request().method(), () => route.request().postDataJSON() as unknown, url);
    if (mine !== undefined) return answer(mine);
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

/** Nothing runs over the side and axe finds nothing serious, in light and dark; {@code LG_DESIGN_CHECK_SHOTS=<folder>} also writes the pictures. */
export async function sound(page: Page, name: string, width: number, locale: Locale) {
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme });
    expect(await page.evaluate(() => document.documentElement.scrollWidth), 'horizontal overflow').toBeLessThanOrEqual(width);
    const serious = await page.evaluate(async () => (await (window as unknown as { axe: Axe }).axe.run(document, { resultTypes: ['violations'] })).violations
      .filter(found => found.impact === 'serious' || found.impact === 'critical').map(found => found.id));
    expect.soft(serious, `axe, ${colorScheme}`).toEqual([]);
    if (process.env.LG_DESIGN_CHECK_SHOTS) {
      await page.screenshot({ path: `${process.env.LG_DESIGN_CHECK_SHOTS}/${name}-${width}-${locale}-${colorScheme}.png`, fullPage: true });
    }
  }
}
