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
  action: { code: 'EDIT', label: 'Sửa', href: '/console/workspace/listings/' + id }, level: { code: 'FIX', label: 'Cần sửa ngay' }, amazonError: false, ...extra,
});

const view = (extra: Partial<ListingIndex> = {}): ListingIndex => ({
  project: 'all', header: { subline: '2 tài khoản bạn phụ trách' }, strip: { text: 'SKU-1 có Demomark trong title', action: { label: 'Sửa ngay', href: '/console/fix' } },
  tab: 'ATTENTION',
  tabs: [{ code: 'ATTENTION', label: 'Cần xử lý', count: 2 }, { code: 'DRAFT', label: 'Đang soạn', count: 4 }, { code: 'ALL', label: 'Tất cả', count: 9 }],
  filters: { q: '', account: '', owner: 'me', issue: 'all', accounts: [{ code: '', label: 'Mọi tài khoản' }], owners: [{ code: 'me', label: 'Tôi phụ trách' }],
    issues: [{ code: 'all', label: 'Mọi vấn đề' }], brand: '', store: '', brands: [{ code: '', label: 'Mọi brand' }], stores: [{ code: '', label: 'Mọi store' }],
    groups: [{ code: '', label: 'Không nhóm' }, { code: 'brand', label: 'Theo brand' }] },
  group: '', groups: [],
  rows: [row('1'), row('2', { issue: { code: 'FEEDBACK', label: 'Có góp ý', severity: 'FEEDBACK' }, moreIssues: 0 })],
  page: { number: 1, size: 50, totalItems: 2, totalPages: 1 },
  bulk: { send: true, assign: false, export: true, copy: true, fix: true, assignees: [], recheck: true },
  links: { create: '/app/listings/new', importFile: '/console/workspace/import', export: '/console/workspace/families/export', sheet: '/app-api/listings/export' },
  empty: { code: 'NONE' },
  ...extra,
});

let fetched: { url: string; init?: RequestInit }[] = [];

function serve(answer: (url: string) => ListingIndex, extra?: (url: string, init?: RequestInit) => Response | undefined) {
  fetched = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    fetched.push({ url, init });
    if (url.startsWith('/app-api/feed-reports/listings/')) return Response.json({ data: [] });
    const special = extra?.(url, init);
    if (special) return special;
    return new Response(JSON.stringify({ data: answer(url), meta: {} }), { status: 200 });
  }));
}

