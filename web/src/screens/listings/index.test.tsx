import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { ListingIndex } from '../../api/client';
import Listings from '.';

const t = (key: string) => key;

const row = (id: string, extra: Partial<ListingIndex['rows'][number]> = {}): ListingIndex['rows'][number] => ({
  id, sku: 'SKU-' + id, title: 'Listing ' + id, variants: 3, account: { id: 'a1', name: 'Demo shop', marketplace: 'AMAZON' },
  issue: { code: 'TRADEMARK', label: 'Cần sửa ngay: Demomark', severity: 'NOW' }, moreIssues: 2,
  status: { code: 'DRAFT', label: 'Đang soạn' }, updatedAt: '2026-12-05T10:00:00Z', updatedLabel: '05/12 10:00',
  action: { code: 'EDIT', label: 'Sửa', href: '/console/workspace/listings/' + id }, ...extra,
});

const view = (extra: Partial<ListingIndex> = {}): ListingIndex => ({
  project: 'all', header: { subline: '2 tài khoản bạn phụ trách' }, strip: { text: 'SKU-1 có Demomark trong title', action: { label: 'Sửa ngay', href: '/console/fix' } },
  tab: 'ATTENTION',
  tabs: [{ code: 'ATTENTION', label: 'Cần xử lý', count: 2 }, { code: 'DRAFT', label: 'Đang soạn', count: 4 }, { code: 'ALL', label: 'Tất cả', count: 9 }],
  filters: { q: '', account: '', owner: 'me', issue: 'all', accounts: [{ code: '', label: 'Mọi tài khoản' }], owners: [{ code: 'me', label: 'Tôi phụ trách' }],
    issues: [{ code: 'all', label: 'Mọi vấn đề' }] },
  rows: [row('1'), row('2', { issue: { code: 'FEEDBACK', label: 'Có góp ý', severity: 'FEEDBACK' }, moreIssues: 0 })],
  page: { number: 1, size: 50, totalItems: 2, totalPages: 1 },
  bulk: { send: true, assign: false, export: true, copy: true, fix: true, assignees: [] },
  links: { create: '/app/listings/new', importFile: '/console/workspace/import', export: '/console/workspace/families/export', sheet: '/app-api/listings/export' },
  empty: { code: 'NONE' },
  ...extra,
});

let fetched: { url: string; init?: RequestInit }[] = [];

function serve(answer: (url: string) => ListingIndex, extra?: (url: string, init?: RequestInit) => Response | undefined) {
  fetched = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    fetched.push({ url, init });
    const special = extra?.(url, init);
    if (special) return special;
    return new Response(JSON.stringify({ data: answer(url), meta: {} }), { status: 200 });
  }));
}

function show(initial = '/listings') {
  return render(<QueryClientProvider client={new QueryClient()}>
    <MemoryRouter initialEntries={[initial]}><Listings t={t} csrf="masked" /></MemoryRouter>
  </QueryClientProvider>);
}

