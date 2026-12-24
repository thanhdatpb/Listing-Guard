import { expect, test } from '@playwright/test';
import { axePath, coded, messages, serve, sound } from './design-check-fixtures';
import type { Own } from './design-check-fixtures';
import { listingImages, listingPage, listings } from './fixtures';

/**
 * What is left to do, by cause (ADR-125), at 1440 and 390 px, in both languages and themes: the panel beside the grid of a set with a mark replaced in every place, a
 * reason and a missing column, the same panel beside the pictures, and the list of listings by cause. The grid is as wide as it was before there was a panel, nothing
 * overflows and axe finds nothing serious. Every mark, listing and answer is made up.
 */
const text = (words: Record<string, string>, key: string, ...values: (string | number)[]) =>
  values.reduce<string>((all, value, at) => all.replace(`{${at}}`, String(value)), words['app.' + key]);

const place = (row: number, label: string, extra: object = {}) => ({ row, label, column: null, start: null, end: null, picture: null, text: null, ...extra });
const step = (code: string, label: string, extra: object = {}) => ({ code, label, hint: null, value: null, max: null, design: null, ...extra });

function answers(words: Record<string, string>) {
  const say = (key: string, ...values: (string | number)[]) => text(words, 'causes.' + key, ...values);
  const rows = listingPage.rows;
  const name = (at: number) => rows[at].name || rows[at].sku;
  const level = (code: 'FIX' | 'WATCH') => ({ level: code, levelLabel: words['app.level.' + code.toLowerCase()] });
  const reason = (message: string, source: string, extra: object = {}) => ({ message, source, date: text(words, 'finding.data_of', '01/12/2026'), suggestion: null, link: null, ...extra });
  const register = 'USPTO';
  const mark = { id: 'm:sunvale', ...level('FIX'), title: say('mark', 'Sunvale'), where: say('where', say('place.many', 9), say('row.many', 7)), state: null,
    reasons: [reason("'Sunvale' matches the mark 'SUNVALE' of the reference catalog.", register, { suggestion: 'Leave the word out', link: 'https://tsdr.uspto.gov/#caseNumber=90000001' })],
    rows: rows.map((_, at) => at), places: rows.map((_, at) => place(at, say('at', name(at), 'Title'), { column: 'item_name', start: 36, end: 43 })), morePlaces: say('place.more', 2),
    actions: [step('REPLACE', say('do.replace'), { hint: say('replace.hint', 'Sunvale'), value: '', max: 500 }),
      step('ASK', say('do.ask'), { hint: say('design', 'Sunny jersey, front and back', 2), value: say('ask.note', say('ask.mark', 'Sunvale')), max: 1000, design: 'd1' })], kept: [], done: false };
  const missing = { id: 'c:fabric', ...level('FIX'), title: say('missing', 'Fabric Type'), where: say('where', say('place.many', 2), say('row.many', 2)), state: null,
    reasons: [reason('Fabric Type is empty.', words['app.listings.by.template'])], rows: [1, 2], places: [1, 2].map(at => place(at, say('at', name(at), 'Fabric Type'), { column: 'fabric' })),
    morePlaces: null, actions: [step('FILL', say('do.fill'), { hint: say('fill.same'), value: 'Polyester', max: 2000 })], kept: [], done: false };
  const long = { id: 'r:listing-rules:title_length', ...level('WATCH'), title: 'A title that is longer than most shoppers read on a phone before it is cut off', state: null,
    where: say('where', say('place.one'), say('row.one')), reasons: [reason('The title has 205 characters.', 'Amazon listing rules')], rows: [3],
    places: [place(3, say('at', name(3), 'Title'), { column: 'item_name' })], morePlaces: null,
    actions: [step('KEEP', say('do.keep'), { hint: say('keep.hint'), max: 1000 }), step('GOTO', say('do.look'))], kept: [], done: false };
  const kept = { ...long, id: 'r:kept', title: 'Retro', state: say('state.kept'), actions: [step('KEEP', say('do.keep.again'), { max: 1000 })],
    kept: [{ text: 'A plain word of the season', line: say('kept.wrong', 'lan@example.test', '02/12/2026 09:15') }], done: true };
  const panel = { title: say('title.left', 3), left: 3, notes: [say('note.unseen', 2), say('caveat')], canRecheck: true, pending: false,
    verdicts: [coded('FALSE_POSITIVE', say('keep.wrong')), coded('CORRECT', say('keep.right'))], rows: rows.map(row => row.id), causes: [mark, missing, long, kept], more: null };
  const cause = (id: string, code: 'FIX' | 'WATCH', title: string, source: string, count: number, action: object, covers: string | null = null) => ({
    id, level: coded(code, words['app.level.' + code.toLowerCase()]), title, source, project: 'Project Global', listings: count, count: say('row.many', count * 6), statuses: 'Đang bán 12, Đang soạn 3', action, covers });
  const bulk = (key: string) => ({ code: 'BULK', label: words['app.listings.bulk.fix'], href: '/app/listings/bulk-fix?project=p1&kind=MARK&key=' + key + '&own=true' });
  const list = { ...listings, group: '', groups: [], rows: [], view: 'cause', views: [coded('listing', words['app.listings.by.listing']), coded('cause', words['app.listings.by.cause'])], causes: [
    cause('1', 'FIX', say('mark', 'Sunvale'), 'USPTO · ' + text(words, 'finding.data_of', '01/12/2026'), 1204, bulk('sunvale'), text(words, 'listings.by.covers', 1310)),
    cause('2', 'FIX', 'A required column of the template is empty and it has a very long name (Amazon)', words['app.listings.by.template'], 12, bulk('x')),
    cause('3', 'WATCH', words['app.listings.by.comments'], '', 2, { code: 'LIST', label: words['app.listings.by.comments.list'], href: '/app/listings?issue=FEEDBACK&tab=ATTENTION&project=p1' }),
  ], page: { number: 1, size: 50, totalItems: 3, totalPages: 1 } };
  return { say, panel, list };
}

