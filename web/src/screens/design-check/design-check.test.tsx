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

const filter = (code: string, label: string, count: number) => ({ code, label, count });
const row = (id: string, name: string, level: string, unfinished: boolean) => ({ id, name, project: 'Alpha', marketplace: 'ETSY', level, levelLabel: level, unfinished,
  readFull: !unfinished, readLabel: unfinished ? 'Chưa đọc' : 'Đã đọc', createdAt: '22/12/2026 10:00', uploader: null });
const list = (extra: object = {}) => ({
  projects: [{ id: 'p1', name: 'Alpha', enabled: true, everyone: false }], canUpload: true, maxMegabytes: 10, maxMegapixels: 25, nameMax: 120, textMax: 2000,
  readingOn: true, pending: false, objectsOn: false, batchMax: 20, newest: 200, cut: false,
  filters: [filter('ALL', 'Tất cả', 1), filter('FIX', 'Cần sửa ngay', 0), filter('WATCH', 'Nên xem', 1), filter('OK', 'Ổn', 0), filter('UNFINISHED', 'Chưa kiểm xong', 1)],
  items: [row('c1', 'Spring mug', 'WATCH', true)],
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
  const name = screen.getByLabelText('app.designcheck.upload.name 1') as HTMLInputElement;
  expect(name.value).toBe('app.designcheck.batch.name');
  fireEvent.change(name, { target: { value: 'Autumn mug' } });
  fireEvent.submit(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }).closest('form')!);
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/design-check/c2'));
  const sent = fetcher.mock.calls.find(call => (call[1] as RequestInit | undefined)?.method === 'POST');
  const body = (sent?.[1] as RequestInit).body as FormData;
  expect(body.get('project')).toBe('p1');
  expect(body.get('name')).toBe('Autumn mug');
  // the name of the file stays on the computer of the person
  expect((body.get('file') as File).name).toBe('design');
  expect([...body.values()].some(value => String(value).includes('a.png'))).toBe(false);
  expect(new Headers((sent?.[1] as RequestInit).headers).get('X-XSRF-TOKEN')).toBe('token');
});

/** The form with these files chosen; every request to send is answered by {@code answer}, which hears the name of the design. */
async function choosing(files: File[], answer: (name: string) => Response) {
  const shown = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', (_, init) =>
    init?.method === 'POST' ? answer(String((init.body as FormData).get('name'))) : json(list()));
  fireEvent.change(await screen.findByLabelText(/app.designcheck.upload.file/), { target: { files } });
  const names = () => shown.fetcher.mock.calls.filter(call => (call[1] as RequestInit | undefined)?.method === 'POST')
    .map(call => ((call[1] as RequestInit).body as FormData).get('name'));
  const rename = (at: number, value: string) => fireEvent.change(screen.getByLabelText('app.designcheck.upload.name ' + at), { target: { value } });
  return { ...shown, names, rename };
}
const file = (name: string, size = 4) => {
  const made = new File([new Uint8Array(4)], name, { type: 'image/png' });
  Object.defineProperty(made, 'size', { value: size });
  return made;
};

it('sends several designs one after another, says what each came to and sends only the failed ones again', async () => {
  let busy = true;
  const { container, names, rename } = await choosing([file('one.png'), file('two.png'), file('three.png')], name => name === 'Two' && busy
    ? json({ outcome: 'REJECTED', notice: 'too many pictures', id: null, listingId: null }) : json({ outcome: 'DONE', notice: 'ok', id: 'id-' + name, listingId: null }));
  rename(1, 'One');
  rename(2, 'Two');
  rename(3, 'Three');
  expect(screen.getByText(/two\.png/)).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }));
  expect(await screen.findByText('too many pictures')).toBeDefined();
  const again = await screen.findByRole('button', { name: 'app.designcheck.batch.retry' });
  expect(names()).toEqual(['One', 'Two', 'Three']);
  expect(screen.getByRole('link', { name: 'app.designcheck.batch.open: One' }).getAttribute('href')).toBe('/design-check/id-One');
  expect(screen.queryByRole('link', { name: 'app.designcheck.batch.open: Two' })).toBeNull();
  // several designs: the person stays here
  expect(screen.getByTestId('where').textContent).toBe('/design-check');

  busy = false;
  fireEvent.click(again);
  expect(await screen.findByText('app.designcheck.batch.finished')).toBeDefined();
  expect(names()).toEqual(['One', 'Two', 'Three', 'Two']);
});

it('never has two designs on the way at once', async () => {
  const waiting: ((response: Response) => void)[] = [];
  const fetcher = vi.fn((_: string, init?: RequestInit) => init?.method === 'POST' ? new Promise<Response>(resolve => { waiting.push(resolve); }) : Promise.resolve(json(list())));
  await choosing([file('one.png'), file('two.png')], () => json({}));
  vi.stubGlobal('fetch', fetcher);
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }));
  await waitFor(() => expect(waiting).toHaveLength(1));
  expect(screen.getByText('app.designcheck.batch.progress')).toBeDefined();
  expect(screen.getByText('app.designcheck.batch.sending')).toBeDefined();
  expect(screen.getByText('app.designcheck.batch.waiting')).toBeDefined();
  expect((screen.getByLabelText('app.designcheck.upload.name 2') as HTMLInputElement).disabled).toBe(true);
  waiting[0]!(json({ outcome: 'DONE', notice: 'ok', id: 'x1', listingId: null }));
  await waitFor(() => expect(waiting).toHaveLength(2));
  waiting[1]!(json({ outcome: 'DONE', notice: 'ok', id: 'x2', listingId: null }));
  expect(await screen.findByText('app.designcheck.batch.finished')).toBeDefined();
});

