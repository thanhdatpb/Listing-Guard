import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import DesignCheckScreen from './index';
import DesignCheckResult from './page';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });

function Where() {
  return <output data-testid="where">{useLocation().pathname}</output>;
}

function show(element: ReactElement, path: string, answer: (path: string, init?: RequestInit) => Response) {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <Routes>
      <Route path="/design-check" element={element} />
      <Route path="/design-check/:id" element={element} />
    </Routes><Where /></MemoryRouter></QueryClientProvider>) };
}

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const list = (extra: object = {}) => ({
  projects: [{ id: 'p1', name: 'Alpha', enabled: true, everyone: false }], canUpload: true, maxMegabytes: 10, maxMegapixels: 25, nameMax: 120, textMax: 2000,
  readingOn: true, pending: false, objectsOn: false,
  items: [{ id: 'c1', name: 'Spring mug', project: 'Alpha', marketplace: 'ETSY', level: 'WATCH', levelLabel: 'Nên xem', readFull: false,
    readLabel: 'Chưa đọc', createdAt: '22/12/2026 10:00', uploader: null }],
  ...extra,
});

const group = (level: string, label: string, findings: object[] = []) => ({ level, label, findings });
const page = (extra: object = {}) => ({
  id: 'c1', name: 'Spring mug', projectId: 'p1', project: 'Alpha', marketplace: 'ETSY', level: 'WATCH', levelLabel: 'Nên xem', complete: false,
  notes: ['Chưa đọc hết chữ trên ảnh'], readStatus: 'UNREAD', readLabel: 'Chưa đọc', readFull: false, lines: [], typedText: null,
  groups: [group('FIX', 'Cần sửa ngay'), group('WATCH', 'Nên xem', [{ levelLabel: 'Cảnh báo', message: 'Chưa đọc hết chữ trên ảnh', where: 'Chữ trên ảnh',
    source: 'Chữ trên ảnh', mark: null, suggestion: null }]), group('OK', 'Ổn')],
  width: 60, height: 40, kilobytes: 1, createdAt: '22/12/2026 10:00', checkedAt: '22/12/2026 10:00', uploader: null, pending: false, objects: null,
  canRecheck: true, canReadAgain: false, canAttach: false, ...extra,
});

it('lists the checks, always says what is not checked and sends a design', async () => {
  const { fetcher, container } = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', (path, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'ok', id: 'c2', listingId: null }) : json(list()));
  expect(await screen.findByRole('link', { name: 'Spring mug' })).toBeDefined();
  expect(screen.getByRole('heading', { level: 1, name: 'app.designcheck.title' })).toBeDefined();
  expect(screen.getByRole('note').textContent).toBe('app.designcheck.caveat');
  expect(screen.getByRole('link', { name: 'Spring mug' }).getAttribute('href')).toBe('/design-check/c1');
  // a designer sees only their own checks: no column of who sent them
  expect(screen.queryByText('app.designcheck.col.uploader')).toBeNull();
  expect((await axe(container)).violations).toEqual([]);

  fireEvent.submit(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }).closest('form')!);
  expect(await screen.findByRole('alert')).toBeDefined();
  expect(fetcher.mock.calls.some(call => (call[1] as RequestInit | undefined)?.method === 'POST')).toBe(false);

  const picture = new File([new Uint8Array([137, 80, 78, 71])], 'a.png', { type: 'image/png' });
  fireEvent.change(screen.getByLabelText(/app.designcheck.upload.file/), { target: { files: [picture] } });
  fireEvent.change(screen.getByLabelText('app.designcheck.upload.name'), { target: { value: 'Autumn mug' } });
  fireEvent.submit(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }).closest('form')!);
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/design-check/c2'));
  const sent = fetcher.mock.calls.find(call => (call[1] as RequestInit | undefined)?.method === 'POST');
  const body = (sent?.[1] as RequestInit).body as FormData;
  expect(body.get('project')).toBe('p1');
  expect(body.get('name')).toBe('Autumn mug');
  expect(new Headers((sent?.[1] as RequestInit).headers).get('X-XSRF-TOKEN')).toBe('token');
});

