import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Queue from '.';
import Notices from './notices';
import ReviewSetScreen from './set';

const t = (key: string) => key;
const root = '00000000-0000-4000-8000-00000000f001';
const child = '00000000-0000-4000-8000-00000000f002';
const other = '00000000-0000-4000-8000-00000000f003';
const round = '00000000-0000-4000-8000-00000000f0b1';

const line = (id: string, sku: string, why: string | null) => ({
  root: id, round, fingerprint: 'print-' + sku, sku, title: 'Synthetic set', account: 'Synthetic shop', marketplace: 'Amazon', brand: 'Nobrand',
  children: 2, fresh: 1, changed: 0, errors: 0, warnings: 0, comments: 0, age: '2 h', sentAt: '01/12/2026 10:00', sentBy: 'seller@example.test', why,
});
const queue = {
  accounts: [], brands: [], sellers: [], account: '', brand: '', seller: '',
  rows: [line(root, 'SET-1', null), line(other, 'SET-2', 'Open it to approve')], page: 1, pages: 1, total: 2,
};
const row = (id: string, sku: string, hash: string) => ({
  id, sku, parent: id === root, group: 'changed', groupLabel: 'Changed', basis: 'Compared with the approved version', hash,
  cells: [{ value: 'New title ' + sku, before: 'Old title', mark: null, markLabel: null }], findings: [],
});
const set = {
  id: root, project: other, sku: 'SET-1', title: 'Synthetic set', account: 'Synthetic shop', marketplace: 'Amazon', brand: 'Nobrand',
  statusCode: 'in_review', status: 'In review', round, sentBy: 'seller@example.test', sentAt: '01/12/2026 10:00', own: false, canOpenGate: false,
  blockedRows: [], unapproved: 2, fresh: 0, changed: 2, newComments: 0, allColumns: false,
  columns: [{ key: 'item_name', header: 'Title', longText: false }],
  rows: [root, child].map((id, index) => ({ id, sku: 'SET-1-' + index, parent: !index, group: 'changed', groupLabel: 'Changed', errors: 0, warnings: 0, comments: 0 })),
  grid: [row(root, 'SET-1-0', 'hash-0')], next: 1 as number | null,
  comments: [], sentences: [{ code: other, label: 'Name the size' }], canManageSentences: false, nextSet: null, setHref: '/console/workspace/families/' + root,
};

let calls: { url: string; body: Record<string, unknown> | null }[] = [];

function serve(first: Record<string, unknown> = set) {
  calls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const body = init?.body ? JSON.parse(init.body as string) : null;
    calls.push({ url, body });
    if (init?.method === 'POST') {
      if (url.endsWith('/approve') && url !== '/app-api/review/approve') return Response.json({ data: { done: true, message: 'Approved 2 rows.', blockers: [], next: null } });
      if (url.endsWith('/changes')) return Response.json({ data: { done: true, message: 'Sent back.', blockers: [], next: null } });
      return Response.json({ data: { message: 'Saved.', problem: null } });
    }
    if (url.startsWith('/app-api/review/notices')) {
      return Response.json({ data: { items: [{ id: 1, text: 'Approved', sku: 'SET-1', account: 'Synthetic shop', href: '/console/x', at: '01/12/2026', unread: true }], unread: 1, email: true, digest: false, reviews: false } });
    }
    if (url.includes('from=1')) return Response.json({ data: { ...first, grid: [row(child, 'SET-1-1', 'hash-1')], next: null } });
    if (url.startsWith('/app-api/review/' + root)) return Response.json({ data: structuredClone(first) });
    return Response.json({ data: queue });
  }));
}

const show = (address: string) => render(<QueryClientProvider client={new QueryClient()}>
  <MemoryRouter initialEntries={[address]}><Routes>
    <Route path="/review" element={<Queue t={t} csrf="synthetic" />} />
    <Route path="/review/:id" element={<ReviewSetScreen t={t} csrf="synthetic" />} />
    <Route path="/notifications" element={<Notices t={t} csrf="synthetic" />} />
  </Routes></MemoryRouter>
</QueryClientProvider>);

const press = (key: string) => fireEvent.keyDown(document.activeElement ?? document.body, { key });
const posted = (suffix: string) => calls.find(call => call.body && call.url.endsWith(suffix))?.body;

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('approves several clean sets at once, and only those can be selected', async () => {
  serve();
  const { container } = show('/review');
  const boxes = await screen.findAllByRole('checkbox');
  expect(boxes[1]).toHaveProperty('disabled', true);
  expect((await axe(container)).violations).toEqual([]);

  fireEvent.click(boxes[0]);
  fireEvent.click(screen.getByRole('button', { name: 'app.review.bulk.approve' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'app.review.bulk.approve' }));

  expect(await screen.findByText('Saved.')).toBeTruthy();
  expect(posted('/review/approve')).toEqual({ items: [{ root, round, fingerprint: 'print-SET-1' }] });
});

