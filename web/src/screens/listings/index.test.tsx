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
  empty: { code: 'NONE' }, view: 'listing', views: [{ code: 'listing', label: 'Theo listing' }, { code: 'cause', label: 'Theo nguyên nhân' }], causes: [],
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

test('a listing with nothing left to do is sent from its row, after the same question', async () => {
  const clean = row('3', { issue: undefined, moreIssues: 0, level: { code: 'OK', label: 'Ổn' }, action: { code: 'SEND', label: 'Gửi duyệt', href: '/app/listings/3' } });
  serve(() => view({ rows: [clean] }), (url, init) => init?.method === 'POST'
    ? new Response(JSON.stringify({ data: { done: 1, rows: 1, lines: [] }, meta: {} }), { status: 200 }) : undefined);
  show();
  fireEvent.click(await screen.findByRole('button', { name: 'Gửi duyệt Listing 3' }));
  expect(fetched.some(call => call.init?.method === 'POST')).toBe(false);
  fireEvent.click(within(screen.getByRole('dialog', { hidden: true })).getByRole('button', { name: 'app.listings.bulk.send', hidden: true }));
  await waitFor(() => expect(fetched.some(call => call.init?.method === 'POST')).toBe(true));
  const post = fetched.find(call => call.init?.method === 'POST')!;
  expect(post.url).toBe('/app-api/listings/send');
  expect(JSON.parse(String(post.init!.body))).toEqual({ ids: ['3'] });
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

const byCause = (extra: Partial<ListingIndex> = {}) => view({
  view: 'cause', rows: [], group: 'brand', groups: [{ label: 'Demo', filter: 'demo', listings: 9, fix: 2, watch: 1, unchecked: 0 }],
  causes: [{ id: 'g1', level: { code: 'FIX', label: 'Cần sửa ngay' }, title: '“Demomark”', source: 'USPTO · data 01/12/2026', project: 'Alpha', listings: 1200, count: '3600 rows', statuses: '2 drafts',
    action: { code: 'BULK', label: 'Sửa hàng loạt', href: '/app/listings/bulk-fix?project=p1&kind=MARK&key=demomark' }, covers: 'Opens all 1300' },
  { id: 'g2', level: { code: 'WATCH', label: 'Nên xem' }, title: 'Title length (Amazon)', source: '', project: '', listings: 1, count: '', statuses: 'one draft',
    action: { code: 'IMPACT', label: 'Xem listing có lỗi này', href: '/app/listings/bulk-fix/impact?project=p1&kind=RULE&key=x' }, covers: null }], ...extra });

test('the same listings by cause: the way to look is of the address, the filters and the tab stay', async () => {
  sessionStorage.setItem('lg.list.ids', JSON.stringify(['a', 'b']));
  serve(url => url.includes('view=cause') ? byCause() : view());
  const { container } = show('/listings?tab=ALL&q=mug&group=brand&page=3');
  const ways = within(await screen.findByRole('group', { name: 'app.listings.by' }));
  expect(ways.getByRole('button', { name: 'Theo listing' }).getAttribute('aria-pressed')).toBe('true');
  expect(screen.getByRole('columnheader', { name: 'app.listings.col.issue' })).toBeTruthy();
  expect(screen.getByRole('columnheader', { name: 'app.listings.col.next' })).toBeTruthy();
  sessionStorage.setItem('lg.list.ids', JSON.stringify(['a', 'b']));
  fireEvent.click(ways.getByRole('button', { name: 'Theo nguyên nhân' }));
  const table = within(await screen.findByRole('table', { name: 'app.listings.by.cause' }));
  // the page is of the other list, so it begins again
  expect(fetched.at(-1)?.url).toBe('/app-api/listings?tab=ALL&q=mug&group=brand&view=cause');
  expect(ways.getByRole('button', { name: 'Theo nguyên nhân' }).getAttribute('aria-pressed')).toBe('true');
  expect(table.getAllByRole('row')).toHaveLength(3);
  expect(table.getByRole('rowheader', { name: '“Demomark” USPTO · data 01/12/2026 · Alpha' })).toBeTruthy();
  // the one step that deals with all of them, inside the app
  expect(table.getByRole('link', { name: 'Sửa hàng loạt: “Demomark”' }).getAttribute('href')).toBe('/listings/bulk-fix?project=p1&kind=MARK&key=demomark');
  expect(table.getByText('Opens all 1300')).toBeTruthy();
  expect(screen.getByText('app.listings.by.note')).toBeTruthy();
  // what belongs to the listings is not here: no grouping, no sheet to copy, and the listings a person walks with J and K stay those they left
  expect(screen.queryByLabelText('app.listings.group')).toBeNull();
  expect(screen.queryByText('app.listings.group.caption')).toBeNull();
  expect(screen.queryByRole('button', { name: 'app.listings.bulk.copy' })).toBeNull();
  expect(sessionStorage.getItem('lg.list.ids')).toBe('["a","b"]');
  expect((await axe(container, { rules: { 'color-contrast': { enabled: false } } })).violations).toEqual([]);
  fireEvent.click(ways.getByRole('button', { name: 'Theo listing' }));
  await screen.findByRole('checkbox', { name: 'app.listings.col.select Listing 1' });
  expect(fetched.at(-1)?.url).toBe('/app-api/listings?tab=ALL&q=mug&group=brand');
  sessionStorage.clear();
});

test('no cause is not "nothing is wrong": it says what is not in the list, and takes the filters off', async () => {
  serve(url => byCause({ causes: [], empty: { code: url.includes('q=mug') ? 'FILTERED' : 'TAB' }, page: { number: 1, size: 50, totalItems: 0, totalPages: 0 } }));
  show('/listings?view=cause&q=mug');
  expect(await screen.findByText('app.listings.by.empty')).toBeTruthy();
  expect(screen.getByText('app.listings.by.note')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'app.listings.filter.clear' }));
  await waitFor(() => expect(screen.queryByRole('button', { name: 'app.listings.filter.clear' })).toBeNull());
  expect(fetched.at(-1)?.url).toContain('view=cause');
  expect(screen.getByText('app.listings.by.empty')).toBeTruthy();
  cleanup();
  // without a queue there is one way to look, and no switch
  serve(() => view({ views: [] }));
  show();
  await screen.findByText('SKU-1 có Demomark trong title');
  expect(screen.queryByRole('group', { name: 'app.listings.by' })).toBeNull();
});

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
