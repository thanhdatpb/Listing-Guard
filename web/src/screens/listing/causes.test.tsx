import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { ListingCause, ListingCauseAction, ListingCausePlace, ListingCauses } from '../../api/client';
import { discard } from '../../drafts';
import { difference } from './causes';
import ImagesScreen from './images';
import ListingScreen from './index';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });

const cell = (id: string, column: string, value: string) => ({ name: `v.${id}.${column}`, value, mark: null, markLabel: null, editable: true });
const row = (id: string, sku: string, title: string, colour: string | null = null) => ({
  id, sku, parent: id === 'p', title, name: '', status: { code: 'DRAFT', label: 'Draft' }, risk: { code: 'FIX', label: 'Fix now' }, version: 1, editable: true, divergent: false,
  stale: false, otherTemplate: false, needsExport: false, errors: 0, warnings: 0, hasFindings: true, added: false, stopped: false, designText: '',
  cells: [cell(id, 'item_name', title), ...(colour === null ? [] : [cell(id, 'color_name', colour)])],
});
const column = (key: string, label: string) => ({ key, label, target: key, multiline: false, extra: false, required: false, requiredTip: null, options: null, mode: null, limit: null });
/** The page of a set of a parent and two children; `colour` is a column the person has not chosen for the grid yet. */
const page = (colour = false) => ({
  id: 'p', kind: 'SET', sku: 'MUG-P', title: 'Plain mug',
  header: { account: 'Amazon Alpha', marketplace: 'Amazon', project: 'Alpha', brand: 'Zeta Brand', status: { code: 'DRAFT', label: 'Draft' }, owner: 'seller@example.test',
    ownerId: 'o', updatedLabel: '01/01 10:00', lastChange: null, divergent: false },
  risk: { code: 'FIX', label: 'Fix now' }, gate: { active: false, lines: [], reasonMax: 500 }, head: { children: 2, ok: 0, watch: 0, fix: 2, unchecked: 0, pending: 0 },
  columns: [column('item_name', 'Title'), ...(colour ? [column('color_name', 'Colour')] : [])],
  rows: [row('p', 'MUG-P', 'Plain mug', colour ? '' : null), row('c1', 'MUG-P-01', 'Demomark mug red', colour ? '' : null), row('c2', 'MUG-P-02', 'Blue Demomark mug', colour ? '' : null)],
  can: { edit: true, status: false, owner: false, openGate: false, copy: true, export: true, check: false, customize: false, add: false, stop: false, images: true, delete: false, preview: false },
  focus: null, links: { back: '/app/listings', export: '/app/export/sets', changes: '/app/export/changes' }, marketplace: null, owners: [],
  choices: [{ key: 'item_name', label: 'Title', target: 'title', shown: true, fixed: true }, { key: 'color_name', label: 'Colour', target: 'attribute', shown: colour, fixed: false }],
  titleColumn: 'item_name',
});

const place = (at: number, label: string, extra: Partial<ListingCausePlace> = {}): ListingCausePlace =>
  ({ row: at, label, column: 'item_name', start: null, end: null, picture: null, text: null, ...extra });
const action = (code: ListingCauseAction['code'], extra: Partial<ListingCauseAction> = {}): ListingCauseAction =>
  ({ code, label: 'Do ' + code, hint: null, value: null, max: null, design: null, ...extra });
const cause = (id: string, extra: Partial<ListingCause> = {}): ListingCause => ({
  id, level: 'FIX', levelLabel: 'Fix now', title: 'Cause ' + id, where: '1 place', state: null,
  reasons: [{ message: 'Why ' + id, source: 'Register', date: 'data of 01/12/2026', suggestion: null, link: null }],
  rows: [1], places: [place(1, 'Title of 01')], morePlaces: null, actions: [action('GOTO')], kept: [], done: false, ...extra,
});
const mark = (extra: Partial<ListingCause> = {}) => cause('m:demomark', { title: '“Demomark”', where: '2 places in 2 rows', rows: [1, 2],
  places: [place(1, '01 · Title', { start: 0, end: 8 }), place(2, '02 · Title', { start: 5, end: 13 })], actions: [action('REPLACE', { hint: 'Looks for “Demomark”.', value: '', max: 500 })], ...extra });
