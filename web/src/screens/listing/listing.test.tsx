import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { Link, MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import { discard } from '../../drafts';
import ListingScreen from './index';
import { size } from './edit';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });
const risk = (code: string, label: string) => ({ code, label });
const cell = (name: string, value: string, mark: string | null = null, editable = true) => ({ name, value, mark, markLabel: mark ? 'Mark ' + mark : null, editable });
const row = (id: string, sku: string, extra: object = {}) => ({
  id, sku, parent: false, title: 'Mug ' + sku, status: { code: 'DRAFT', label: 'Draft' }, risk: risk('NONE', 'Not checked'), version: 1, editable: true, divergent: false,
  stale: false, otherTemplate: false, needsExport: false, errors: 0, warnings: 0, rules: [], hasFindings: true, added: false, stopped: false, designText: '',
  cells: [cell(`v.${id}.item_name`, 'Plain mug ' + sku), cell(`v.${id}.bullet_point1`, 'Holds hot drinks')], ...extra,
});
const page = (extra: object = {}) => ({
  id: 'p', kind: 'SET', sku: 'MUG-P', title: 'Plain mug',
  header: { account: 'Amazon Alpha', marketplace: 'Amazon', project: 'Alpha', brand: 'Zeta Brand', status: { code: 'DRAFT', label: 'Draft' }, owner: 'seller@example.test',
    ownerId: 'o', updatedLabel: '01/01 10:00', lastChange: null, divergent: false },
  risk: risk('FIX', 'Fix now'), gate: { active: true, lines: [{ id: 'c1', sku: 'MUG-P-01', reasons: ['Not checked'], opened: false, openedReason: null }], reasonMax: 500 },
  head: { children: 2, ok: 0, watch: 1, fix: 1, unchecked: 0, pending: 0 },
  columns: [{ key: 'item_name', label: 'Title', target: 'Title', multiline: false, extra: false, required: true, requiredTip: 'Template X', options: null, mode: 'chars', limit: 20 },
    { key: 'bullet_point1', label: 'Bullet 1', target: 'Bullet', multiline: true, extra: false, required: false, requiredTip: null, options: null, mode: null, limit: null }],
  rows: [row('p', 'MUG-P', { parent: true }),
    row('c1', 'MUG-P-01', { risk: risk('FIX', 'Fix now'), rules: ['r1'], cells: [cell('v.c1.item_name', 'Plain mug red', 'severe'), cell('v.c1.bullet_point1', 'Holds hot drinks')] }),
    row('c2', 'MUG-P-02', { risk: risk('OK', 'OK'), rules: [] })],
  rules: [{ id: 'r1', severity: 'severe', levelLabel: 'Error', message: 'Title has a banned word', rows: 1, field: 'title', template: false }],
  can: { edit: false, status: false, owner: false, openGate: false, copy: true, export: true, check: false, customize: false, add: false, stop: false, images: false, delete: false }, focus: null,
  links: { back: '/app/listings', export: '/app/export/sets', changes: '/app/export/changes' }, marketplace: null, owners: [], choices: [], titleColumn: 'item_name', ...extra,
});
const findings = (extra: object = {}) => ({
  risk: risk('FIX', 'Fix now'), checkedAt: '01/01 10:05', stale: false, trademarkRan: true, total: 1,
  groups: [{ field: 'title', label: 'Title', column: 'item_name', template: false,
    findings: [{ severity: 'severe', level: 'Error', message: 'Banned word', suggestion: 'Remove it', mark: 'red', source: 'Rule', rule: 'banned', start: 10, end: 13, merged: false }] }], ...extra,
});

function Where() {
  const location = useLocation();
  return <output data-testid="where">{location.pathname + location.search}</output>;
}

function show(answer: (path: string, init?: RequestInit) => Response, path = '/listings/p') {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <Routes><Route path="/listings/:id" element={<ListingScreen t={t} csrf="token" />} /><Route path="/listings/:id/images" element={<Link to="/listings/p">content</Link>} /></Routes>
    <Where /></MemoryRouter></QueryClientProvider>) };
}

afterEach(() => { cleanup(); act(discard); vi.unstubAllGlobals(); });