it('takes twenty designs at once, leaves the others out and sends no file that is too large', async () => {
  const { names } = await choosing([file('large.png', 11 * 1024 * 1024), ...Array.from({ length: 21 }, (_, at) => file('f' + at + '.png'))],
    name => json({ outcome: 'DONE', notice: 'ok', id: name, listingId: null }));
  expect(screen.getByRole('alert').textContent).toBe('app.designcheck.batch.left_out');
  expect(screen.getAllByLabelText(/^app\.designcheck\.upload\.name /)).toHaveLength(20);
  fireEvent.click(screen.getAllByRole('button', { name: /^app\.designcheck\.batch\.remove: / })[19]!);
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }));
  expect(await screen.findByText('app.designcheck.error.too_large')).toBeDefined();
  await screen.findByRole('button', { name: 'app.designcheck.batch.retry' });
  expect(names()).toHaveLength(18);
});

it('stops when the person may not send any more, and keeps what was not sent', async () => {
  const { names } = await choosing([file('one.png'), file('two.png')], () => new Response('{}', { status: 403, headers: { 'Content-Type': 'application/json' } }));
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }));
  expect(await screen.findByText('app.designcheck.failed')).toBeDefined();
  expect(await screen.findByText('app.designcheck.batch.failed')).toBeDefined();
  expect(names()).toHaveLength(1);
  expect(screen.getAllByLabelText(/^app\.designcheck\.upload\.name /)).toHaveLength(2);
});

const three = () => list({ items: [row('c0', 'First', 'FIX', false), row('c1', 'Spring mug', 'WATCH', true), row('c2', 'Third', 'OK', false), row('c3', 'Fourth', 'FIX', true)],
  filters: [filter('ALL', 'Tất cả', 4), filter('FIX', 'Cần sửa ngay', 2), filter('WATCH', 'Nên xem', 1), filter('OK', 'Ổn', 1), filter('UNFINISHED', 'Chưa kiểm xong', 2)] });
const names = () => screen.getAllByRole('row').slice(1).map(one => one.querySelector('a')?.textContent);

it('counts the designs of each level and shows those of one', async () => {
  const { container } = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', () => json(three()));
  expect((await screen.findByRole('tab', { name: 'Tất cả 4' })).getAttribute('aria-selected')).toBe('true');
  expect(names()).toEqual(['First', 'Spring mug', 'Third', 'Fourth']);
  fireEvent.click(screen.getByRole('tab', { name: 'Cần sửa ngay 2' }));
  expect(names()).toEqual(['First', 'Fourth']);
  expect(screen.getByRole('link', { name: 'Fourth' }).getAttribute('href')).toBe('/design-check/c3?level=FIX');
  fireEvent.click(screen.getByRole('tab', { name: 'Chưa kiểm xong 2' }));
  expect(names()).toEqual(['Spring mug', 'Fourth']);
  expect((await axe(container)).violations).toEqual([]);
});

it('says when only the newest designs are counted and when a level holds none', async () => {
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check?level=OK', () => json(list({ cut: true })));
  expect(await screen.findByText('app.designcheck.list.cut')).toBeDefined();
  expect(screen.getByRole('tab', { name: 'Ổn 0' }).getAttribute('aria-selected')).toBe('true');
  expect(screen.getByText('app.designcheck.list.none_here')).toBeDefined();
});

it('goes from one result to the one before and after it, within what the person chose', async () => {
  const answer = (path: string) => path.endsWith('/design-checks') ? json(three()) : json(page());
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', answer);
  const link = async (name: string) => (await screen.findByRole('link', { name })).getAttribute('href');
  expect(await link('app.designcheck.previous: First')).toBe('/design-check/c0');
  expect(await link('app.designcheck.next: Third')).toBe('/design-check/c2');
  expect((await axe(container)).violations).toEqual([]);
  cleanup();
  // the design is "Nên xem" and stands between two of the chosen level
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1?level=FIX', answer);
  expect(await link('app.designcheck.previous: First')).toBe('/design-check/c0?level=FIX');
  expect(await link('app.designcheck.next: Fourth')).toBe('/design-check/c3?level=FIX');
  expect(await link('app.designcheck.back')).toBe('/design-check?level=FIX');
  cleanup();
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c0', answer);
  expect(await link('app.designcheck.next: Spring mug')).toBe('/design-check/c1');
  expect(screen.queryByRole('link', { name: /^app\.designcheck\.previous/ })).toBeNull();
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
