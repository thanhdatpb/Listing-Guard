import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { TrademarkData, TrademarkMark } from '../../api/client';
import Trademark from '.';

const t = (key: string) => key;

const row = (id: string, live: boolean): TrademarkMark['list'][number] => ({
  alertId: `00000000-0000-4000-8000-0000000000${id}`, listingId: `00000000-0000-4000-8000-0000000001${id}`, sku: 'SKU-' + id, title: 'Listing ' + id,
  place: 'Tiêu đề', image: false, status: { code: live ? 'LIVE' : 'DRAFT', label: live ? 'Đang bán' : 'Đang soạn' }, live, hint: 'Bỏ hoặc đổi "Demomark" trong Tiêu đề',
  owner: 'seller@example.test', ownerId: `00000000-0000-4000-8000-0000000002${id}`, rootId: `00000000-0000-4000-8000-0000000003${id}`,
  href: '/console/workspace/families/' + id, asked: false, canReport: true, closedNote: null,
});

const mark = (id: string, label: string, live: boolean, extra: Partial<TrademarkMark> = {}): TrademarkMark => ({
  id, projectId: '00000000-0000-4000-8000-00000000a000', projectName: 'ALPHA', label, kind: 'GRANTED', title: `${label} · vừa được cấp, ảnh hưởng 1 dòng của 1 listing`,
  detail: 'Nhóm 25 · Cấp ngày 01/12/2026', usptoUrl: 'https://tsdr.uspto.gov/#caseNumber=99000001', rows: 1, listings: 1, live, list: [row(id, live)], moreRows: 0,
  fix: { label: 'Xem trước và sửa 1 dòng', href: '/app/listings/bulk-fix?kind=MARK', impact: '/app/listings/bulk-fix/impact?kind=MARK', rows: 1 },
  alertIds: [`00000000-0000-4000-8000-0000000000${id}`], canReport: true, assignees: [{ code: 'a1', label: 'seller@example.test' }], ...extra,
} as TrademarkMark);

const view = (extra: Partial<TrademarkData> = {}): TrademarkData => ({
  project: 'all', tab: 'NOW', header: { subline: 'Chỉ báo nhãn đã được cấp · dữ liệu tới 05/12/2026 · 3 listing đang bán được kiểm lại mỗi tuần', dataDate: '05/12/2026',
    liveListings: 3, emailDigest: true },
  catalogReady: true,
  tabs: [{ code: 'NOW', label: 'Cần sửa ngay', count: 2 }, { code: 'WATCH', label: 'Nên xem', count: 1 }, { code: 'HANDLED', label: 'Đã xử lý', count: 0 },
    { code: 'REPORTED', label: 'Báo nhầm', count: 0 }],
  marks: [mark('11', 'DEMOMARK', true), mark('12', 'OTHERMARK', false)], moreMarks: 0,
  can: { lead: true, toggleEmail: true },
  links: { sheet: '/app-api/trademark/export', assign: '/app-api/listings/assign', report: '/app-api/trademark/report', email: '/app-api/trademark/email' },
  ...extra,
} as TrademarkData);

let fetched: { url: string; init?: RequestInit }[] = [];

function serve(answer: () => TrademarkData, extra?: (url: string, init?: RequestInit) => Response | undefined) {
  fetched = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    fetched.push({ url, init });
    return extra?.(url, init) ?? new Response(JSON.stringify({ data: answer(), meta: {} }), { status: 200 });
  }));
}

function show(initial = '/trademark') {
  return render(<QueryClientProvider client={new QueryClient()}>
    <MemoryRouter initialEntries={[initial]}><Trademark t={t} csrf="masked" /></MemoryRouter>
  </QueryClientProvider>);
}