it('draws a set as a grid with the words of the checks and no "OK" for what was not checked', async () => {
  const { container } = show(() => json(page()));
  expect(await screen.findByRole('heading', { level: 1, name: 'Plain mug' })).toBeDefined();
  const grid = screen.getByRole('table');
  expect(within(grid).getAllByRole('row')).toHaveLength(4);
  expect(within(grid).getByText('Plain mug red').getAttribute('data-mark')).toBe('severe');
  // the parent was never checked: its chip says so
  const parent = within(grid).getByRole('row', { name: /MUG-P app\.listing\.row\.parent/ });
  expect(within(parent).getByText('Not checked')).toBeDefined();
  expect(within(parent).queryByText('OK')).toBeNull();
  expect(screen.getAllByText('Fix now').length).toBeGreaterThan(0);
  expect((await axe(container)).violations).toEqual([]);
});

it('narrows the rows to the ones that have a finding when the person picks it, and shows all again', async () => {
  show(() => json(page()));
  await screen.findByRole('table');
  fireEvent.click(screen.getByRole('button', { name: /Title has a banned word/ }));
  expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(2);
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.rules.all' }));
  expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(4);
});

it('reads the findings of a row when it is opened, marks the place and goes to the cell', async () => {
  const { fetcher } = show(path => path.includes('/findings/') ? json(findings()) : json(page()));
  await screen.findByRole('table');
  expect(fetcher.mock.calls.some(call => String(call[0]).includes('/findings/'))).toBe(false);
  fireEvent.click(screen.getAllByRole('button', { name: 'app.listing.findings.show' })[1]);
  expect(await screen.findByText('Banned word')).toBeDefined();
  expect(String(fetcher.mock.calls.find(call => String(call[0]).includes('/findings/'))![0])).toContain('/app-api/listings/p/findings/c1');
  expect(document.querySelector('mark')?.textContent).toBe('red');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.findings.goto' }));
  expect(document.activeElement?.id).toBe('cell-c1-item_name');
});

it('says a result of text that has changed is not a result, never an empty list', async () => {
  show(path => path.includes('/findings/') ? json(findings({ stale: true, checkedAt: null, total: 0, groups: [], risk: risk('NONE', 'Not checked') })) : json(page()));
  await screen.findByRole('table');
  fireEvent.click(screen.getAllByRole('button', { name: 'app.listing.findings.show' })[1]);
  expect(await screen.findByText('app.listing.findings.stale')).toBeDefined();
  expect(screen.queryByText('app.listing.findings.none')).toBeNull();
});

it('draws a listing that stands alone as its fields and reads its findings at once', async () => {
  const { fetcher } = show(path => path.includes('/findings/') ? json(findings())
    : json(page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true })], rules: [], gate: { active: false, lines: [] } })));
  expect(await screen.findByRole('heading', { level: 2, name: 'app.listing.fields' })).toBeDefined();
  expect(screen.queryByRole('table')).toBeNull();
  expect(await screen.findByText('Banned word')).toBeDefined();
  expect(document.getElementById('cell-p-item_name')?.textContent).toBe('Plain mug ETSY-1');
  expect(fetcher.mock.calls.some(call => String(call[0]).includes('/findings/p'))).toBe(true);
});

it('asks the USPTO again about the filing a finding of the row names, and offers it for no other finding', async () => {
  const [group] = findings().groups;
  let filing: object = { serial: '90000001', status: 'Not checked again', pending: false };
  const { fetcher } = show((path, init) => {
    if (init?.method === 'POST') {
      filing = { ...filing, note: 'Being checked', pending: true };
      return json({ outcome: 'PENDING', notice: 'Asked already' });
    }
    return path.includes('/findings/')
      ? json(findings({ total: 2, groups: [{ ...group, findings: [{ ...group.findings[0], uspto: filing }, { ...group.findings[0], message: 'Another word' }] }] }))
      : json(page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true })], rules: [], gate: { active: false, lines: [] } }));
  });
  expect(await screen.findByText('Not checked again')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.uspto.check' }));
  expect(await screen.findByText('Asked already')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => (call[1] as RequestInit | undefined)?.method === 'POST');
  expect(String(sent?.[0])).toBe('/app-api/listings/p/findings/p/uspto-check');
  expect(JSON.parse(String((sent?.[1] as RequestInit).body))).toEqual({ serial: '90000001' });
  expect(screen.getAllByText('Error')).toHaveLength(2);
});

it('marks the new risks of a row as seen, only where the person may change it', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'Marked.' })
    : path.includes('/findings/') ? json(findings({ newRisk: true }))
    : json(page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true })], rules: [], gate: { active: false, lines: [] } })));
  fireEvent.click(await screen.findByRole('button', { name: 'app.listing.ack' }));
  await waitFor(() => expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/findings/p/acknowledge'))).toBe(true));
  expect(await screen.findByText('Marked.')).toBeDefined();
});

