import { expect, test } from '@playwright/test';
import { axePath, data, handed, keep, messages, saying, serve, sound } from './design-check-fixtures';
import type { Locale, Own, Who } from './design-check-fixtures';
import { listings } from './fixtures';

/**
 * From the designer to the seller (ADR-124) at 1440 and 390 px, in both languages and themes: a second version that is ready to be given, one a seller gave back
 * whose picture nobody read, the designs of a seller and the page of one, the line on "Listing" and the form of a listing made of a design. Nothing overflows and
 * axe finds nothing serious. Every person, design and answer is made up.
 */
type Data = ReturnType<typeof data>;

const capital = (words: string) => words.charAt(0).toUpperCase() + words.slice(1);

function answers(locale: Locale, words: Record<string, string>) {
  const made: Data = data(locale, words);
  const say = saying(words);
  const watch = words['app.level.watch'];
  const ok = words['app.level.ok'];
  const [first, second] = [say('version', 1), say('version', 2)];
  const versions = [{ id: 'ready', label: second }, { id: 'old', label: first }];
  const source = made.found.tasks[2].reasons;
  const word = (number: number, title: string, reasons: object) => ({ number, kind: 'WORDS', level: 'WATCH', levelLabel: watch, title, question: false,
    where: words['app.designcheck.where.picture'], reasons: source, object: null, keep: reasons });
  const by = say('by_at', 'mai@example.test', '23/12/2026 10:05');
  const steps = [say('step.version', first, 'mai@example.test', '22/12/2026 09:40'), say('step.given', first, 'mai@example.test', '22/12/2026 11:00', 'Lan (lan@example.test)'),
    say('step.returned', first, 'Lan', '22/12/2026 15:30', '', 'The second line is cut off.\nPlease move it up.'), say('step.version', second, 'mai@example.test', '23/12/2026 10:00')];
  const base = { ...made.unread, marks: [], tasks: [] as object[], notes: [] as string[], complete: true, readFull: true, readStatus: 'DONE', canReadAgain: false, canRecheck: false,
    readLabel: made.found.readLabel, lines: made.found.lines, clear: made.found.clear, name: 'Quilt night tee' };
  const ready = { ...base, id: 'ready', canRecheck: true, heading: capital(say('todo.look', 2)), tasks: [
    word(1, 'night owl club', keep('words:night owl club', { reason: 'A group of the town, not a brand', by })),
    word(2, 'teld brin', keep('words:teld brin', { reason: 'An old word of the dictionary, printed small under the picture', by }))],
    handoff: handed(say, { label: second, versions, canKeep: true, canGive: true, canRevise: true, steps,
      sellers: [{ id: 's1', name: 'Lan (lan@example.test)' }, { id: 's2', name: 'a-seller-with-a-very-long-name-of-an-account@example.test' }],
      parts: [keep('part:compared', { label: say('missing.compared') , reason: 'Looked at by hand', by })] }) };
  // the machine did not read it, a seller gave it back, and there is something to look at that has a reason in the version before
  const back = { ...base, id: 'back', complete: false, readFull: false, readStatus: 'FAILED', readLabel: made.unread.readLabel, lines: [], notes: made.unread.notes,
    heading: capital(say('todo.look', 1)), tasks: [word(1, 'night owl club', keep('words:night owl club', { earlier: 'A group of the town, not a brand' }))],
    handoff: handed(say, { label: second, versions: [{ id: 'back', label: second }, { id: 'old', label: first }], state: 'RETURNED',
      line: say('handoff.returned', 'Lan', '23/12/2026 15:30'), note: 'The second line is cut off.\nPlease move it up.', canConfirm: true, canKeep: true, canRevise: true, steps }) };
  const mine = { ...base, id: 'mine', canAttach: true, heading: capital(say('todo.look', 1)), tasks: [ready.tasks[0]],
    handoff: handed(say, { label: second, versions: [{ id: 'mine', label: second }], state: 'GIVEN', line: say('handoff.given.you', 'mai@example.test', '23/12/2026 10:10'),
      confirmed: say('confirmed', 'mai@example.test', '23/12/2026 10:05'), canReturn: true, canCreate: true }) };
  const item = (id: string, name: string, step: string, level: string, levelLabel: string, why: string, next: string, version: string | null = null) =>
    ({ id, name, version, step, level, levelLabel, why, next, createdAt: '23/12/2026 10:00' });
  const given = say('handoff.given.you', 'mai@example.test', '23/12/2026 10:10');
  const list = { ...made.list, projects: [], canUpload: false, filters: [['RECEIVED', 2], ['USED', 1], ['ALL', 3]].map(([code, count]) =>
    ({ code, label: say('filter.' + String(code).toLowerCase()), count })),
  items: [item('mine', 'Quilt night tee', 'RECEIVED', 'WATCH', watch, given, say('do.use'), second),
    item('late', 'Spring mug with a name that is long enough to need two lines on a phone', 'RECEIVED', 'FIX', words['app.level.fix'], say('why.mark', 'Zorvex Quilt', 'Watchlist'), say('do.return')),
    item('used', 'Plain words poster', 'USED', 'OK', ok, say('handoff.used.you', 'mai@example.test', '22/12/2026 09:00'), say('do.open'))] };
  const line = { count: 4, label: say('given', 4), items: [
    { id: 'mine', name: 'Quilt night tee · ' + second, level: 'WATCH', levelLabel: watch, line: given, canUse: true },
    { id: 'late', name: 'Spring mug with a name that is long enough to need two lines on a phone', level: 'FIX', levelLabel: words['app.level.fix'], line: given, canUse: false },
    { id: 'plain', name: 'Plain words poster', level: 'OK', levelLabel: ok, line: given, canUse: true }] };
  const field = (key: string, header: string, multiline = false) => ({ key, header, target: null, multiline });
  const form = { account: { code: 'kestrel', label: 'Kestrel Lane' }, marketplace: 'Etsy', accounts: [], fields: [field('sku', 'SKU'), field('title', 'Title'), field('description', 'Description', true)],
    extra: [], skuPattern: null, problem: null, design: { id: 'mine', name: 'Quilt night tee' } };
  return { say, ready, back, mine, list, line, form };
}

