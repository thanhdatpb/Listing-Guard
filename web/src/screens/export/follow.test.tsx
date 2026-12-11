import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Changes from './changes';
import Posted from './posted';
import ExportSets from './sets';

const t = (key: string) => key;
const first = '00000000-0000-4000-8000-00000000f001';
const second = '00000000-0000-4000-8000-00000000f002';
const account = '00000000-0000-4000-8000-00000000f0a1';

const change = (id: string, sku: string, from: string) => ({
  id, account: from, accountName: 'Synthetic shop', sku, title: 'Synthetic set', exportable: true, single: false, children: 2, added: 0,
  changed: 1, stopped: 0, status: 'Exported', lastExport: '01/12/2026 10:00', owner: '', review: null, reviewPending: false,
});
const changes = {
  accounts: [{ code: account, label: 'Synthetic shop', disabled: false }], account: '', owners: [{ code: '', label: 'Anyone', disabled: false }],
  owner: '', rows: [change(first, 'SET-1', account), change(second, 'SET-2', '00000000-0000-4000-8000-00000000f0a2')], page: 1, pages: 1, total: 2,
};
const setPlan = {
  members: [first], account: 'Synthetic shop', exportable: 1, canExport: true, notices: [], problems: [], counts: [{ label: 'Rows exported', value: 1 }],
  scope: 'CHANGED', scopes: [{ code: 'WHOLE', label: 'Whole set', rows: 3 }, { code: 'CHANGED', label: 'Changed', rows: 1 }],
  withParent: true, withStopped: false, updateValue: '', deleteValue: 'Delete', operationColumn: false,
  sets: [{ id: first, parentSku: 'SET-1', rows: [{ id: second, sku: 'SET-1-A', title: 'Synthetic child', why: 'Edited', parent: false }] }],
  rowTotal: 1, held: [], heldTotal: 0, kind: 'BULK', kinds: [{ code: 'BULK', label: 'Bulk', disabled: false }], medium: 'CLIPBOARD',
  media: [{ code: 'CLIPBOARD', label: 'Paste', disabled: false }], mediumNotes: [], encoding: 'UTF-8', encodings: [], withHeader: false,
  checkValues: false, escape: true, escapeShown: true,
};
const posted = {
  accounts: [{ code: account, label: 'Synthetic shop', disabled: false }], account,
  rows: [{ id: first, sku: 'IX-1', title: 'Synthetic mug', status: 'Exported', updated: '01/12/2026 10:00', action: 'LIVE' }],
  page: 1, pages: 1, total: 1, sets: true,
};

let calls: { url: string; body: Record<string, unknown> }[] = [];

function serve() {
  calls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const body = init?.body ? JSON.parse(init.body as string) : {};
    calls.push({ url, body });
    if (url.startsWith('/app-api/export/changes/')) {
      return Response.json({ data: { rows: [{ id: first, sku: 'SET-1-A', parent: false, kind: 'Edited', fields: [{ header: 'Title', before: 'Old', after: 'New' }] }] } });
    }
    if (url.startsWith('/app-api/export/changes')) return Response.json({ data: changes });
    if (url === '/app-api/export/sets/preview') return Response.json({ data: setPlan });
    if (url === '/app-api/export/sets/paste') return Response.json({ data: { text: 'SET-1-A', notes: [] } });
    if (url === '/app-api/export/posted' && init?.method === 'POST') return Response.json({ data: { done: true, message: 'Marked.' } });
    return Response.json({ data: posted });
  }));
}

const show = (address: string) => render(<QueryClientProvider client={new QueryClient()}>
  <MemoryRouter initialEntries={[address]}><Routes>
    <Route path="/export/changes" element={<Changes t={t} />} />
    <Route path="/export/sets" element={<ExportSets t={t} csrf="synthetic" />} />
    <Route path="/export/posted" element={<Posted t={t} csrf="synthetic" />} />
  </Routes></MemoryRouter>
</QueryClientProvider>);

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('shows what changed in a set and takes the chosen sets to their export', async () => {
  serve();
  const { container } = show('/export/changes');
  const boxes = await screen.findAllByRole('checkbox');
  fireEvent.click(screen.getAllByRole('button', { name: 'app.export.changes.show' })[0]);
  expect(await screen.findByRole('cell', { name: 'New' })).toBeTruthy();
  expect((await axe(container)).violations).toEqual([]);

  // sets of two accounts do not go in one file
  fireEvent.click(boxes[0]);
  fireEvent.click(boxes[1]);
  const go = screen.getByRole('button', { name: 'app.export.changes.export' });
  expect(go).toHaveProperty('disabled', true);
  fireEvent.click(boxes[1]);
  fireEvent.click(go);

  expect(await screen.findByRole('table', { name: 'SET-1' })).toBeTruthy();
  expect(calls.find(call => call.url === '/app-api/export/sets/preview')!.body).toMatchObject({ members: [first] });
});

test('exports the sets with the scope and the count that were shown', async () => {
  serve();
  const { container } = show('/export/sets?member=' + first);
  fireEvent.click(await screen.findByRole('button', { name: 'app.export.go.paste' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'app.export.confirm.yes' }));

  expect(await screen.findByRole('textbox', { name: 'app.export.paste' })).toHaveProperty('value', 'SET-1-A');
  expect(calls.find(call => call.url === '/app-api/export/sets/paste')!.body).toMatchObject({ members: [first], scope: 'CHANGED', confirm: 1 });
  expect(container.querySelectorAll('[data-primary]')).toHaveLength(1);
  expect((await axe(container)).violations).toEqual([]);
});

test('says a listing is on sale and shows what the server answered', async () => {
  serve();
  const { container } = show('/export/posted?account=' + account);
  fireEvent.click(await screen.findByRole('button', { name: 'app.export.posted.live IX-1' }));

  await waitFor(() => expect(calls.some(call => call.body.action === 'LIVE' && call.body.listing === first)).toBe(true));
  expect(await screen.findByText('app.export.posted.of')).toBeTruthy();
  expect((await axe(container)).violations).toEqual([]);
});