/** What the grid measured before there was a panel (origin/main of 24/12/2026): it is never narrower than that. */
const GRID = { 1440: 1030, 390: 358 } as const;

for (const locale of ['vi', 'en'] as const) {
  for (const width of [1440, 390] as const) {
    const size = { width, height: width === 1440 ? 980 : 844 };

    test(`what is left to do on a set in ${locale} at ${width}`, async ({ page, baseURL }) => {
      const words = await messages(locale);
      const { say, panel } = answers(words);
      const sent: { path: string; body: unknown }[] = [];
      const own: Own = (path, method, body) => {
        if (path === '/listings/jrs/operation') {
          const asked = body() as { value: string };
          sent.push({ path, body: asked });
          const changes = listingPage.rows.map(row => ({ row: row.id, sku: row.sku, column: 'item_name', before: row.title, after: row.title.replace('Sunvale', asked.value) }));
          return { outcome: 'PREVIEW', notice: say('change', changes.length), changes, problems: [], limit: 30 };
        }
        if (method === 'POST') {
          sent.push({ path, body: body() });
          return { outcome: 'DONE', notice: say('keep.done') };
        }
        if (path === '/listings/jrs') return listingPage;
        if (path === '/listings/jrs/images') return listingImages;
        return path === '/listings/jrs/causes' ? panel : undefined;
      };
      await page.addInitScript({ path: axePath });
      await page.setViewportSize(size);
      await serve(page, 'seller', locale, baseURL!, [], own);
      await page.goto('/app/listings/jrs');
      const left = page.getByRole('complementary', { name: panel.title });
      const fold = left.getByRole('button', { name: panel.title, exact: true });
      const grid = async () => (await page.locator('.listing-grid').boundingBox())!.width;
      const first = left.getByRole('button', { name: say('do.replace') });

      // room for it: open. A phone: one line over the grid, opened by who wants it
      await expect(fold).toHaveAttribute('aria-expanded', String(width === 1440));
      expect(await grid(), 'the grid beside the panel').toBeGreaterThanOrEqual(GRID[width]);
      await fold.focus();
      await page.keyboard.press('Enter');
      await expect(fold).toHaveAttribute('aria-expanded', String(width !== 1440));
      expect(await grid(), 'the grid beside the other state of the panel').toBeGreaterThanOrEqual(GRID[width]);
      if (width === 1440) await page.keyboard.press('Enter');
      await expect(first).toBeVisible();

      // with the keyboard alone: replace the mark, look at what changes, put it into the grid
      await first.focus();
      await page.keyboard.press('Enter');
      await expect(left.getByLabel(say('with'))).toBeFocused();
      await page.keyboard.type('Sunny');
      await page.keyboard.press('Enter');
      const changes = left.getByRole('region', { name: words['app.listing.ops.result'] });
      await expect(changes.getByRole('listitem')).toHaveCount(7);
      await expect(changes.locator('del').first()).toHaveText('Sunvale');
      await expect(changes.locator('ins').first()).toHaveText('Sunny');
      await left.locator('.cause-places summary').first().click();
      await sound(page, 'causes-replace', width, locale);
      const child = listingPage.rows[1];
      const cell = page.getByRole('textbox', { name: `Title (${child.sku})`, exact: true });
      await expect(cell).toHaveValue(child.title);
      await left.getByRole('button', { name: words['app.listing.ops.apply'], exact: true }).focus();
      await page.keyboard.press('Enter');
      await expect(cell).toHaveValue(child.title.replace('Sunvale', 'Sunny'));
      await expect(page.getByRole('textbox', { name: `Title (${listingPage.sku})`, exact: true })).toBeFocused();
      await expect(left.getByText(say('typed')).first()).toBeVisible();
      expect(sent.map(one => one.path), 'nothing is saved by it').toEqual(['/listings/jrs/operation']);
      await page.getByRole('button', { name: words['app.listing.edit.discard'], exact: true }).click();
      await expect(left.getByText(say('typed'))).toHaveCount(0);

      // only the rows of one cause
      await left.locator('.cause-places summary').nth(1).click();
      await left.getByRole('button', { name: say('rows.only'), exact: true }).first().click();
      await expect(page.locator('.listing-grid tbody tr')).toHaveCount(2);
      await page.getByRole('button', { name: say('rows.all'), exact: true }).click();
      await expect(page.locator('.listing-grid tbody tr')).toHaveCount(7);

      // a reason for what stays, with the keyboard
      await left.getByRole('button', { name: say('do.keep'), exact: true }).click();
      await expect(left.getByRole('radio', { name: say('keep.wrong') })).toBeFocused();
      await page.keyboard.press('Space');
      await page.keyboard.press('Tab');
      await page.keyboard.type('Every shop writes it like this');
      await sound(page, 'causes-keep', width, locale);
      await left.getByRole('button', { name: say('keep.save') }).click();
      await expect(left.getByRole('status')).toHaveText(say('keep.done'));
      await expect(fold).toBeFocused();
      expect(sent.at(-1)).toEqual({ path: '/listings/jrs/causes/keep', body: { cause: 'r:listing-rules:title_length', verdict: 'FALSE_POSITIVE', note: 'Every shop writes it like this' } });

      // beside the pictures there is no grid: what stands in a text leads to its tab
      await page.goto('/app/listings/jrs/images');
      if (width === 390) await fold.click();
      await expect(left.getByRole('link', { name: say('do.content') }).first()).toHaveAttribute('href', '/app/listings/jrs?row=jrs');
      await expect(first).toHaveCount(0);
      await sound(page, 'causes-pictures', width, locale);
    });

    test(`the listings by cause in ${locale} at ${width}`, async ({ page, baseURL }) => {
      const words = await messages(locale);
      const { list } = answers(words);
      const asked: string[] = [];
      await page.addInitScript({ path: axePath });
      await page.setViewportSize(size);
      await serve(page, 'seller', locale, baseURL!, [], (path, _method, _body, url) => {
        if (path !== '/listings') return undefined;
        asked.push(url.search);
        return url.searchParams.get('view') === 'cause' ? list : { ...listings, views: list.views };
      });
      await page.goto('/app/listings?tab=ATTENTION');
      await expect(page.getByRole('columnheader', { name: words['app.listings.col.next'] })).toBeAttached();
      await sound(page, 'listings-by-listing', width, locale);
      const way = page.getByRole('group', { name: words['app.listings.by'] });
      await way.getByRole('button', { name: words['app.listings.by.cause'], exact: true }).focus();
      await page.keyboard.press('Enter');
      const table = page.getByRole('table', { name: words['app.listings.by.cause'] });
      await expect(table.getByRole('row')).toHaveCount(4);
      await expect(page).toHaveURL('/app/listings?tab=ATTENTION&view=cause');
      expect(asked.at(-1)).toBe('?tab=ATTENTION&view=cause');
      await expect(way.getByRole('button', { name: words['app.listings.by.cause'], exact: true })).toBeFocused();
      await sound(page, 'listings-by-cause', width, locale);
      const next = table.getByRole('link').first();
      await expect(next).toHaveAttribute('href', '/app/listings/bulk-fix?project=p1&kind=MARK&key=sunvale&own=true');
      // back to the listings with the browser: the way to look is of the address
      await page.goBack();
      await expect(way.getByRole('button', { name: words['app.listings.by.listing'], exact: true })).toHaveAttribute('aria-pressed', 'true');
    });
  }
}

test('the list says so when the part by cause cannot be loaded', async ({ page, baseURL }) => {
  const words = await messages('vi');
  const { list } = answers(words);
  await serve(page, 'seller', 'vi', baseURL!, [], path => path === '/listings' ? list : undefined);
  let refused = 0;
  await page.route(/\/assets\/causes-[^/]+\.js$/, route => { refused++; return route.abort('failed'); });
  await page.goto('/app/listings?view=cause');
  await expect(page.locator('main').getByRole('alert')).toHaveText(words['app.web.failed']);
  expect(refused).toBeGreaterThan(0);
});