it('shows no button to mark the new risks of a row the person may not change', async () => {
  show(path => path.includes('/findings/') ? json(findings({ newRisk: true }))
    : json(page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true, editable: false })], rules: [], gate: { active: false, lines: [] } })));
  expect(await screen.findByText('app.listing.findings.new')).toBeDefined();
  expect(screen.queryByRole('button', { name: 'app.listing.ack' })).toBeNull();
});

it('j and k open the next and the previous listing of the list the person came from, and nothing while typing', async () => {
  sessionStorage.setItem('lg.list.ids', JSON.stringify(['a', 'p', 'z']));
  show(path => path.includes('/findings/') ? json(findings()) : json(page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true })], rules: [], gate: { active: false, lines: [] } })));
  await screen.findByRole('heading', { level: 2, name: 'app.listing.fields' });
  const typing = document.createElement('input');
  document.body.appendChild(typing);
  fireEvent.keyDown(typing, { key: 'j' });
  expect(screen.getByTestId('where').textContent).not.toContain('/listings/z');
  typing.remove();
  fireEvent.keyDown(document.body, { key: 'j' });
  await waitFor(() => expect(screen.getByTestId('where').textContent).toContain('/listings/z'));
  sessionStorage.clear();
});

it('moves the address of a child to the address of its set, with the row in view', async () => {
  show(path => json(path.includes('/listings/c2') ? page({ id: 'p', focus: 'c2' }) : page()), '/listings/c2');
  await screen.findByRole('table');
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/p?row=c2'));
  cleanup();
  // the row a person chose on another tab wins over the one of the address
  show(path => json(path.includes('/listings/c2') ? page({ id: 'p', focus: 'c2' }) : page()), '/listings/c2?row=c1');
  await screen.findByRole('table');
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/p?row=c1'));
});

it('tells a person who may not see the listing, without the listing', async () => {
  show(() => new Response(JSON.stringify({ title: 'Not Found', status: 404 }), { status: 404, headers: { 'Content-Type': 'application/problem+json' } }));
  expect(await screen.findByText('app.listing.missing')).toBeDefined();
  expect(screen.queryByRole('table')).toBeNull();
});

const mine = { can: { edit: true, status: true, owner: false, openGate: false, copy: true, export: true, check: true, customize: false, add: false, stop: false, images: false, delete: false } };
const typeInto = (name: string | RegExp, text: string) => fireEvent.change(screen.getByRole('textbox', { name }), { target: { value: text } });
const posted = (fetcher: ReturnType<typeof show>['fetcher'], action: string) => {
  const call = fetcher.mock.calls.find(entry => String(entry[0]).endsWith('/' + action));
  return call ? JSON.parse(String((call[1] as RequestInit).body)) as { rows: { id: string; version: number; values: Record<string, string> }[] } : null;
};
const saved = (extra: object = {}) => json({ outcome: 'SAVED', notice: 'Saved 1 row.', conflict: [], ...extra });

it('lets a person type into a cell, counts by code point, and saves only what changed with the version of the page', async () => {
  const { fetcher, container } = show((path, init) => init?.method === 'POST' ? saved() : json(page(mine)));
  await screen.findByRole('table');
  expect((await axe(container)).violations).toEqual([]);
  const save = screen.getByRole('button', { name: 'app.listing.edit.save' });
  expect((save as HTMLButtonElement).disabled).toBe(true);
  typeInto('Title (MUG-P-01)', 'Mug 🎁🎁');
  expect((save as HTMLButtonElement).disabled).toBe(false);
  fireEvent.keyDown(window, { key: 's', ctrlKey: true });
  await waitFor(() => expect(posted(fetcher, 'save')).not.toBeNull());
  expect(posted(fetcher, 'save')).toEqual({ rows: [{ id: 'c1', version: 1, values: { item_name: 'Mug 🎁🎁' } }] });
  expect(await screen.findByText('Saved 1 row.')).toBeDefined();
  await waitFor(() => expect((screen.getByRole('button', { name: 'app.listing.edit.save' }) as HTMLButtonElement).disabled).toBe(true));
});

it('counts a text by code point and by UTF-8 byte', () => {
  // two emoji are two characters, not four code units; an accented letter is two bytes
  expect(size('Mug 🎁🎁', 'chars')).toBe(6);
  expect(size('é', 'bytes')).toBe(2);
});