function show(initial = '/listings', designs?: boolean) {
  return render(<QueryClientProvider client={new QueryClient()}>
    <MemoryRouter initialEntries={[initial]}><Listings t={t} csrf="masked" designs={designs} /></MemoryRouter>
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

test('shows the Amazon error badge and sends the report filter', async () => {
  serve(() => view({ rows: [row('1', { amazonError: true })],
    filters: { ...view().filters, issues: [{ code: 'all', label: 'Mọi vấn đề' }, { code: 'AMAZON_ERROR', label: 'Amazon báo lỗi' }] } }));
  show();
  expect(await screen.findByText('app.feed.filter')).toBeTruthy();
  fireEvent.change(screen.getByLabelText('app.listings.filter.issue'), { target: { value: 'AMAZON_ERROR' } });
  await waitFor(() => expect(fetched.some(call => call.url.includes('issue=AMAZON_ERROR'))).toBe(true));
});

test('asks for the designs given to a seller only when there can be any, and does not wait for them', async () => {
  const given = { count: 1, label: 'Thiết kế mới được giao (1)', items: [{ id: 'c1', name: 'Spring mug', level: 'OK', levelLabel: 'Ổn', line: 'Mai giao cho bạn', canUse: true }] };
  serve(() => view(), url => url === '/app-api/design-checks/given' ? Response.json({ data: given }) : undefined);
  show('/listings', true);
  expect(await screen.findByRole('link', { name: 'app.designcheck.create: Spring mug' })).toBeTruthy();
  expect(screen.getByText('SKU-1 có Demomark trong title')).toBeTruthy();
  cleanup();
  serve(() => view());
  show();
  await screen.findByText('SKU-1 có Demomark trong title');
  expect(fetched.some(call => call.url.includes('design-checks'))).toBe(false);
});

test('draws what the server decided: the strip, the tabs with counts, the first issue and the others', async () => {
  serve(() => view());
  const { container } = show();
  expect(await screen.findByText('SKU-1 có Demomark trong title')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Sửa ngay' })).toBeTruthy();
  expect(screen.getByRole('tab', { name: 'Cần xử lý 2' }).getAttribute('aria-selected')).toBe('true');
  expect(screen.getByRole('tab', { name: 'Tất cả 9' })).toBeTruthy();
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
  const tab = screen.getByRole('tab', { name: 'Đang soạn 4' });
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
  expect(screen.getByRole('link', { name: 'app.web.home' })).toBeTruthy();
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

const page = {
  titleColumn: 'item_name', columns: [{ key: 'item_name', label: 'Title', mode: 'chars' }],
  rows: [{ id: '1', version: 4, editable: true, cells: [{ name: 'item_name', value: 'Listing 1', editable: true }] }],
};

test('brand, store and grouping stay in the address; the subtotals are the ones the server counted', async () => {
  const base = view();
  serve(() => view({ group: 'brand', groups: [{ filter: 'acme', label: 'Acme', listings: 5, fix: 2, watch: 1, unchecked: 1 }],
    filters: { ...base.filters, brands: [{ code: '', label: 'Mọi brand' }, { code: 'acme', label: 'Acme' }] } }));
  show('/listings?group=brand');
  const table = await screen.findByRole('table', { name: 'app.listings.group.caption' });
  expect(fetched[0].url).toBe('/app-api/listings?group=brand');
  expect(within(table).getByRole('row', { name: /Acme/ }).textContent).toBe('Acme5211');
  fireEvent.click(within(table).getByRole('button', { name: 'Acme' }));
  await waitFor(() => expect(fetched.some(call => call.url.includes('brand=acme') && call.url.includes('group=brand'))).toBe(true));
});

test('the drawer of a row shows its content and findings, and checks it again', async () => {
  serve(() => view(), url => {
    const json = (data: unknown) => new Response(JSON.stringify({ data, meta: {} }), { status: 200 });
    if (url === '/app-api/listings/1') return json(page);
    if (url.includes('/findings/')) return json({ stale: false, checkedAt: 'x', total: 1, groups: [{ field: 'title', label: 'Title', findings: [{ level: 'Error', message: 'Too long' }] }] });
    if (url.endsWith('/history')) return json({ versions: [{ version: 4, kind: 'Edit', status: 'Draft', by: 'lan', when: 'today' }] });
    if (url.endsWith('/recheck')) return json({ done: 1, rows: 1, lines: [] });
    return undefined;
  });
  show();
  fireEvent.click((await screen.findAllByRole('button', { name: 'app.listings.drawer.open' }))[0]);
  const drawer = await screen.findByRole('dialog');
  expect(await within(drawer).findByText('Error · Too long')).toBeTruthy();
  expect(within(drawer).getByText('lan · today')).toBeTruthy();
  fireEvent.click(within(drawer).getByRole('button', { name: 'app.listings.bulk.recheck' }));
  await waitFor(() => expect(fetched.some(call => call.url.endsWith('/listings/recheck') && String(call.init?.body) === '{"ids":["1"]}')).toBe(true));
});

test('a title is saved through the edit of the listing, and the row says it is not checked until the audit answers', async () => {
  let saved = false;
  serve(() => saved ? view({ rows: [row('1', { title: 'New title', level: { code: 'UNCHECKED', label: 'Chưa kiểm' } })] }) : view(), url => {
    const json = (data: unknown) => new Response(JSON.stringify({ data, meta: {} }), { status: 200 });
    if (url === '/app-api/listings/1') return json(page);
    if (url.endsWith('/1/save')) { saved = true; return json({ outcome: 'SAVED', notice: '' }); }
    return undefined;
  });
  show();
  fireEvent.click((await screen.findAllByRole('button', { name: 'app.listings.title.edit' }))[0]);
  const input = await screen.findByRole('textbox', { name: 'app.listings.title.label' });
  await waitFor(() => expect((input as HTMLInputElement).value).toBe('Listing 1'));
  fireEvent.change(input, { target: { value: 'New title' } });
  fireEvent.submit(input.closest('form')!);
  expect(await screen.findByText('Chưa kiểm')).toBeTruthy();
  const call = fetched.find(item => item.url.endsWith('/1/save'))!;
  expect(JSON.parse(String(call.init?.body))).toEqual({ rows: [{ id: '1', version: 4, values: { item_name: 'New title' } }] });
});

test('taking listings off Amazon asks first with the count and the account, then saves the file', async () => {
  const question = { title: 'Gỡ 4 SKU khỏi Amazon, tài khoản Demo shop?', detail: 'File ghi “Delete” cho từng SKU.', skus: 4 };
  serve(() => view(), url => {
    if (url === '/app-api/listings/remove/preview') return Response.json({ data: question, meta: {} });
    if (url === '/app-api/listings/remove/file') return new Response('file', { headers: { 'Content-Disposition': 'attachment; filename="demo-remove.txt"' } });
    return undefined;
  });
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
  URL.createObjectURL = vi.fn(() => 'blob:demo');
  URL.revokeObjectURL = vi.fn();
  show();
  await screen.findByText('Listing 1');
  const written = () => fetched.filter(call => call.url === '/app-api/listings/remove/file');

  fireEvent.click(screen.getAllByRole('checkbox')[1]);
  fireEvent.click(screen.getByRole('button', { name: 'app.listings.bulk.remove' }));
  const dialog = await screen.findByRole('dialog', { name: question.title });
  expect(written()).toHaveLength(0);

  fireEvent.click(within(dialog).getByRole('button', { name: 'app.listings.cancel' }));
  expect(written()).toHaveLength(0);

  fireEvent.click(screen.getByRole('button', { name: 'app.listings.bulk.remove' }));
  fireEvent.click(within(await screen.findByRole('dialog', { name: question.title })).getByRole('button', { name: 'app.listings.remove.run' }));
  await waitFor(() => expect(click).toHaveBeenCalled());
  expect(JSON.parse(String(written()[0].init?.body))).toEqual({ ids: ['1'], confirm: 4 });
});