it('says when no project is open to send to and shows who sent what to whoever sees every check', async () => {
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', () => json(list({ canUpload: false, projects: [],
    items: [{ ...list().items[0], uploader: 'designer@example.test' }] })));
  expect(await screen.findByText('app.designcheck.upload.none')).toBeDefined();
  expect(screen.getByText('designer@example.test')).toBeDefined();
  expect(screen.queryByRole('button', { name: 'app.designcheck.upload.submit' })).toBeNull();
});

it('shows a picture not read in full as not OK, with the caveat and the three levels', async () => {
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page()));
  expect(await screen.findByRole('heading', { level: 1, name: 'Spring mug' })).toBeDefined();
  expect(screen.getByRole('note').textContent).toBe('app.designcheck.caveat');
  expect(screen.getAllByText('Chưa đọc hết chữ trên ảnh').length).toBeGreaterThan(0);
  expect(screen.getAllByText('Cần sửa ngay').length).toBe(1);
  expect(screen.getAllByText('Ổn').length).toBe(1);
  expect(screen.getByRole('img').getAttribute('src')).toBe('/app-api/design-checks/c1/file');
  expect(screen.queryByText('app.designcheck.attach.heading')).toBeNull();
  expect((await axe(container)).violations).toEqual([]);
});

it('finds a listing by its SKU and attaches the design to it', async () => {
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', path => {
    if (path.endsWith('/attach')) return json({ outcome: 'DONE', notice: 'attached', id: 'c1', listingId: 'l1' });
    if (path.includes('/listings?')) return json({ items: [{ listingId: 'l1', sku: 'DC-2', account: 'Alpha Shop', marketplace: 'ETSY' }] });
    return json(page({ canAttach: true, level: 'OK', levelLabel: 'Ổn', complete: true, notes: [], readFull: true, readStatus: 'DONE', readLabel: 'Đã đọc',
      lines: [{ text: 'HAPPY DAYS', unsure: false }], groups: [group('FIX', 'Cần sửa ngay'), group('WATCH', 'Nên xem'), group('OK', 'Ổn')] }));
  });
  expect(await screen.findByText('HAPPY DAYS')).toBeDefined();
  fireEvent.change(screen.getByLabelText('app.designcheck.attach.sku'), { target: { value: 'DC-2' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.attach.find' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.designcheck.attach.submit' }));
  expect((await screen.findByRole('link', { name: 'app.designcheck.attach.open' })).getAttribute('href')).toBe('/listings/l1');
  const attach = fetcher.mock.calls.find(call => String(call[0]).endsWith('/attach'));
  expect(JSON.parse(String((attach?.[1] as RequestInit).body))).toEqual({ listingId: 'l1' });
});

it('says a check the person does not see is not there', async () => {
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c9', () => new Response('{}', { status: 404, headers: { 'Content-Type': 'application/json' } }));
  expect(await screen.findByText('app.designcheck.missing')).toBeDefined();
});

it('asks the USPTO again about the filing of a finding, and offers it for no other finding', async () => {
  let filing: object = { serial: '90000001', status: 'Not checked again', pending: false };
  const mark = { levelLabel: 'Cao', message: 'Trùng nhãn', where: 'Chữ in', source: 'Danh mục', mark: 'Brintal Cove', suggestion: null };
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) => {
    if (init?.method === 'POST') {
      filing = { ...filing, note: 'Being checked', pending: true };
      return json({ outcome: 'QUEUED', notice: 'Requested' });
    }
    return json(page({ groups: [group('FIX', 'Cần sửa ngay', [{ ...mark, uspto: filing }]), group('WATCH', 'Nên xem', [{ ...mark, mark: 'Own word' }]), group('OK', 'Ổn')] }));
  });
  expect(await screen.findByText('Not checked again')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.uspto.check' }));
  expect(await screen.findByText('Requested')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => (call[1] as RequestInit | undefined)?.method === 'POST');
  expect(String(sent?.[0])).toBe('/app-api/design-checks/c1/uspto-check');
  expect(JSON.parse(String((sent?.[1] as RequestInit).body))).toEqual({ serial: '90000001' });
  // the finding stays in the group of its level
  expect(screen.getAllByText('Cần sửa ngay').length).toBe(1);
  expect((await axe(container)).violations).toEqual([]);
});

