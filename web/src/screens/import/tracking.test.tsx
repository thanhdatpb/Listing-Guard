import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import TrackingImport from './tracking';

const t = (key: string) => key;
const stage = '00000000-0000-4000-8000-00000000f002';
const account = '00000000-0000-4000-8000-00000000e002';

const sheet = {
  fileName: 'synthetic.csv', sheets: ['Sheet1'], sheet: 'Sheet1', headerRow: 1, preview: [{ number: 1, cells: ['Mã SKU', 'Trạng thái'] }],
  columns: [{ index: 0, letters: 'A', header: 'Mã SKU', target: 'SKU', origin: 'guessed' }, { index: 1, letters: 'B', header: 'Trạng thái', target: 'STATUS', origin: 'guessed' }],
  targets: [{ code: '', label: 'Ignore' }, { code: 'SKU', label: 'SKU' }, { code: 'STATUS', label: 'Status' }],
};
const values = {
  columns: [{ target: 'STATUS', label: 'Status', more: 0, values: [{ key: 'đã đăng', text: 'Đã đăng', choice: '' }], options: [{ code: '', label: 'Skip' }, { code: 'LIVE', label: 'Live' }] }],
};
const plan = { rows: 1, created: 1, updated: 0, unchanged: 0, skipped: 0, problems: [], moreProblems: 0, unknownOwners: [], ignored: [] };

let calls: { url: string; init?: RequestInit }[] = [];

function serve() {
  calls = [];
  const data = (value: unknown) => () => Response.json({ data: value });
  const routes: Record<string, () => Response> = {
    '/app-api/tracking-import/files': data({ stage }), '/app-api/tracking-import/sheet': data(sheet), '/app-api/tracking-import/values': data(values),
    '/app-api/tracking-import/preview': data(plan), '/app-api/tracking-import/commit': data({ message: 'Done: 1 new.', plan }),
  };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    return (routes[url] ?? data({ accounts: [{ code: account, label: 'Synthetic shop' }], maxRows: 2000, maxMegabytes: 20 }))();
  }));
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('maps the columns and the words, previews and writes', async () => {
  serve();
  const { container } = render(<QueryClientProvider client={new QueryClient()}><MemoryRouter><TrackingImport t={t} csrf="synthetic" /></MemoryRouter></QueryClientProvider>);
  fireEvent.change(await screen.findByLabelText('app.tracking.file'), { target: { files: [new File(['Mã SKU'], 'synthetic.csv')] } });
  fireEvent.submit(screen.getByRole('button', { name: 'app.tracking.next' }).closest('form')!);
  await screen.findByText('synthetic.csv');
  fireEvent.change(screen.getByLabelText('app.tracking.account'), { target: { value: account } });
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: 'app.tracking.next' }));

  fireEvent.change(await screen.findByRole('combobox', { name: 'app.tracking.values.for' }), { target: { value: 'LIVE' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.tracking.check' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.tracking.commit' }));

  expect((await screen.findByRole('status')).textContent).toBe('Done: 1 new.');
  const sent = JSON.parse(calls.find(call => call.url === '/app-api/tracking-import/commit')!.init!.body as string);
  expect(sent).toMatchObject({ stage, account, sheet: 'Sheet1', headerRow: 1, columns: { 0: 'SKU', 1: 'STATUS' }, statuses: { 'đã đăng': 'LIVE' }, updateContent: false });
});