beforeEach(() => {
  vi.stubGlobal('CSS', { escape: (value: string) => value });
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('draws what the server decided: the strip, the tabs with counts, the first issue and the others', async () => {
  serve(() => view());
  const { container } = show();
  expect(await screen.findByText('SKU-1 có Demomark trong title')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Sửa ngay' })).toBeTruthy();
  expect(screen.getByRole('tab', { name: 'Cần xử lý (2)' }).getAttribute('aria-selected')).toBe('true');
  expect(screen.getByRole('tab', { name: 'Tất cả (9)' })).toBeTruthy();
  expect(screen.getByText('Cần sửa ngay: Demomark')).toBeTruthy();
  expect(screen.getByText('app.listings.more')).toBeTruthy();
  expect(screen.getAllByText('app.ui.draft').length).toBeGreaterThan(0);
  // exactly one primary button: "Tạo listing"
  expect(container.querySelectorAll('[data-primary]').length).toBe(1);
  expect((await axe(container, { rules: { 'color-contrast': { enabled: false } } })).violations).toEqual([]);
});

test('one request carries the address: a tab and a filter go to the server, none are computed here', async () => {
  serve(() => view());
  show('/listings?project=p1&owner=all');
  await screen.findByText('SKU-1 có Demomark trong title');
  expect(fetched[0].url).toBe('/app-api/listings?project=p1&owner=all');
  const tab = screen.getByRole('tab', { name: 'Đang soạn (4)' });
  tab.focus();
  fireEvent.click(tab);
  await waitFor(() => expect(fetched.some(call => call.url.includes('tab=DRAFT'))).toBe(true));
});

test('sending for review posts the chosen sets with the token and tells which were held back', async () => {
  serve(() => view(), (url, init) => init?.method === 'POST'
    ? new Response(JSON.stringify({ data: { done: 1, rows: 4, lines: [{ id: '2', sku: 'SKU-2', text: 'Còn việc' }] }, meta: {} }), { status: 200 }) : undefined);
  show();
  await screen.findByText('SKU-1 có Demomark trong title');
  fireEvent.click(screen.getByRole('checkbox', { name: 'app.listings.col.select Listing 1' }));
  fireEvent.click(screen.getByRole('checkbox', { name: 'app.listings.col.select Listing 2' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.listings.bulk.send' }));
  // nothing is sent before the question is answered
  expect(fetched.some(call => call.init?.method === 'POST')).toBe(false);
  fireEvent.click(within(screen.getByRole('dialog', { hidden: true })).getByRole('button', { name: 'app.listings.bulk.send', hidden: true }));
  await waitFor(() => expect(fetched.some(call => call.init?.method === 'POST')).toBe(true));
  const post = fetched.find(call => call.init?.method === 'POST')!;
  expect(post.url).toBe('/app-api/listings/send');
  expect((post.init!.headers as Headers).get('X-XSRF-TOKEN')).toBe('masked');
  expect(JSON.parse(String(post.init!.body))).toEqual({ ids: ['1', '2'] });
  expect(await screen.findByText('SKU-2: Còn việc')).toBeTruthy();
});

test('a person who may not assign has no assign button', async () => {
  serve(() => view());
  show();
  await screen.findByText('SKU-1 có Demomark trong title');
  fireEvent.click(screen.getByRole('checkbox', { name: 'app.listings.col.select Listing 1' }));
  expect(await screen.findByRole('button', { name: 'app.listings.bulk.send' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'app.listings.bulk.assign' })).toBeNull();
});

test('"Chép để dán vào Sheet" copies the text the server made for the filtered rows', async () => {
  const text = 'SKU\tName\nSKU-1\tListing 1\n';
  const write = vi.fn().mockResolvedValue(undefined);
  vi.stubGlobal('navigator', { clipboard: { writeText: write } });
  serve(() => view(), url => url.startsWith('/app-api/listings/export') ? new Response(text, { status: 200 }) : undefined);
  show();
  await screen.findByText('SKU-1 có Demomark trong title');
  fireEvent.click(screen.getByRole('button', { name: 'app.listings.bulk.copy' }));
  await waitFor(() => expect(write).toHaveBeenCalledWith(text));
  const call = fetched.find(entry => entry.url.startsWith('/app-api/listings/export'))!;
  expect(call.url).toContain('format=tsv');
  expect(call.url).toContain('tab=ATTENTION');
  expect(call.url).toContain('owner=me');
});

test('the first time, there is an invitation to import and no other primary button', async () => {
  serve(() => view({ rows: [], strip: undefined as never, empty: { code: 'FIRST_TIME' }, tabs: [{ code: 'ALL', label: 'Tất cả', count: 0 }], tab: 'ALL' }));
  const { container } = show();
  expect(await screen.findByText('app.listings.empty.first')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'app.listings.import' }).getAttribute('href')).toBe('/console/workspace/import');
  expect(screen.getByRole('link', { name: 'app.listings.empty.first.create' }).getAttribute('href')).toBe('/listings/new');
  expect(container.querySelectorAll('[data-primary]').length).toBe(1);
});

test('no permission is a sentence and a way back, not an empty list', async () => {
  serve(() => view(), () => new Response(null, { status: 404 }));
  show();
  expect(await screen.findByText('app.listings.forbidden')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'app.web.back' }).getAttribute('href')).toBe('/console');
});

test('a failed load says what happened and offers to try again', async () => {
  serve(() => view(), () => new Response(null, { status: 500 }));
  show();
  expect(await screen.findByText('app.web.failed')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'app.web.retry' })).toBeTruthy();
});

test('cloning the chosen sets goes to the clone page with their ids', async () => {
  serve(() => view());
  function Where() {
    const location = useLocation();
    return <output data-testid="where">{location.pathname + location.search}</output>;
  }
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/listings']}><Listings t={t} csrf="masked" /><Where /></MemoryRouter></QueryClientProvider>);
  await screen.findByText('SKU-1 có Demomark trong title');
  fireEvent.click(screen.getByRole('checkbox', { name: 'app.listings.col.select Listing 1' }));
  fireEvent.click(screen.getByRole('checkbox', { name: 'app.listings.col.select Listing 2' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.listings.bulk.clone' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toMatch(/^\/listings\/clone\?family=1&ids=[^,]+,[^,]+$/));
});