it('shows the counter in red when the limit of bytes is passed', async () => {
  show(() => json(page({ ...mine, columns: [{ key: 'item_name', label: 'Title', target: 'Title', multiline: false, extra: false, required: false, requiredTip: null, options: null, mode: 'bytes', limit: 5 }] })));
  await screen.findByRole('table');
  typeInto('Title (MUG-P-01)', 'ééé');
  const counter = document.querySelector('.listing-count[data-over="true"]');
  expect(counter).not.toBeNull();
});

it('shows what two people changed and writes nothing when somebody saved first', async () => {
  show((path, init) => init?.method === 'POST' ? json({ outcome: 'CONFLICT', notice: 'Somebody saved.', conflict: [{ id: 'c1', sku: 'MUG-P-01', cells: [
    { key: 'item_name', label: 'Title', base: 'Plain', yours: 'Mine', theirs: 'Theirs', yoursChanged: true, theirsChanged: true }] }] }) : json(page(mine)));
  await screen.findByRole('table');
  typeInto('Title (MUG-P-01)', 'Mine');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.edit.save' }));
  expect(await screen.findByText('Theirs')).toBeDefined();
  expect(screen.getAllByText('Mine').length).toBeGreaterThan(0);
  // the typed text is still there: the person decides
  expect((screen.getByRole('textbox', { name: 'Title (MUG-P-01)' }) as HTMLInputElement).value).toBe('Mine');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.conflict.reload' }));
  await waitFor(() => expect((screen.getByRole('textbox', { name: 'Title (MUG-P-01)' }) as HTMLInputElement).value).toBe('Plain mug red'));
});

it('keeps the text a person typed over a newer page only once they saw both, and then saves it with the new version', async () => {
  let title = 'Plain mug red';
  let version = 1;
  const { fetcher } = show((path, init) => {
    if (init?.method !== 'POST') {
      return json(page({ ...mine, rows: [row('p', 'MUG-P', { parent: true }), row('c1', 'MUG-P-01', { version, cells: [cell('v.c1.item_name', title), cell('v.c1.bullet_point1', 'Holds hot drinks')] })] }));
    }
    if (JSON.parse(String(init.body)).rows[0].version === version) return saved();
    return json({ outcome: 'CONFLICT', notice: 'Somebody saved.', conflict: [{ id: 'c1', sku: 'MUG-P-01', cells: [
      { key: 'item_name', label: 'Title', base: 'Plain mug red', yours: 'Mine', theirs: title, yoursChanged: true, theirsChanged: true }] }] });
  });
  await screen.findByRole('table');
  typeInto('Title (MUG-P-01)', 'Mine');
  title = 'Theirs';
  version = 2;
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.edit.save' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.listing.conflict.keep' }));
  await waitFor(() => expect(screen.queryByRole('button', { name: 'app.listing.conflict.keep' })).toBeNull());
  expect((screen.getByRole('textbox', { name: 'Title (MUG-P-01)' }) as HTMLInputElement).value).toBe('Mine');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.edit.save' }));
  expect(await screen.findByText('Saved 1 row.')).toBeDefined();
  const saves = fetcher.mock.calls.filter(entry => String(entry[0]).endsWith('/save')).map(entry => JSON.parse(String((entry[1] as RequestInit).body)));
  expect(saves).toEqual([1, 2].map(version => ({ rows: [{ id: 'c1', version, values: { item_name: 'Mine' } }] })));
});

it('keeps what was typed when the person goes to another tab of the listing and comes back', async () => {
  show(() => json(page({ ...mine, can: { ...mine.can, images: true } })));
  await screen.findByRole('table');
  typeInto('Title (MUG-P-01)', 'Not saved');
  expect(screen.getByRole('link', { name: /^app\.listing\.tab\.content/ }).textContent).toContain('app.listing.row.unsaved');
  fireEvent.click(screen.getByRole('link', { name: 'app.listing.images.open' }));
  expect(screen.queryByRole('table')).toBeNull();
  fireEvent.click(screen.getByText('content'));
  await screen.findByRole('table');
  expect((screen.getByRole('textbox', { name: 'Title (MUG-P-01)' }) as HTMLInputElement).value).toBe('Not saved');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.edit.discard' }));
  expect((screen.getByRole('textbox', { name: 'Title (MUG-P-01)' }) as HTMLInputElement).value).toBe('Plain mug red');
  expect(screen.getByRole('link', { name: /^app\.listing\.tab\.content/ }).textContent).not.toContain('app.listing.row.unsaved');
});