const causes = (list: ListingCause[], extra: Partial<ListingCauses> = {}): ListingCauses => ({
  title: `${list.filter(one => !one.done).length} left`, left: list.length, notes: ['Look at the pictures yourself.'], canRecheck: false, pending: false,
  verdicts: [{ code: 'FALSE_POSITIVE', label: 'It is wrong' }, { code: 'CORRECT', label: 'It is right' }], rows: ['p', 'c1', 'c2'], causes: list, more: null, ...extra,
});

function Where() {
  const location = useLocation();
  return <output data-testid="where">{location.pathname + location.search}</output>;
}

/** The editor, or the pictures of the set, with what is left to do answered by `left`, and everything else by `answer` first and by the page after it. */
function show(left: () => ListingCauses | number, answer: (path: string, init?: RequestInit) => Response | undefined = () => undefined, path = '/listings/p') {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => {
    const special = answer(String(input), init);
    if (special) return special;
    if (String(input).endsWith('/causes')) {
      const found = left();
      return typeof found === 'number' ? json({}, found) : json(found);
    }
    return String(input).includes('/findings/') ? json({ risk: { code: 'FIX', label: 'Fix now' }, checkedAt: '01/01 10:05', stale: false, trademarkRan: true, total: 0, groups: [], newRisk: false })
      : json(page());
  });
  vi.stubGlobal('fetch', fetcher);
  return { fetcher, ...render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><MemoryRouter initialEntries={[path]}>
    <Routes>
      <Route path="/listings/:id" element={<ListingScreen t={t} csrf="token" />} />
      <Route path="/listings/:id/images" element={<ImagesScreen t={t} csrf="token" />} />
      <Route path="*" element={<p>elsewhere</p>} />
    </Routes><Where /></MemoryRouter></QueryClientProvider>) };
}

const sent = (fetcher: ReturnType<typeof show>['fetcher'], ending: string) =>
  fetcher.mock.calls.filter(call => String(call[0]).endsWith(ending) && call[1]?.method === 'POST').map(call => JSON.parse(String(call[1]?.body)) as Record<string, unknown>);
const panel = async () => within(await screen.findByRole('complementary', { name: /left|Nothing/ }));
const button = (name: string | RegExp) => screen.getByRole('button', { name });
const title = (sku: string) => screen.getByRole<HTMLInputElement>('textbox', { name: `Title (${sku})` });

beforeEach(() => { vi.stubGlobal('CSS', { escape: (value: string) => value }); });
afterEach(() => { cleanup(); act(discard); vi.unstubAllGlobals(); });

it('tells the words that go from those that come, whole, with a little of what stands around them', () => {
  expect(difference('Demomark mug red', 'Sunny mug red')).toEqual({ head: '', before: 'Demomark', after: 'Sunny', tail: ' mug red' });
  // a word that shares its first letters with the other is shown whole
  expect(difference('a Demomark mug', 'a Demo mug')).toEqual({ head: 'a ', before: 'Demomark', after: 'Demo', tail: ' mug' });
  expect(difference('', 'Red')).toEqual({ head: '', before: '', after: 'Red', tail: '' });
  expect(difference('mug mug', 'mug')).toEqual({ head: '', before: 'mug mug', after: 'mug', tail: '' });
  const long = 'one two three four five six seven eight nine ten ';
  expect(difference(long + 'Demomark ' + long, long + 'Sunny ' + long)).toEqual({ head: '… six seven eight nine ten ', before: 'Demomark', after: 'Sunny', tail: ' one two three four five six …' });
});