const seen = (extra: object = {}) => ({
  status: 'DONE', level: 'WATCH', levelLabel: 'Nên xem', note: 'guess only', pending: false, canLookAgain: false,
  objects: [{ code: 'smartphone', name: 'điện thoại', headline: 'Có thể có điện thoại trong hình', level: 'WATCH', levelLabel: 'Nên xem', canAnswer: true,
    answered: false, answeredBy: null, answeredAt: null, fix: 'draw another',
    questions: [{ code: 'apple_logo', text: 'Apple logo?', answer: null }, { code: 'notch_island', text: 'Notch?', answer: null }] }],
  ...extra,
});

it('asks a person about an object seen in the picture and sends every answer at once', async () => {
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null }) : json(page({ objects: seen() })));
  expect(await screen.findByText('Có thể có điện thoại trong hình')).toBeDefined();
  expect(screen.getByRole('note').textContent).toBe('app.designcheck.caveat.objects');
  const save = screen.getByRole('button', { name: 'app.objects.save' }) as HTMLButtonElement;
  const no = screen.getAllByRole('radio', { name: 'app.objects.no' });
  fireEvent.click(no[0]);
  expect(save.disabled).toBe(true);
  fireEvent.click(no[1]);
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(save);
  expect(await screen.findByText('saved')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => String(call[0]).endsWith('/design-checks/c1/objects/smartphone'));
  expect(JSON.parse(String((sent?.[1] as RequestInit).body))).toEqual({ answers: { apple_logo: false, notch_island: false } });
});

it('says a picture was not looked at and offers to look again', async () => {
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'again', id: 'c1', listingId: null })
      : json(page({ objects: seen({ status: 'FAILED', note: 'Chưa kiểm được hình', canLookAgain: true, objects: [] }) })));
  expect(await screen.findByText('Chưa kiểm được hình')).toBeDefined();
  expect(screen.queryByRole('radio')).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'app.objects.again' }));
  expect(await screen.findByText('again')).toBeDefined();
  expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/design-checks/c1/look'))).toBe(true);
});

it('links a logo it may look like to its page and says when no logo is compared', async () => {
  const logo = { ...seen().objects[0], code: 'logo-90000001', headline: 'Có thể giống logo Nêm', link: 'https://tsdr.uspto.gov/#caseNumber=90000001',
    questions: [{ code: 'same_logo', text: 'Same logo?', answer: null }] };
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () =>
    json(page({ objects: seen({ logoNote: 'compared with 2 logos', objects: [logo] }) })));
  expect(await screen.findByText('Có thể giống logo Nêm')).toBeDefined();
  expect(screen.getByRole('link', { name: 'app.objects.logo.link' }).getAttribute('href')).toBe('https://tsdr.uspto.gov/#caseNumber=90000001');
  expect(screen.getByText('compared with 2 logos')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
});

it('says that the design is like one that was taken down, and a lead records a takedown', async () => {
  const takedowns = { canRecord: true, marketplace: 'ETSY', today: '2026-12-22', noteMax: 300, reasons: [{ code: 'COPYRIGHT', label: 'Copyright' }], entries: [] };
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'recorded', id: 'c1', listingId: null })
      : json(page({ takedowns, takenDown: { level: 'FIX', levelLabel: 'Cần sửa ngay', message: 'Giống thiết kế đã bị gỡ ngày 20/12/2026', href: null } })));
  expect(await screen.findByText('Giống thiết kế đã bị gỡ ngày 20/12/2026')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.change(screen.getByLabelText('app.takedown.reason'), { target: { value: 'COPYRIGHT' } });
  fireEvent.change(screen.getByLabelText('app.takedown.date'), { target: { value: '2026-12-20' } });
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(await screen.findByText('recorded')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => String(call[0]).endsWith('/design-checks/c1/takedowns'));
  expect(JSON.parse(String((sent?.[1] as RequestInit).body))).toEqual({ reason: 'COPYRIGHT', date: '2026-12-20', marketplace: 'ETSY', note: '', pictures: null });
});