it('says that a row the person typed in is not in the set any more, and keeps the text of the others', async () => {
  let rows = [row('p', 'MUG-P', { parent: true }), row('c1', 'MUG-P-01'), row('c2', 'MUG-P-02')];
  const { fetcher } = show((path, init) => init?.method === 'POST' ? saved() : json(page({ ...mine, can: { ...mine.can, images: true }, rows })));
  await screen.findByRole('table');
  typeInto('Title (MUG-P-01)', 'Kept');
  typeInto('Title (MUG-P-02)', 'Gone');
  rows = rows.slice(0, 2);
  fireEvent.click(screen.getByRole('link', { name: 'app.listing.images.open' }));
  fireEvent.click(screen.getByText('content'));
  expect((await screen.findByRole('alert')).textContent).toBe('app.listing.edit.gone');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.edit.save' }));
  await waitFor(() => expect(posted(fetcher, 'save')).toEqual({ rows: [{ id: 'c1', version: 1, values: { item_name: 'Kept' } }] }));
});

it('leads a finding of a picture to the pictures of its row', async () => {
  const [group] = findings().groups;
  show(path => path.includes('/findings/') ? json(findings({ groups: [{ ...group, field: 'image_ocr', column: null, findings: [{ ...group.findings[0], image: 'a1' }] }] })) : json(page()));
  await screen.findByRole('table');
  fireEvent.click(screen.getAllByRole('button', { name: 'app.listing.findings.show' })[1]);
  expect((await screen.findByRole('link', { name: 'app.listing.findings.image' })).getAttribute('href')).toBe('/listings/p/images?row=c1');
});

it('tests the typed text when the person leaves the cell and shows the result as a draft, writing nothing', async () => {
  const draft = { row: row('c1', 'MUG-P-01', { risk: risk('FIX', 'Fix now'), cells: [cell('v.c1.item_name', 'Mug cure', 'severe'), cell('v.c1.bullet_point1', 'Holds hot drinks')] }),
    findings: findings({ checkedAt: '01/01 10:09' }), valid: true, error: null };
  const { fetcher } = show((path, init) => init?.method === 'POST' ? json({ outcome: 'CHECKED', notice: 'Tested 1.', retryAfter: null, rows: [draft] }) : json(page(mine)));
  await screen.findByRole('table');
  typeInto('Title (MUG-P-01)', 'Mug cure');
  fireEvent.blur(screen.getByRole('textbox', { name: 'Title (MUG-P-01)' }));
  expect(await screen.findByText('app.listing.draft')).toBeDefined();
  expect(posted(fetcher, 'check')?.rows[0].values).toEqual({ item_name: 'Mug cure' });
  expect(posted(fetcher, 'save')).toBeNull();
});

it('shows a person who may read but not change the text, with no box to type into', async () => {
  show(() => json(page()));
  await screen.findByRole('table');
  expect(screen.queryByRole('textbox')).toBeNull();
  expect(screen.getByText('app.listing.edit.readonly')).toBeDefined();
});