it('draws one card for each cause, the first ones at once, with where it comes from and a link to the register', async () => {
  const list = [mark({ reasons: [{ message: 'Like a mark', source: 'USPTO', date: 'data of 01/12/2026', suggestion: 'Another word', link: 'https://tsdr.uspto.gov/#caseNumber=90000001' }] }),
    ...[1, 2, 3, 4, 5].map(number => cause('r:' + number)), cause('r:kept', { level: 'WATCH', levelLabel: 'Worth a look', done: true, state: 'A reason was given', kept: [{ text: 'Our own mark', line: 'Lan, 02/01: right' }] })];
  const { container } = show(() => causes(list, { more: 'And 3 more.' }));
  const left = await panel();
  expect(left.getByRole('button', { name: '6 left' }).getAttribute('aria-expanded')).toBe('true');
  expect(left.getAllByRole('heading', { level: 3 }).slice(0, 5).map(heading => heading.textContent)).toEqual(['Fix now “Demomark”', 'Fix now Cause r:1', 'Fix now Cause r:2', 'Fix now Cause r:3', 'Fix now Cause r:4']);
  expect(left.queryByText('Cause r:5')).toBeNull();
  expect(left.getByText('Another word').closest('details')).toBeNull();
  expect(left.getByText('USPTO · data of 01/12/2026').closest('details')).toBeNull();
  const details = left.getByText(/Like a mark/).closest('details');
  expect(details?.open).toBe(false);
  fireEvent.click(left.getAllByText('app.causes.details')[0]);
  expect(details?.open).toBe(true);
  expect(left.getByRole('link', { name: 'app.objects.logo.link' }).getAttribute('href')).toBe('https://tsdr.uspto.gov/#caseNumber=90000001');
  // what was dealt with is folded under the rest, and still says why it stays
  expect(left.getByText('app.causes.list.done')).toBeDefined();
  expect(left.getByText('“Our own mark” Lan, 02/01: right')).toBeDefined();
  expect(left.getByText('Look at the pictures yourself.')).toBeDefined();
  expect(left.getByText('And 3 more.')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(left.getByRole('button', { name: 'app.causes.list.more' }));
  expect(left.getByRole('heading', { level: 3, name: 'Fix now Cause r:5' })).toBeDefined();
});

it('replaces a mark in every place only in the grid, after it has shown what would change', async () => {
  const change = (at: string, sku: string, before: string, after: string) => ({ row: at, sku, column: 'item_name', before, after });
  const operated = { outcome: 'PREVIEW', notice: '2 cells would change.', limit: 30, problems: [],
    changes: [change('c1', 'MUG-P-01', 'Demomark mug red', 'Sunny mug red'), change('c2', 'MUG-P-02', 'Blue Demomark mug', 'Blue Sunny mug')] };
  const { fetcher, container } = show(() => causes([mark()]), url => url.endsWith('/operation') ? json(operated) : undefined);
  const left = await panel();
  await screen.findByRole('table');
  fireEvent.click(left.getByRole('button', { name: 'Do REPLACE' }));
  const word = left.getByRole('textbox', { name: 'app.causes.with' });
  expect(document.activeElement).toBe(word);
  fireEvent.change(word, { target: { value: 'Sunny' } });
  fireEvent.click(left.getByRole('button', { name: 'app.listing.ops.preview' }));
  expect(await left.findByText('2 cells would change.')).toBeDefined();
  expect(sent(fetcher, '/operation')).toEqual([{ op: 'replace', cause: 'm:demomark', column: null, value: 'Sunny', template: '', row: '', edit: { rows: [] } }]);
  expect([...container.querySelectorAll('del')].map(word => word.textContent)).toEqual(['Demomark', 'Demomark']);
  expect([...container.querySelectorAll('ins')].map(word => word.textContent)).toEqual(['Sunny', 'Sunny']);
  expect((await axe(container)).violations).toEqual([]);
  // nothing is in the grid yet, and another word needs another look at what it would do
  expect(title('MUG-P-01').value).toBe('Demomark mug red');
  fireEvent.change(word, { target: { value: 'Sunnier' } });
  expect(left.queryByRole('button', { name: 'app.listing.ops.apply' })).toBeNull();
  fireEvent.change(word, { target: { value: 'Sunny' } });
  fireEvent.click(left.getByRole('button', { name: 'app.listing.ops.preview' }));
  fireEvent.click(await left.findByRole('button', { name: 'app.listing.ops.apply' }));
  await waitFor(() => expect(title('MUG-P-01').value).toBe('Sunny mug red'));
  expect(title('MUG-P-02').value).toBe('Blue Sunny mug');
  await waitFor(() => expect(document.activeElement).toBe(title('MUG-P-01')));
  // typed and not saved: the card says so until it is, and nothing was sent to be saved
  expect(left.getByText('app.causes.typed')).toBeDefined();
  expect(left.queryByRole('textbox')).toBeNull();
  expect(sent(fetcher, '/save')).toEqual([]);
  fireEvent.change(title('MUG-P-02'), { target: { value: 'Blue Demomark mug' } });
  expect(left.queryByText('app.causes.typed')).toBeNull();
});

it('works out a change over the text that is typed, and again when that text changes', async () => {
  const { fetcher } = show(() => causes([mark()]), url => url.endsWith('/operation')
    ? json({ outcome: 'PREVIEW', notice: 'One cell.', limit: 30, problems: [{ sku: 'MUG-P-02', text: 'not yours' }], changes: [{ row: 'c1', sku: 'MUG-P-01', column: 'item_name', before: 'My Demomark', after: 'My Sunny' }] }) : undefined);
  const left = await panel();
  await screen.findByRole('table');
  fireEvent.change(title('MUG-P-01'), { target: { value: 'My Demomark' } });
  fireEvent.click(left.getByRole('button', { name: 'Do REPLACE' }));
  fireEvent.click(left.getByRole('button', { name: 'app.listing.ops.preview' }));
  expect(await left.findByText('One cell.')).toBeDefined();
  expect(left.getByText(/not yours/)).toBeDefined();
  expect(sent(fetcher, '/operation')[0].edit).toEqual({ rows: [{ id: 'c1', version: 1, values: { item_name: 'My Demomark' } }] });
  fireEvent.change(title('MUG-P-01'), { target: { value: 'My other Demomark' } });
  expect(left.queryByText('One cell.')).toBeNull();
  expect(left.queryByRole('button', { name: 'app.listing.ops.apply' })).toBeNull();
});

it('fills a missing column like the other rows, and brings the column into the grid', async () => {
  let chosen = false;
  const missing = cause('c:color_name', { title: 'Colour is missing', rows: [1, 2], places: [place(1, '01 · Colour', { column: 'color_name' }), place(2, '02 · Colour', { column: 'color_name' })],
    actions: [action('FILL', { hint: 'All other rows have it.', value: 'Red', max: 2000 })] });
  const { fetcher } = show(() => causes([missing]), (url, init) => {
    if (url.endsWith('/operation')) return json({ outcome: 'PREVIEW', notice: '2 cells.', limit: 30, problems: [],
      changes: ['c1', 'c2'].map(id => ({ row: id, sku: id, column: 'color_name', before: '', after: 'Red' })) });
    if (url.endsWith('/columns') && init?.method === 'POST') {
      chosen = true;
      return json({ outcome: 'DONE', notice: 'Kept.' });
    }
    return url.endsWith('/listings/p') ? json(page(chosen)) : undefined;
  });
  const left = await panel();
  await screen.findByRole('table');
  fireEvent.click(left.getByRole('button', { name: 'Do FILL' }));
  expect(left.getByRole<HTMLInputElement>('textbox', { name: 'app.listing.ops.value' }).value).toBe('Red');
  fireEvent.click(left.getByRole('button', { name: 'app.listing.ops.preview' }));
  fireEvent.click(await left.findByRole('button', { name: 'app.listing.ops.apply' }));
  // a person sees what they are about to save: the column is in the grid now, with the typed text in it
  expect((await screen.findByRole<HTMLInputElement>('textbox', { name: 'Colour (MUG-P-01)' })).value).toBe('Red');
  expect(screen.getByRole<HTMLInputElement>('textbox', { name: 'Colour (MUG-P-02)' }).value).toBe('Red');
  expect(sent(fetcher, '/columns')).toEqual([{ columns: ['color_name'] }]);
  await waitFor(() => expect(document.activeElement).toBe(screen.getByRole('textbox', { name: 'Colour (MUG-P-01)' })));
});

it('goes to the place in the text, and to the findings of the row for what has no cell', async () => {
  show(() => causes([mark({ actions: [action('GOTO')] }), cause('r:row', { title: 'The whole row', rows: [2], places: [place(2, '02 · Whole row', { column: null })] })]));
  const left = await panel();
  await screen.findByRole('table');
  fireEvent.click(left.getAllByRole('button', { name: 'Do GOTO' })[0]);
  await waitFor(() => expect(document.activeElement).toBe(title('MUG-P-01')));
  expect([title('MUG-P-01').selectionStart, title('MUG-P-01').selectionEnd]).toEqual([0, 8]);
  // every place is a way of its own
  fireEvent.click(left.getByText('2 places in 2 rows'));
  fireEvent.click(left.getByRole('button', { name: '02 · Title' }));
  await waitFor(() => expect(document.activeElement).toBe(title('MUG-P-02')));
  fireEvent.click(left.getAllByRole('button', { name: 'Do GOTO' })[1]);
  await waitFor(() => expect(document.activeElement?.id).toBe('found-c2'));
  expect(button('app.listing.findings.hide')).toBeDefined();
});

it('shows only the rows of a cause, says so over the grid, and shows all again when the cause is gone', async () => {
  let list = [cause('r:1', { level: 'WATCH', where: '2 places in 2 rows', rows: [1, 2], actions: [action('KEEP', { max: 1000 })] }), cause('r:2', { rows: [0], places: [place(0, 'Parent · Title')] })];
  show(() => causes(list), url => {
    if (!url.endsWith('/causes/keep')) return undefined;
    list = list.slice(1);
    return json({ outcome: 'DONE', notice: 'The reason is kept.' });
  });
  const left = await panel();
  await screen.findByRole('table');
  const rows = () => within(screen.getByRole('table')).getAllByRole('row').length - 1;
  const only = () => left.getByRole('button', { name: 'app.causes.rows.only' });
  expect(rows()).toBe(3);
  fireEvent.click(left.getByText('2 places in 2 rows'));
  fireEvent.click(only());
  expect(rows()).toBe(2);
  expect(only().getAttribute('aria-pressed')).toBe('true');
  fireEvent.click(button('app.causes.rows.all'));
  expect(rows()).toBe(3);
  // the way to a place in a row that is left out shows every row again
  fireEvent.click(only());
  fireEvent.click(left.getByRole('button', { name: 'Do GOTO' }));
  await waitFor(() => expect(document.activeElement).toBe(title('MUG-P')));
  expect(rows()).toBe(3);
  fireEvent.click(only());
  expect(rows()).toBe(2);
  fireEvent.click(left.getByRole('button', { name: 'Do KEEP' }));
  fireEvent.click(left.getByRole('radio', { name: 'It is wrong' }));
  fireEvent.change(left.getByRole('textbox', { name: 'app.causes.keep.reason' }), { target: { value: 'A plain word' } });
  fireEvent.click(left.getByRole('button', { name: 'app.causes.keep.save' }));
  await waitFor(() => expect(rows()).toBe(3));
  expect(screen.queryByRole('button', { name: 'app.causes.rows.all' })).toBeNull();
});

it('says that the list is not true any more, and reads it again', async () => {
  const { fetcher } = show(() => causes([mark()]), url => url.endsWith('/operation') ? json({ outcome: 'REJECTED', notice: 'The checks have changed.', limit: 30, problems: [], changes: [] }) : undefined);
  const left = await panel();
  fireEvent.click(left.getByRole('button', { name: 'Do REPLACE' }));
  fireEvent.click(left.getByRole('button', { name: 'app.listing.ops.preview' }));
  expect((await left.findByRole('alert')).textContent).toBe('The checks have changed.');
  expect(left.queryByRole('textbox')).toBeNull();
  await waitFor(() => expect(fetcher.mock.calls.filter(call => String(call[0]).endsWith('/causes'))).toHaveLength(2));
});

it('leaves a warning as it is only with a reason, and not over a text that is not saved', async () => {
  let done = false;
  const watch = () => cause('r:word', { level: 'WATCH', levelLabel: 'Worth a look', actions: [action('KEEP', { label: done ? 'Change the reason' : 'Keep it', hint: 'Kept with your name.', max: 1000 })], done });
  const { fetcher, container } = show(() => causes([watch()], { title: done ? 'Nothing left' : '1 left' }), url => {
    if (!url.endsWith('/causes/keep')) return undefined;
    done = true;
    return json({ outcome: 'DONE', notice: 'The reason is kept.' });
  });
  const left = await panel();
  await screen.findByRole('table');
  fireEvent.click(left.getByRole('button', { name: 'Keep it' }));
  const save = () => left.getByRole<HTMLButtonElement>('button', { name: 'app.causes.keep.save' });
  expect(document.activeElement).toBe(left.getByRole('radio', { name: 'It is wrong' }));
  expect(save().disabled).toBe(true);
  fireEvent.click(left.getByRole('radio', { name: 'It is right' }));
  fireEvent.change(left.getByRole('textbox', { name: 'app.causes.keep.reason' }), { target: { value: '  ' } });
  expect(save().disabled).toBe(true);
  fireEvent.change(left.getByRole('textbox', { name: 'app.causes.keep.reason' }), { target: { value: 'We may use it' } });
  expect(save().disabled).toBe(false);
  expect((await axe(container)).violations).toEqual([]);
  // the reason is of the text that is stored
  fireEvent.change(title('MUG-P-01'), { target: { value: 'Something else' } });
  expect(save().disabled).toBe(true);
  expect(left.getByText('app.causes.keep.first')).toBeDefined();
  act(discard);
  fireEvent.click(save());
  await waitFor(() => expect(sent(fetcher, '/causes/keep')).toEqual([{ cause: 'r:word', verdict: 'CORRECT', note: 'We may use it' }]));
  expect(await left.findByText('The reason is kept.')).toBeDefined();
  // the card has moved to what was dealt with, so the focus is on the title, which says how many are left
  const head = await screen.findByRole('button', { name: 'Nothing left' });
  expect(document.activeElement).toBe(head);
  // a reason that is asked for again begins with the one that was given
  fireEvent.click(left.getByText('app.causes.list.done'));
  fireEvent.click(left.getByRole('button', { name: 'Change the reason' }));
  expect(left.getByRole<HTMLTextAreaElement>('textbox', { name: 'app.causes.keep.reason' }).value).toBe('We may use it');
  expect(left.getByRole<HTMLInputElement>('radio', { name: 'It is right' }).checked).toBe(true);
});

it('asks the designer for a new version of the design a mark is printed on', async () => {
  const printed = cause('m:zorvex', { places: [place(0, 'Picture 1', { column: null, picture: 'a1' })], rows: [0],
    actions: [action('ASK', { hint: 'Design “Spring mug”, version 2', value: 'On the design: “ZORVEX”.', max: 1000, design: 'd1' }), action('DESIGN', { design: 'd1' })] });
  const { fetcher } = show(() => causes([printed]), url => url === '/app-api/design-checks/d1/return' ? json({ outcome: 'DONE', notice: 'Asked the designer.', id: 'd1' }) : undefined);
  const left = await panel();
  // the picture is a link to it on "Ảnh", for the row it belongs to
  expect(left.getByRole('link', { name: 'Picture 1', hidden: true }).getAttribute('href')).toBe('/listings/p/images?row=p&picture=a1');
  expect(left.getByRole('link', { name: 'Do DESIGN' }).getAttribute('href')).toBe('/design-check/d1');
  fireEvent.click(left.getByRole('button', { name: 'Do ASK' }));
  const note = left.getByRole<HTMLTextAreaElement>('textbox', { name: 'app.designcheck.return.note' });
  expect(note.value).toBe('On the design: “ZORVEX”.');
  // Escape closes the form and the focus is where it was
  fireEvent.keyDown(note, { key: 'Escape' });
  expect(left.queryByRole('textbox')).toBeNull();
  expect(document.activeElement).toBe(left.getByRole('button', { name: 'Do ASK' }));
  fireEvent.click(left.getByRole('button', { name: 'Do ASK' }));
  fireEvent.click(left.getByRole('button', { name: 'app.designcheck.return.submit' }));
  await waitFor(() => expect(sent(fetcher, '/design-checks/d1/return')).toEqual([{ note: 'On the design: “ZORVEX”.' }]));
  expect(await left.findByText('Asked the designer.')).toBeDefined();
});

it('leads to the other tab for what stands in a text when it is drawn beside the pictures', async () => {
  const images = { id: 'p', sku: 'MUG-P', canEdit: true, canAdd: true, max: 20, maxMegabytes: 10, maxMegapixels: 25, items: [] };
  show(() => causes([mark({ places: [place(1, '01 · Title'), place(1, '01 · Picture 1', { column: null, picture: 'a1' })], actions: [action('REPLACE'), action('PICTURE')] })]),
    url => url.endsWith('/images') ? json(images) : undefined, '/listings/p/images');
  const left = await panel();
  expect(left.queryByRole('button', { name: 'Do REPLACE' })).toBeNull();
  expect(left.getByRole('link', { name: 'app.causes.do.content' }).getAttribute('href')).toBe('/listings/p?row=c1');
  expect(left.getByRole('link', { name: 'Do PICTURE' }).getAttribute('href')).toBe('/listings/p/images?row=c1&picture=a1');
  // there are no rows here to show less of
  expect(left.queryByRole('button', { name: 'app.causes.rows.only', hidden: true })).toBeNull();
});

it('checks again what was not checked, and says what the server said', async () => {
  const { fetcher } = show(() => causes([], { title: 'Nothing left yet', canRecheck: true, notes: ['2 rows are not checked.'] }),
    url => url.endsWith('/listings/recheck') ? json({ done: 0, rows: 0, lines: [{ sku: 'MUG-P', text: 'It is being checked already.' }] }) : undefined);
  const left = await panel();
  fireEvent.click(left.getByRole('button', { name: 'app.listings.bulk.recheck' }));
  expect((await left.findByRole('alert')).textContent).toBe('It is being checked already.');
  expect(sent(fetcher, '/listings/recheck')).toEqual([{ ids: ['p'] }]);
});

it('draws nothing where listings are not checked, and offers to read again what could not be read', async () => {
  show(() => 404);
  await screen.findByRole('table');
  await waitFor(() => expect(document.querySelector('.editor-causes')).toBeNull());
  cleanup();
  let broken = true;
  show(() => broken ? 500 : causes([mark()]));
  expect((await screen.findByRole('alert')).textContent).toContain('app.causes.failed');
  broken = false;
  fireEvent.click(button('app.web.retry'));
  expect(await screen.findByRole('button', { name: '1 left' })).toBeDefined();
});

it('stays folded or open as the person left it', async () => {
  show(() => causes([mark()]));
  fireEvent.click(await screen.findByRole('button', { name: '1 left' }));
  expect(button('1 left').getAttribute('aria-expanded')).toBe('false');
  expect(screen.queryByRole('button', { name: 'Do REPLACE' })).toBeNull();
  cleanup();
  show(() => causes([mark()]));
  expect((await screen.findByRole('button', { name: '1 left' })).getAttribute('aria-expanded')).toBe('false');
  fireEvent.click(button('1 left'));
  expect(button('Do REPLACE')).toBeDefined();
});