beforeEach(() => {
  vi.stubGlobal('CSS', { escape: (value: string) => value });
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('draws the groups the server made, in its order, with one primary button on the screen', async () => {
  serve(() => view());
  const { container } = show();
  const titles = await screen.findAllByRole('heading', { level: 2 });
  expect(titles.map(title => title.textContent?.split(' · ')[0])).toEqual(['DEMOMARK', 'OTHERMARK']);
  expect(screen.getByRole('tab', { name: 'Cần sửa ngay 2' }).getAttribute('aria-selected')).toBe('true');
  expect(screen.getByText('Đang bán')).toBeTruthy();
  expect(container.querySelectorAll('[data-primary]').length).toBe(1);
  expect(screen.getAllByRole('link', { name: 'Xem trước và sửa 1 dòng' })[0].getAttribute('data-primary')).toBe('true');
  expect((await axe(container, { rules: { 'color-contrast': { enabled: false } } })).violations).toEqual([]);
});

test('asks the USPTO again about the filing of a mark that has one, and offers nothing for the others', async () => {
  let pending = false;
  serve(() => view({ marks: [mark('11', 'DEMOMARK', true, { uspto: { serial: '90000001', status: 'Not checked again', detail: null, note: null, pending, owner: null, goods: null } }), mark('12', 'OTHERMARK', false)] }),
    (_url, init) => {
      if (init?.method !== 'POST') return undefined;
      pending = true;
      return new Response(JSON.stringify({ data: { outcome: 'QUEUED', notice: 'Requested' }, meta: {} }), { status: 200 });
    });
  const { container } = show();
  expect(await screen.findByText('Not checked again')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'app.uspto.check' }));
  expect(await screen.findByText('Requested')).toBeTruthy();
  const sent = fetched.find(call => call.init?.method === 'POST');
  expect(sent?.url).toBe('/app-api/trademark/uspto-check');
  expect(JSON.parse(String(sent?.init?.body))).toEqual({ serial: '90000001' });
  expect(new Headers(sent?.init?.headers).get('X-XSRF-TOKEN')).toBe('masked');
  // still the one primary button of the screen, and the mark stays in its group
  expect(container.querySelectorAll('[data-primary]').length).toBe(1);
  expect(screen.getByRole('tab', { name: 'Cần sửa ngay 2' }).getAttribute('aria-selected')).toBe('true');
  expect((await axe(container, { rules: { 'color-contrast': { enabled: false } } })).violations).toEqual([]);
});

test('a lead sees the owner column and the way to give the rows to somebody; a seller sees neither', async () => {
  serve(() => view());
  show();
  await screen.findAllByRole('heading', { level: 2 });
  expect(screen.getAllByText('app.trademark.col.owner').length).toBe(2);
  expect(screen.getAllByRole('button', { name: 'app.trademark.assign' }).length).toBe(2);
  cleanup();
  serve(() => view({ can: { lead: false, toggleEmail: true }, marks: [mark('11', 'DEMOMARK', true, { assignees: [] })] }));
  show();
  await screen.findAllByRole('heading', { level: 2 });
  expect(screen.queryByText('app.trademark.col.owner')).toBeNull();
  expect(screen.queryByRole('button', { name: 'app.trademark.assign' })).toBeNull();
});

test('"Báo nhầm" sends the alerts of the mark with a reason and the token, and says how many were taken', async () => {
  serve(() => view(), (_url, init) => init?.method === 'POST'
    ? new Response(JSON.stringify({ data: { asked: 1, refused: 0 }, meta: {} }), { status: 200 }) : undefined);
  show();
  await screen.findAllByRole('heading', { level: 2 });
  fireEvent.click(screen.getAllByRole('button', { name: 'app.trademark.report' })[0]);
  fireEvent.change(screen.getByLabelText('app.trademark.report.reason'), { target: { value: 'Từ chung, không phải nhãn' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.trademark.report.send' }));
  await waitFor(() => expect(fetched.some(call => call.init?.method === 'POST')).toBe(true));
  const call = fetched.find(item => item.init?.method === 'POST')!;
  expect(call.url).toBe('/app-api/trademark/report');
  expect(JSON.parse(String(call.init?.body))).toEqual({ ids: ['00000000-0000-4000-8000-000000000011'], reason: 'Từ chung, không phải nhãn' });
  expect(new Headers(call.init?.headers).get('X-XSRF-TOKEN')).toBe('masked');
});

test('without a catalog it says there is no data, offers the admin the way to see why, and never says safe', async () => {
  serve(() => view({ marks: [], catalogReady: false, tabs: [{ code: 'NOW', label: 'Cần sửa ngay', count: 0 }],
    empty: { code: 'NO_CATALOG', title: 'Chưa có dữ liệu trademark', detail: 'Chưa có catalog.', action: { code: '/app/admin/trademark-data', label: 'Xem tình trạng dữ liệu' } } }));
  const { container } = show();
  expect(await screen.findByText('Chưa có dữ liệu trademark')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Xem tình trạng dữ liệu' }).getAttribute('href')).toMatch(/\/admin\/trademark-data$/);
  expect(container.textContent?.toLowerCase()).not.toMatch(/an toàn|safe/);
});

test('a reader with no right to the page gets a sentence and the way back, not an empty list', async () => {
  serve(() => view(), () => new Response(JSON.stringify({ code: 'forbidden' }), { status: 403 }));
  show();
  expect(await screen.findByText('app.trademark.forbidden')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'app.web.home' })).toBeTruthy();
});

test('the tab goes to the server in the address; nothing is filtered here', async () => {
  serve(() => view());
  show('/trademark?project=p1');
  await screen.findAllByRole('heading', { level: 2 });
  expect(fetched[0].url).toBe('/app-api/trademark?project=p1&tab=');
  fireEvent.click(screen.getByRole('tab', { name: 'Nên xem 1' }));
  await waitFor(() => expect(fetched.some(call => call.url.includes('tab=WATCH'))).toBe(true));
});