it('saves the marketplace details of a listing that stands alone with the version of its row', async () => {
  const market = { itemId: '', storeName: '', liveStatus: '', liveStatuses: [{ code: 'LIVE', label: 'Live' }, { code: 'DRAFT', label: 'Draft' }] };
  const { fetcher } = show((path, init) => init?.method === 'POST' ? saved({ notice: 'Marketplace saved.' }) : path.includes('/findings/') ? json(findings())
    : json(page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true, version: 4 })], rules: [], gate: { active: false, lines: [] }, marketplace: market, ...mine })));
  await screen.findByRole('heading', { level: 2, name: 'app.listing.market.title' });
  fireEvent.change(screen.getByLabelText('app.listing.market.item'), { target: { value: '12345' } });
  fireEvent.change(screen.getByLabelText('app.listing.market.status'), { target: { value: 'LIVE' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.market.save' }));
  expect(await screen.findByText('Marketplace saved.')).toBeDefined();
  const call = fetcher.mock.calls.find(entry => String(entry[0]).endsWith('/marketplace'));
  expect(JSON.parse(String((call?.[1] as RequestInit).body))).toEqual({ version: 4, itemId: '12345', storeName: '', liveStatus: 'LIVE' });
});

const body = (fetcher: ReturnType<typeof show>['fetcher'], action: string) => {
  const call = fetcher.mock.calls.find(entry => String(entry[0]).endsWith('/' + action));
  return call ? JSON.parse(String((call[1] as RequestInit).body)) as Record<string, unknown> : null;
};
const done = (notice: string, outcome = 'DONE') => json({ outcome, notice });

it('moves a set to ready to export and says what the server said, and back to a draft once it is not one', async () => {
  const { fetcher, container } = show((path, init) => init?.method === 'POST' ? done('The whole set is ready.') : json(page(mine)));
  await screen.findByRole('table');
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.status.ready' }));
  expect(await screen.findByText('The whole set is ready.')).toBeDefined();
  expect(body(fetcher, 'status')).toEqual({ to: 'READY', open: false, reason: '' });
  expect(screen.queryByRole('checkbox', { name: /app\.listing\.status\.open/ })).toBeNull();
});

it('shows a refusal of the gate as an alert, and a draft with unsaved text cannot change its status', async () => {
  show((path, init) => init?.method === 'POST' ? done('Held back.', 'BLOCKED') : json(page(mine)));
  await screen.findByRole('table');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.status.ready' }));
  expect((await screen.findByText('Held back.')).getAttribute('role')).toBe('alert');
  typeInto('Title (MUG-P-01)', 'Typed');
  expect((screen.getByRole('button', { name: 'app.listing.status.ready' }) as HTMLButtonElement).disabled).toBe(true);
  expect(screen.getByText('app.listing.status.needsave')).toBeDefined();
});

it('lets whoever may open the gate do it with a reason, and not without one', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? done('Opened.') : json(page({ can: { ...mine.can, openGate: true } })));
  await screen.findByRole('table');
  fireEvent.click(screen.getByRole('checkbox', { name: /app\.listing\.status\.open/ }));
  const ready = screen.getByRole('button', { name: 'app.listing.status.ready' }) as HTMLButtonElement;
  expect(ready.disabled).toBe(true);
  fireEvent.change(screen.getByRole('textbox', { name: /app\.listing\.status\.reason/ }), { target: { value: 'The mark is ours' } });
  expect(ready.disabled).toBe(false);
  fireEvent.click(ready);
  expect(await screen.findByText('Opened.')).toBeDefined();
  expect(body(fetcher, 'status')).toEqual({ to: 'READY', open: true, reason: 'The mark is ours' });
});