const screens: { name: string; who: Who; path: string }[] = [
  { name: 'ready', who: 'designer', path: '/app/design-check/ready' },
  { name: 'back', who: 'designer', path: '/app/design-check/back' },
  { name: 'received', who: 'seller', path: '/app/design-check' },
  { name: 'mine', who: 'seller', path: '/app/design-check/mine' },
  { name: 'line', who: 'seller', path: '/app/listings' },
  { name: 'new', who: 'seller', path: '/app/listings/new?design=mine' },
];

test('the listings stay when the line of the designs cannot be loaded', async ({ page, baseURL }) => {
  await serve(page, 'seller', 'vi', baseURL!, [], path => path === '/listings' ? listings : undefined);
  // the part of the line, as after a new version of the server or on a bad network
  let asked = 0;
  await page.route(/\/assets\/given-[^/]+\.js$/, route => { asked++; return route.abort('failed'); });
  await page.goto('/app/listings');
  await expect(page.locator('main').getByRole('table').first()).toBeVisible();
  await expect.poll(() => asked).toBeGreaterThan(0);
  await expect(page.locator('main').getByRole('table').first()).toBeVisible();
  await expect(page.locator('main').getByRole('heading', { level: 1 })).toBeVisible();
});

for (const locale of ['vi', 'en'] as const) {
  for (const screen of screens) {
    for (const size of [{ width: 1440, height: 980 }, { width: 390, height: 844 }]) {
      test(`a design handed over: ${screen.name} in ${locale} at ${size.width}`, async ({ page, baseURL }) => {
        const words = await messages(locale);
        const made = answers(locale, words);
        const { say } = made;
        const sent: { path: string; body: unknown }[] = [];
        let state = 'before';
        const own: Own = (path, method, body, url) => {
          if (method === 'POST') {
            if (path.startsWith('/design-checks/')) {
              // a picture is no JSON
              sent.push({ path, body: path.endsWith('/versions') ? null : body() });
              state = path.split('/').at(-1)!;
              return { outcome: 'DONE', notice: say('done.' + (state === 'versions' ? 'revise' : state)),
                id: state === 'versions' ? 'ready' : 'mine', listingId: state === 'attach' ? 'jrs' : null };
            }
            return undefined;
          }
          if (path === '/design-checks') return screen.who === 'seller' ? made.list : undefined;
          if (path === '/design-checks/given') return state === 'attach' ? { count: 0, label: '', items: [] } : made.line;
          if (path === '/design-checks/ready') return made.ready;
          if (path === '/design-checks/back') return made.back;
          if (path === '/design-checks/mine') return made.mine;
          if (path === '/design-checks/mine/listings') return { items: [{ listingId: 'jrs', sku: url.searchParams.get('sku'), account: 'Kestrel Lane', marketplace: 'Etsy' }] };
          if (path === '/listings') return listings;
          if (path === '/listings/new') return url.searchParams.get('design') === 'mine' ? made.form : undefined;
          return undefined;
        };
        await page.addInitScript({ path: axePath });
        await page.setViewportSize(size);
        await serve(page, screen.who, locale, baseURL!, [], own);
        await page.goto(screen.path);
        const main = page.locator('main');
        const heading = (name: string, level = 2) => expect(main.getByRole('heading', { level, name, exact: true })).toBeVisible();

        if (screen.name === 'ready') {
          await expect(main.getByRole('heading', { level: 1 })).toHaveText('Quilt night tee · ' + say('version', 2));
          await expect(main.getByRole('navigation', { name: say('versions') }).getByRole('link')).toHaveText([say('version', 2), say('version', 1)]);
          await expect(main.getByText('A group of the town, not a brand')).toBeVisible();
          await main.locator('details', { hasText: say('history') }).last().locator('summary').click();
        } else if (screen.name === 'back') {
          await expect(main.locator('blockquote')).toContainText('Please move it up.');
          await heading(say('confirm.heading'));
          await expect(main.getByRole('button', { name: say('confirm.submit') })).toBeDisabled();
          await expect(main.getByLabel(say('revise.file'))).toBeVisible();
          await main.getByRole('button', { name: say('keep.take') }).click();
          await expect(main.getByLabel(say('keep.label'))).toHaveValue('A group of the town, not a brand');
        } else if (screen.name === 'received') {
          await heading(words['app.nav.designs_given'], 1);
          await expect(main.getByRole('tab')).toHaveText(['received', 'used', 'all'].map(code => new RegExp('^' + say('filter.' + code))));
          await expect(main.getByRole('link', { name: say('do.use') + ': Quilt night tee' })).toHaveAttribute('href', '/app/design-check/mine');
          await expect(main.locator('input[type=file]')).toHaveCount(0);
        } else if (screen.name === 'mine') {
          await expect(main.getByText(say('confirmed', 'mai@example.test', '23/12/2026 10:05'))).toBeVisible();
          await expect(main.getByRole('link', { name: say('create'), exact: true })).toHaveAttribute('href', '/app/listings/new?design=mine');
          await expect(main.getByText(say('history'), { exact: true })).toHaveCount(0);
        } else if (screen.name === 'line') {
          await heading(say('given', 4));
          await expect(main.getByRole('link', { name: say('create') + ': Quilt night tee' })).toHaveAttribute('href', '/app/listings/new?design=mine');
          await expect(main.getByRole('link', { name: say('create') + ': Spring mug' }), 'one that must be fixed is not used').toHaveCount(0);
          await main.getByRole('button', { name: say('existing') + ': Quilt night tee' }).click();
          await main.getByLabel(say('attach.sku')).fill('JRS-0412');
          await main.getByRole('button', { name: say('attach.find') }).click();
          await expect(main.getByRole('button', { name: say('attach.submit'), exact: true })).toBeVisible();
        } else {
          await expect(main.getByText(words['app.new.design'].replace('{0}', 'Quilt night tee'))).toBeVisible();
          await expect(main.getByLabel('SKU')).toBeVisible();
        }

        await sound(page, 'design-handoff-' + screen.name, size.width, locale);

        if (screen.name === 'ready') {
          await main.getByLabel(say('give.seller')).selectOption('s2');
          await main.getByRole('button', { name: say('give.submit'), exact: true }).click();
          await expect(main.getByRole('status')).toHaveText(say('done.give'));
          expect(sent).toEqual([{ path: '/design-checks/ready/give', body: { sellerId: 's2' } }]);
        } else if (screen.name === 'back') {
          await main.getByLabel(say('confirm.sure')).check();
          await main.getByRole('button', { name: say('confirm.submit') }).click();
          await expect(main.getByRole('status')).toHaveText(say('done.confirm'));
          expect(sent).toEqual([{ path: '/design-checks/back/confirm', body: { text: 'Spring is here\nsince forever' } }]);
          await main.getByLabel(say('revise.file')).setInputFiles({ name: 'secret.png', mimeType: 'image/png', buffer: Buffer.from([137, 80, 78, 71]) });
          await main.getByRole('button', { name: words['app.designcheck.upload.submit'] }).click();
          await expect(page).toHaveURL('/app/design-check/ready');
          await expect(main.getByRole('status')).toHaveText(say('done.revise'));
        } else if (screen.name === 'mine') {
          await main.getByLabel(say('return.note')).fill('The second line is cut off.');
          await main.getByRole('button', { name: say('return.submit'), exact: true }).click();
          await expect(page).toHaveURL('/app/design-check');
          await expect(main.getByRole('status')).toHaveText(say('done.return'));
          expect(sent).toEqual([{ path: '/design-checks/mine/return', body: { note: 'The second line is cut off.' } }]);
        } else if (screen.name === 'line') {
          await main.getByRole('button', { name: say('attach.submit'), exact: true }).click();
          await expect(main.getByText(say('done.attach'))).toBeVisible();
          await expect(main.getByRole('heading', { level: 2, name: say('given', 4) }), 'the line goes when nothing is new').toHaveCount(0);
          expect(sent).toEqual([{ path: '/design-checks/mine/attach', body: { listingId: 'jrs' } }]);
        }
      });
    }
  }
}