test('reads every part of a set and approves with the keyboard exactly the rows shown', async () => {
  serve();
  const { container } = show('/review/' + root);
  expect(await screen.findByText('New title SET-1-1')).toBeTruthy();
  expect(screen.getByText('New title SET-1-0')).toBeTruthy();
  expect((await axe(container)).violations).toEqual([]);

  press('a');
  const dialog = screen.getByRole('dialog');
  // no key acts over a box
  press('r');
  expect(screen.getAllByRole('dialog')).toHaveLength(1);
  fireEvent.click(within(dialog).getByRole('button', { name: 'app.review.approve' }));

  // the last set that waited: back to the queue, which says what was done
  expect(await screen.findByText('Approved 2 rows.')).toBeTruthy();
  expect(posted('/approve')).toMatchObject({ round, seen: { [root]: 'hash-0', [child]: 'hash-1' } });
});

test('moves between rows with j and k, writes about a cell with c and sends the set back with r', async () => {
  serve();
  show('/review/' + root);
  await screen.findByText('New title SET-1-1');
  const rows = () => [...document.querySelectorAll('tr[data-row]')];

  press('j');
  expect(document.activeElement).toBe(rows()[0]);
  press('j');
  expect(document.activeElement).toBe(rows()[1]);
  press('k');
  expect(document.activeElement).toBe(rows()[0]);

  press('/');
  const filter = screen.getByRole('searchbox');
  expect(document.activeElement).toBe(filter);
  // while somebody types the keys are letters; Escape leaves the field
  press('a');
  expect(screen.queryByRole('dialog')).toBeNull();
  press('Escape');
  expect(document.activeElement).not.toBe(filter);

  press('?');
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'app.review.close' }));

  screen.getAllByRole('button', { name: 'app.review.cell.write' })[1].focus();
  press('c');
  const cell = screen.getByRole('dialog');
  fireEvent.change(within(cell).getByRole('combobox'), { target: { value: other } });
  fireEvent.click(within(cell).getByRole('button', { name: 'app.review.comment.send' }));
  expect(await screen.findByText('Saved.')).toBeTruthy();
  expect(posted('/comments')).toEqual({ listing: child, column: 'item_name', body: 'Name the size' });
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

  await waitFor(() => expect(screen.getByRole('button', { name: 'app.review.changes' })).toHaveProperty('disabled', false));
  press('r');
  const back = screen.getByRole('dialog');
  const send = within(back).getByRole('button', { name: 'app.review.changes' });
  // nothing was written in this round yet: a note is needed
  expect(send).toHaveProperty('disabled', true);
  fireEvent.change(within(back).getByRole('textbox'), { target: { value: 'Shorter titles' } });
  fireEvent.click(send);
  expect(await screen.findByText('Sent back.')).toBeTruthy();
  expect(posted('/changes')).toEqual({ round, note: 'Shorter titles' });
});

test('offers no approval of a set that is the reviewer own', async () => {
  serve({ ...set, own: true, next: null });
  show('/review/' + root);
  expect(await screen.findByText('app.review.own')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'app.review.approve' })).toHaveProperty('disabled', true);
  press('a');
  expect(screen.queryByRole('dialog')).toBeNull();
});

test('a held row needs a lead to open the gate and give a reason', async () => {
  serve({ ...set, canOpenGate: true, blockedRows: ['SET-1-1: has an error'], next: null });
  show('/review/' + root);
  await screen.findByText('New title SET-1-0');
  press('a');
  const dialog = screen.getByRole('dialog');
  const approve = within(dialog).getByRole('button', { name: 'app.review.approve' });
  expect(approve).toHaveProperty('disabled', true);
  fireEvent.click(within(dialog).getByRole('checkbox'));
  fireEvent.change(within(dialog).getByRole('textbox'), { target: { value: 'Known wording' } });
  fireEvent.click(approve);
  await waitFor(() => expect(posted('/approve')).toMatchObject({ open: true, reason: 'Known wording' }));
});

test('lists the notifications and saves the choice of e-mails', async () => {
  serve();
  const { container } = show('/notifications');
  expect(await screen.findByRole('link', { name: 'SET-1' })).toBeTruthy();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(screen.getByRole('checkbox'));
  fireEvent.click(screen.getByRole('button', { name: 'app.review.prefs.save' }));
  expect(await screen.findByText('Saved.')).toBeTruthy();
  expect(posted('/preference')).toEqual({ email: false, digest: false });
});

test('n opens the next set that waits, and does nothing when there is none', async () => {
  const following = '33333333-3333-4333-8333-333333333333';
  serve({ ...set, nextSet: following });
  show('/review/' + root);
  await screen.findByText('New title SET-1-1');
  press('n');
  await waitFor(() => expect(calls.some(call => call.url.startsWith('/app-api/review/' + following))).toBe(true));
  cleanup();
  serve();
  show('/review/' + root);
  await screen.findByText('New title SET-1-1');
  const before = calls.length;
  press('n');
  expect(calls.length).toBe(before);
});