it('offers the way back to a draft for a set that is not one', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? done('Back to a draft.') : json(page({ ...mine,
    header: { ...page().header, status: { code: 'READY', label: 'Ready' } } })));
  await screen.findByRole('table');
  expect(screen.queryByRole('button', { name: 'app.listing.status.ready' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.status.draft' }));
  expect(await screen.findByText('Back to a draft.')).toBeDefined();
  expect(body(fetcher, 'status')).toEqual({ to: 'DRAFT', open: false, reason: '' });
});

it('changes who is responsible with the version of the listing and reads the page again', async () => {
  const owners = [{ code: 'o', label: 'seller@example.test' }, { code: 'q', label: 'other@example.test' }];
  const { fetcher } = show((path, init) => init?.method === 'POST' ? done('Changed for 3.') : json(page({ can: { ...mine.can, owner: true }, owners })));
  await screen.findByRole('table');
  const save = screen.getByRole('button', { name: 'app.listing.owner.save' }) as HTMLButtonElement;
  expect(save.disabled).toBe(true);
  fireEvent.change(screen.getByRole('combobox', { name: 'app.listing.owner.change' }), { target: { value: 'q' } });
  fireEvent.click(save);
  expect(await screen.findByText('Changed for 3.')).toBeDefined();
  expect(body(fetcher, 'owner')).toEqual({ owner: 'q', version: 1 });
  expect(fetcher.mock.calls.filter(call => String(call[0]).endsWith('/listings/p') && (call[1] as RequestInit | undefined)?.method !== 'POST').length).toBeGreaterThan(1);
});

it('keeps the columns a person adds, the ones every grid has cannot be left out', async () => {
  const choices = [{ key: 'item_name', label: 'Title', target: 'title', shown: true, fixed: true }, { key: 'color_name', label: 'Colour', target: 'attribute', shown: false, fixed: false }];
  const { fetcher } = show((path, init) => init?.method === 'POST' ? done('Columns saved.') : json(page({ choices })));
  await screen.findByRole('table');
  fireEvent.click(screen.getByText('app.listing.columns.title'));
  expect((screen.getByRole('checkbox', { name: /Title/ }) as HTMLInputElement).disabled).toBe(true);
  fireEvent.click(screen.getByRole('checkbox', { name: /Colour/ }));
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.columns.save' }));
  expect(await screen.findByText('Columns saved.')).toBeDefined();
  expect(body(fetcher, 'columns')).toEqual({ columns: ['color_name'] });
});

it('previews an operation on a column, puts the values in the grid as typed text and saves them with the rest', async () => {
  const preview = { outcome: 'PREVIEW', notice: 'The same value in every child (2 children).', limit: 30, problems: [],
    changes: [{ row: 'c1', sku: 'MUG-P-01', column: 'bullet_point1', before: 'Holds hot drinks', after: 'Dishwasher safe' },
      { row: 'c2', sku: 'MUG-P-02', column: 'bullet_point1', before: 'Holds hot drinks', after: 'Dishwasher safe' }] };
  const { fetcher, container } = show((path, init) => path.endsWith('/operation') ? json(preview) : init?.method === 'POST' ? saved() : json(page(mine)));
  await screen.findByRole('table');
  fireEvent.click(screen.getByText('app.listing.ops.title'));
  fireEvent.change(screen.getByRole('combobox', { name: 'app.listing.ops.column' }), { target: { value: 'bullet_point1' } });
  fireEvent.change(screen.getByRole('textbox', { name: 'app.listing.ops.value' }), { target: { value: 'Dishwasher safe' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.ops.preview' }));
  expect(await screen.findByText(/The same value in every child \(2 children\)\./)).toBeDefined();
  expect(body(fetcher, 'operation')).toMatchObject({ op: 'common', column: 'bullet_point1', value: 'Dishwasher safe', edit: { rows: [] } });
  expect((await axe(container)).violations).toEqual([]);
  // nothing is typed yet: the preview wrote nothing
  expect((screen.getByRole('button', { name: 'app.listing.edit.save' }) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.ops.apply' }));
  expect((screen.getByRole('textbox', { name: 'Bullet 1 (MUG-P-01)' }) as HTMLTextAreaElement).value).toBe('Dishwasher safe');
  expect((screen.getByRole('textbox', { name: 'Bullet 1 (MUG-P-02)' }) as HTMLTextAreaElement).value).toBe('Dishwasher safe');
  expect(screen.getByText('app.listing.ops.applied')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.edit.save' }));
  await waitFor(() => expect(posted(fetcher, 'save')).not.toBeNull());
  expect(posted(fetcher, 'save')).toEqual({ rows: [{ id: 'c1', version: 1, values: { bullet_point1: 'Dishwasher safe' } }, { id: 'c2', version: 1, values: { bullet_point1: 'Dishwasher safe' } }] });
});

it('names what an operation could not fill and gives no way to apply what is empty', async () => {
  const preview = { outcome: 'PREVIEW', notice: 'Each child filled from the template (2 children).', limit: 30, changes: [],
    problems: [{ sku: '', text: 'No column is called colour. Nothing was filled.' }] };
  show(path => path.endsWith('/operation') ? json(preview) : json(page(mine)));
  await screen.findByRole('table');
  fireEvent.click(screen.getByText('app.listing.ops.title'));
  fireEvent.change(screen.getByRole('combobox', { name: 'app.listing.ops.how' }), { target: { value: 'pattern' } });
  fireEvent.change(screen.getByRole('textbox', { name: /app\.listing\.ops\.template/ }), { target: { value: '{base} - {colour}' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.ops.preview' }));
  expect(await screen.findByText('No column is called colour. Nothing was filled.')).toBeDefined();
  expect((screen.getByRole('button', { name: 'app.listing.ops.apply' }) as HTMLButtonElement).disabled).toBe(true);
});


const children = { can: { ...mine.can, customize: true, add: true, stop: true }, head: { children: 2, ok: 0, watch: 1, fix: 1, unchecked: 0, pending: 2 } };
const withChildren = () => page({ ...children, rows: [row('p', 'MUG-P', { parent: true }), row('c1', 'MUG-P-01', { added: true }), row('c2', 'MUG-P-02', { stopped: true })] });

it('offers adding children, the Customize rows and the changes not exported yet, and marks what is new or stopped', async () => {
  const { container } = show(() => json(withChildren()));
  await screen.findByRole('table');
  expect(screen.getByRole('link', { name: 'app.listing.children.open' }).getAttribute('href')).toBe('/listings/p/add-children');
  expect(screen.getByRole('link', { name: 'app.listing.customize.open' }).getAttribute('href')).toBe('/listings/p/customize');
  expect(screen.getByRole('link', { name: 'app.listing.pending.open' }).getAttribute('href')).toBe('/export/changes');
  expect(within(screen.getByRole('row', { name: /MUG-P-01/ })).getByText('app.listing.row.added')).toBeDefined();
  expect(within(screen.getByRole('row', { name: /MUG-P-02/ })).getByText('app.listing.row.stopped')).toBeDefined();
  // the parent is not a child: it cannot be chosen to be stopped
  expect(screen.getAllByRole('checkbox')).toHaveLength(2);
  expect((await axe(container)).violations).toEqual([]);
});

it('stops the children that were chosen, and takes the stop back, then reads the page again', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? json({ outcome: 'DONE', notice: '1 children were stopped.' }) : json(withChildren()));
  await screen.findByRole('table');
  const stop = screen.getByRole('button', { name: 'app.listing.stop.do' }) as HTMLButtonElement;
  expect(stop.disabled).toBe(true);
  fireEvent.click(screen.getAllByRole('checkbox', { name: 'app.listing.stop.row' })[0]);
  expect(stop.disabled).toBe(false);
  fireEvent.click(stop);
  expect(await screen.findByText('1 children were stopped.')).toBeDefined();
  const call = fetcher.mock.calls.find(entry => String(entry[0]).endsWith('/stop'));
  expect(JSON.parse(String((call![1] as RequestInit).body))).toEqual({ children: ['c1'], to: 'stop' });
  // the choice is gone with the answer
  await waitFor(() => expect((screen.getByRole('button', { name: 'app.listing.stop.do' }) as HTMLButtonElement).disabled).toBe(true));
});

it('deletes a listing that stands alone only after it asks again, with the version of its row, and goes to the list', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? done('The listing was deleted.') : path.includes('/findings/') ? json(findings())
    : json(page({ kind: 'SINGLE', can: { ...mine.can, delete: true }, rows: [row('p', 'ETSY-1', { parent: true })], rules: [], gate: { active: false, lines: [] } })), '/listings/p');
  await screen.findByRole('heading', { level: 2, name: 'app.listing.fields' });
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.delete.do' }));
  expect(body(fetcher, 'delete')).toBeNull();
  expect((await screen.findByRole('alert')).textContent).toBe('app.listing.delete.ask');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.delete.confirm' }));
  await waitFor(() => expect(body(fetcher, 'delete')).toEqual({ version: 1 }));
});

it('offers no delete for a set', async () => {
  show(() => json(page({ can: { ...mine.can, delete: false } })));
  await screen.findByRole('table');
  expect(screen.queryByRole('button', { name: 'app.listing.delete.do' })).toBeNull();
});

it('lets a person type the printed text in a set, beside the title, and saves it under its own key', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? saved() : json(page(mine)));
  await screen.findByRole('table');
  expect(screen.getAllByRole('columnheader').map(header => header.textContent?.trim()).slice(1, 3))
    .toEqual(['Title app.listing.required', 'app.listing.design.label']);
  typeInto('app.listing.design.label (MUG-P-01)', 'ZORVEX CLUB\nsince 1999');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.edit.save' }));
  await waitFor(() => expect(posted(fetcher, 'save')).not.toBeNull());
  expect(posted(fetcher, 'save')).toEqual({ rows: [{ id: 'c1', version: 1, values: { '@design': 'ZORVEX CLUB\nsince 1999' } }] });
});

it('shows the printed text of a listing that stands alone with its help, and a finding leads to it', async () => {
  const printed = findings({ groups: [{ field: 'design_text', label: 'app.listing.design.label', column: '@design', template: false,
    findings: [{ severity: 'severe', level: 'Error', message: 'Mark in the printed text', suggestion: null, mark: 'zorvex', source: 'Rule', rule: 'watchlist', start: 0, end: 6, merged: false }] }] });
  const single = page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true, designText: 'ZORVEX CLUB' })], rules: [], gate: { active: false, lines: [] }, ...mine });
  const { container } = show(path => path.includes('/findings/') ? json(printed) : json(single));
  const box = await screen.findByRole('textbox', { name: 'app.listing.design.label (ETSY-1)' }) as HTMLTextAreaElement;
  expect(box.value).toBe('ZORVEX CLUB');
  expect(screen.getByText('app.listing.design.help')).toBeDefined();
  // the goto button of the finding puts the focus into the box and selects the mark
  fireEvent.click(await screen.findByRole('button', { name: 'app.listing.findings.goto' }));
  expect(document.activeElement).toBe(box);
  expect([box.selectionStart, box.selectionEnd]).toEqual([0, 6]);
  expect((await axe(container)).violations).toEqual([]);
});
