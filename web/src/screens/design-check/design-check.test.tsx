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
const row = (id: string, name: string, step: string, next = 'Mở') => ({ id, name, step, level: step === 'FIX' || step === 'OK' ? step : 'WATCH',
  levelLabel: step === 'FIX' ? 'Cần sửa ngay' : step === 'OK' ? 'Ổn' : 'Nên xem', why: 'why ' + id, next, createdAt: '22/12/2026 10:00' });
const filters = (fix: number, answer: number, checking: number, ok: number) => [filter('FIX', 'Cần sửa', fix), filter('ANSWER', 'Cần trả lời', answer),
  filter('CHECKING', 'Đang kiểm', checking), filter('OK', 'Ổn', ok), filter('ALL', 'Tất cả', fix + answer + checking + ok)];
const list = (extra: object = {}) => ({
  projects: [{ id: 'p1', name: 'Alpha', enabled: true, everyone: false }], canUpload: true, maxMegabytes: 10, maxMegapixels: 25, nameMax: 120, textMax: 2000,
  readingOn: true, pending: false, objectsOn: false, batchMax: 20, newest: 200, cut: false,
  filters: filters(0, 0, 1, 0),
  items: [row('c1', 'Spring mug', 'CHECKING')],
  ...extra,
});

const words = (number: number, title: string, level = 'FIX', reasons: object[] = [{ message: 'Trùng nhãn', source: 'Danh mục', date: 'dữ liệu ngày 20/12/2026', suggestion: null, link: null }]) => ({
  number, kind: 'WORDS', level, levelLabel: level === 'FIX' ? 'Cần sửa ngay' : 'Nên xem', title, question: false, where: 'Chữ trên ảnh', reasons, object: null });
const mark = (number: number, left: number, top: number, right: number, bottom: number, level = 'FIX') => ({ number, level, label: number + ': mark', left, top, right, bottom });
const page = (extra: object = {}) => ({
  id: 'c1', name: 'Spring mug', projectId: 'p1', project: 'Alpha', marketplace: 'ETSY', level: 'WATCH', levelLabel: 'Nên xem', complete: false,
  notes: ['Chưa đọc hết chữ trên ảnh'], readStatus: 'UNREAD', readLabel: 'Chưa đọc', readFull: false, lines: [], typedText: null,
  heading: 'Chưa kiểm đủ: hãy tự xem ảnh', tasks: [], marks: [], clear: { label: 'Chữ đã đọc và chữ đã gõ', notes: [], objects: [] },
  width: 60, height: 40, kilobytes: 1, createdAt: '22/12/2026 10:00', checkedAt: '22/12/2026 10:00', uploader: null, pending: false, objects: null,
  canRecheck: true, canReadAgain: false, canAttach: false, ...extra,
});

it('lists the checks with their pictures, always says what can be missed and sends a design', async () => {
  const { fetcher, container } = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', (path, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'ok', id: 'c2', listingId: null }) : json(list()));
  expect(await screen.findByRole('link', { name: 'Spring mug' })).toBeDefined();
  expect(screen.getByRole('heading', { level: 1, name: 'app.designcheck.title' })).toBeDefined();
  expect(screen.getByRole('note').textContent).toBe('app.designcheck.caveat');
  expect(screen.getByRole('link', { name: 'Spring mug' }).getAttribute('href')).toBe('/design-check/c1');
  // the small copy of the application, why the design stands there and the one next step
  expect(container.querySelector('.design-list img')?.getAttribute('src')).toBe('/app-api/design-checks/c1/small');
  expect(screen.getByText('why c1')).toBeDefined();
  expect(screen.getByRole('link', { name: 'Mở: Spring mug' }).getAttribute('href')).toBe('/design-check/c1');
  // a designer of one project sees only their own checks: neither who sent them nor the project
  expect(screen.getByText('22/12/2026 10:00')).toBeDefined();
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

it('takes pictures dropped anywhere on the form, and leaves a dropped text alone', async () => {
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', () => json(list()));
  const form = (await screen.findByLabelText(/app.designcheck.upload.file/)).closest('form')!;
  const drop = form.querySelector('.design-drop')!;
  const files = { types: ['Files'], files: [file('one.png'), file('two.png')] };
  expect(fireEvent.dragOver(form, { dataTransfer: { types: ['text/plain'] } })).toBe(true);
  expect(drop.hasAttribute('data-over')).toBe(false);
  expect(fireEvent.dragOver(form, { dataTransfer: files })).toBe(false);
  expect(drop.hasAttribute('data-over')).toBe(true);
  expect(fireEvent.drop(form, { dataTransfer: files })).toBe(false);
  expect(drop.hasAttribute('data-over')).toBe(false);
  expect(screen.getAllByText(/(one|two)\.png/)).toHaveLength(2);
  expect(fireEvent.drop(form, { dataTransfer: { types: ['text/plain'], files: [] } })).toBe(true);
  expect(screen.getAllByText(/(one|two)\.png/)).toHaveLength(2);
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

const three = () => list({ items: [row('c0', 'First', 'FIX', 'Xem chỗ cần sửa'), row('c1', 'Spring mug', 'ANSWER', 'Trả lời 1 câu'), row('c2', 'Third', 'OK'), row('c3', 'Fourth', 'FIX')],
  filters: filters(2, 1, 0, 1) });
const names = () => [...document.querySelectorAll('.design-list-name')].map(one => one.textContent);

it('counts the designs by what is left to do and shows those of one kind', async () => {
  const { container } = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', () => json(three()));
  expect((await screen.findByRole('tab', { name: 'Tất cả 4' })).getAttribute('aria-selected')).toBe('true');
  expect(screen.getAllByRole('tab').map(tab => tab.textContent)).toEqual(['Cần sửa 2', 'Cần trả lời 1', 'Đang kiểm 0', 'Ổn 1', 'Tất cả 4']);
  expect(names()).toEqual(['First', 'Spring mug', 'Third', 'Fourth']);
  fireEvent.click(screen.getByRole('tab', { name: 'Cần sửa 2' }));
  expect(names()).toEqual(['First', 'Fourth']);
  expect(screen.getByRole('link', { name: 'Fourth' }).getAttribute('href')).toBe('/design-check/c3?level=FIX');
  expect(screen.getByRole('link', { name: 'Xem chỗ cần sửa: First' }).getAttribute('href')).toBe('/design-check/c0?level=FIX');
  fireEvent.click(screen.getByRole('tab', { name: 'Cần trả lời 1' }));
  expect(names()).toEqual(['Spring mug']);
  expect((await axe(container)).violations).toEqual([]);
});

it('keeps an address from before the list counted by what is left to do', async () => {
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check?level=WATCH', () => json(three()));
  expect((await screen.findByRole('tab', { name: 'Cần trả lời 1' })).getAttribute('aria-selected')).toBe('true');
  cleanup();
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check?level=UNFINISHED', () => json(three()));
  expect((await screen.findByRole('tab', { name: 'Đang kiểm 0' })).getAttribute('aria-selected')).toBe('true');
  cleanup();
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check?level=nothing', () => json(three()));
  expect((await screen.findByRole('tab', { name: 'Tất cả 4' })).getAttribute('aria-selected')).toBe('true');
});

it('shows a grey field where the small copy cannot be had', async () => {
  const { container } = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', () => json(list()));
  await screen.findByRole('link', { name: 'Spring mug' });
  const picture = container.querySelector('.design-list img') as HTMLImageElement;
  fireEvent.error(picture);
  expect(picture.hidden).toBe(true);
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
  // the design waits for an answer and stands between two of the chosen kind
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
    items: [{ ...list().items[0], project: 'Alpha', uploader: 'designer@example.test' }] })));
  expect(await screen.findByText('app.designcheck.upload.none')).toBeDefined();
  expect(screen.getByText('22/12/2026 10:00 · Alpha · designer@example.test')).toBeDefined();
  expect(screen.queryByRole('button', { name: 'app.designcheck.upload.submit' })).toBeNull();
});

it('shows a picture not read in full as not OK, with the caveat and what the server says is left', async () => {
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page()));
  expect(await screen.findByRole('heading', { level: 1, name: 'Spring mug' })).toBeDefined();
  expect(screen.getByRole('note').textContent).toBe('app.designcheck.caveat');
  expect(screen.getByRole('heading', { level: 2, name: 'Chưa kiểm đủ: hãy tự xem ảnh' })).toBeDefined();
  expect(screen.getByText('Chưa đọc hết chữ trên ảnh')).toBeDefined();
  expect(screen.getByText('Nên xem')).toBeDefined();
  expect(screen.queryByText('Ổn')).toBeNull();
  expect(screen.getByRole('img').getAttribute('src')).toBe('/app-api/design-checks/c1/file');
  expect(screen.queryByText('app.designcheck.attach.heading')).toBeNull();
  expect((await axe(container)).violations).toEqual([]);
});

it('puts a number at every place on the picture and leads from it to the words with the same number', async () => {
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page({ heading: 'Sửa 2 chỗ, xem 1 chỗ', width: 200, height: 100,
    tasks: [words(1, 'Zorvex Quilt'), words(2, 'Quorra'), words(3, 'Brin', 'WATCH')],
    marks: [mark(1, 20, 10, 120, 30), mark(1, 20, 60, 120, 80), mark(2, 20, 10, 120, 30), mark(3, 150, 90, 400, 100, 'WATCH')] })));
  expect(await screen.findByRole('heading', { level: 2, name: 'Sửa 2 chỗ, xem 1 chỗ' })).toBeDefined();
  // two finds in one line share its frame; a place that reaches over the edge ends there
  const places = [...container.querySelectorAll<HTMLElement>('.marked-place')];
  expect(places.map(place => place.textContent)).toEqual(['12', '1', '3']);
  expect(places.map(place => [place.style.left, place.style.top, place.style.width, place.style.height])).toEqual(
    [['10%', '10%', '50%', '20%'], ['10%', '60%', '50%', '20%'], ['75%', '90%', '25%', '10%']]);
  expect(places.map(place => place.dataset.risk)).toEqual(['FIX', 'FIX', 'WATCH']);
  // a photo that the browser turned upright: the places are measured in what is drawn
  const picture = screen.getByRole('img') as HTMLImageElement;
  Object.defineProperties(picture, { naturalWidth: { value: 100 }, naturalHeight: { value: 200 } });
  fireEvent.load(picture);
  expect([places[0].style.left, places[0].style.top]).toEqual(['20%', '5%']);

  const number = screen.getByRole('link', { name: '3: mark' });
  expect(number.getAttribute('href')).toBe('#design-task-3');
  fireEvent.click(number);
  expect(document.activeElement?.id).toBe('design-task-3');
  expect(document.activeElement?.textContent).toContain('Brin');
  expect(screen.getAllByText('Danh mục · dữ liệu ngày 20/12/2026')).toHaveLength(3);
  expect((await axe(container)).violations).toEqual([]);
});

it('folds what has no problem in one line, with what the rules only note', async () => {
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page({ level: 'OK', levelLabel: 'Ổn', complete: true, notes: [],
    readFull: true, readLabel: 'Đã đọc', heading: 'Máy không thấy gì phải sửa', lines: [{ text: 'HAPPY DAYS', unsure: true }], typedText: 'happy days',
    clear: { label: 'Không thấy vấn đề: 1 dòng chữ trên ảnh', notes: [{ message: 'only noted', source: 'Danh mục', date: null, suggestion: null, link: null }], objects: [] } })));
  const fold = (await screen.findByText('Không thấy vấn đề: 1 dòng chữ trên ảnh')).closest('details') as HTMLDetailsElement;
  expect(fold.open).toBe(false);
  expect(fold.textContent).toContain('HAPPY DAYS');
  expect(fold.textContent).toContain('happy days');
  expect(fold.textContent).toContain('only noted');
  expect(container.querySelector('.design-task')).toBeNull();
  // the machine can miss things: said also when it found nothing
  expect(screen.getByRole('note').textContent).toBe('app.designcheck.caveat');
});

it('finds a listing by its SKU and attaches the design to it', async () => {
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', path => {
    if (path.endsWith('/attach')) return json({ outcome: 'DONE', notice: 'attached', id: 'c1', listingId: 'l1' });
    if (path.includes('/listings?')) return json({ items: [{ listingId: 'l1', sku: 'DC-2', account: 'Alpha Shop', marketplace: 'ETSY' }] });
    return json(page({ canAttach: true, level: 'OK', levelLabel: 'Ổn', complete: true, notes: [], readFull: true, readStatus: 'DONE', readLabel: 'Đã đọc',
      lines: [{ text: 'HAPPY DAYS', unsure: false }] }));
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
  const reason = { message: 'Trùng nhãn', source: 'Danh mục', date: null, suggestion: null, link: 'https://tsdr.uspto.gov/#caseNumber=90000001' };
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) => {
    if (init?.method === 'POST') {
      filing = { ...filing, note: 'Being checked', pending: true };
      return json({ outcome: 'QUEUED', notice: 'Requested' });
    }
    return json(page({ tasks: [words(1, 'Brintal Cove', 'FIX', [{ ...reason, uspto: filing }]), words(2, 'Own word', 'WATCH', [{ ...reason, link: null }])] }));
  });
  expect(await screen.findByText('Not checked again')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.uspto.check' }));
  expect(await screen.findByText('Requested')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => (call[1] as RequestInit | undefined)?.method === 'POST');
  expect(String(sent?.[0])).toBe('/app-api/design-checks/c1/uspto-check');
  expect(JSON.parse(String((sent?.[1] as RequestInit).body))).toEqual({ serial: '90000001' });
  // the finding keeps its level, and its page of the register opens beside the app
  expect(screen.getAllByText('Cần sửa ngay').length).toBe(1);
  expect(screen.getByRole('link', { name: 'app.objects.logo.link' }).getAttribute('rel')).toBe('noopener noreferrer');
  expect((await axe(container)).violations).toEqual([]);
});

const seen = (extra: object = {}) => ({
  status: 'DONE', level: 'WATCH', levelLabel: 'Nên xem', note: 'guess only', pending: false, canLookAgain: false,
  objects: [{ code: 'smartphone', name: 'điện thoại', headline: 'Có thể có điện thoại trong hình', level: 'WATCH', levelLabel: 'Nên xem', canAnswer: true,
    answered: false, answeredBy: null, answeredAt: null, fix: 'draw another',
    questions: [{ code: 'apple_logo', text: 'Apple logo?', answer: null }, { code: 'notch_island', text: 'Notch?', answer: null }] }],
  ...extra,
});

/** The thing to do about an object of the picture, as the server words it. */
const about = (object: string, question: boolean, extra: object = {}) => ({ ...words(1, 'điện thoại', 'WATCH', [{ message: 'Có thể có điện thoại trong hình', source: 'Danh sách', date: null,
  suggestion: null, link: null, ...extra }]), kind: 'OBJECT', where: null, question, object });

it('asks a person about an object seen in the picture and sends every answer at once', async () => {
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null })
      : json(page({ objects: seen(), tasks: [about('smartphone', true)], marks: [mark(1, 0, 0, 30, 30, 'WATCH')] })));
  expect(await screen.findByText('Có thể có điện thoại trong hình')).toBeDefined();
  expect(screen.getByRole('link', { name: '1: mark' })).toBeDefined();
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

it('keeps an answer that came to nothing in the fold, where it can still be changed', async () => {
  const fine = { ...seen().objects[0], level: 'OK', levelLabel: 'Ổn', answered: true, answeredBy: 'mai@example.test', answeredAt: '22/12/2026 10:10',
    questions: [{ code: 'apple_logo', text: 'Apple logo?', answer: false }] };
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null })
      : json(page({ objects: seen({ level: 'OK', objects: [fine] }), clear: { label: 'Không thấy vấn đề: 1 hình đã trả lời', notes: [], objects: ['smartphone'] } })));
  const fold = (await screen.findByText('Không thấy vấn đề: 1 hình đã trả lời')).closest('details') as HTMLDetailsElement;
  expect(fold.textContent).toContain('Có thể có điện thoại trong hình');
  fireEvent.click(screen.getByText('Không thấy vấn đề: 1 hình đã trả lời'));
  fireEvent.click(screen.getByLabelText('app.objects.yes'));
  fireEvent.click(screen.getByRole('button', { name: 'app.objects.save' }));
  expect(await screen.findByText('saved')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => String(call[0]).endsWith('/design-checks/c1/objects/smartphone'));
  expect(JSON.parse(String((sent?.[1] as RequestInit).body))).toEqual({ answers: { apple_logo: true } });
});

it('says a picture was not looked at and offers to look again', async () => {
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'again', id: 'c1', listingId: null })
      : json(page({ notes: ['Chưa kiểm được hình'], objects: seen({ status: 'FAILED', note: 'Chưa kiểm được hình', canLookAgain: true, objects: [] }) })));
  // said above the fold and again in it, beside the other parts of the picture
  expect(await screen.findAllByText('Chưa kiểm được hình')).toHaveLength(2);
  expect(screen.queryByRole('radio')).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'app.objects.again' }));
  expect(await screen.findByText('again')).toBeDefined();
  expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/design-checks/c1/look'))).toBe(true);
});

it('links a logo it may look like to its page and says when no logo is compared', async () => {
  const logo = { ...seen().objects[0], code: 'logo-90000001', headline: 'Có thể giống logo Nêm', link: 'https://tsdr.uspto.gov/#caseNumber=90000001',
    questions: [{ code: 'same_logo', text: 'Same logo?', answer: null }] };
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () =>
    json(page({ objects: seen({ logoNote: 'compared with 2 logos', objects: [logo] }), tasks: [about(logo.code, true, { message: logo.headline, link: logo.link })] })));
  expect(await screen.findByText('Có thể giống logo Nêm')).toBeDefined();
  expect(screen.getByRole('link', { name: 'app.objects.logo.link' }).getAttribute('href')).toBe('https://tsdr.uspto.gov/#caseNumber=90000001');
  expect(screen.getByText('compared with 2 logos')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
});

it('says that the design is like one that was taken down, and a lead records a takedown', async () => {
  const takedowns = { canRecord: true, marketplace: 'ETSY', today: '2026-12-22', noteMax: 300, reasons: [{ code: 'COPYRIGHT', label: 'Copyright' }], entries: [] };
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'recorded', id: 'c1', listingId: null })
      : json(page({ takedowns, takenDown: { level: 'FIX', levelLabel: 'Cần sửa ngay', message: 'Giống thiết kế đã bị gỡ ngày 20/12/2026', href: '/design-check/gone' },
        tasks: [{ ...words(1, 'Giống thiết kế đã bị gỡ ngày 20/12/2026', 'FIX', [{ message: 'Một sàn đã gỡ hình này.', source: 'Thiết kế bị gỡ', date: null, suggestion: null, link: null }]),
          kind: 'LIKE', where: null }] })));
  expect(await screen.findByText('Giống thiết kế đã bị gỡ ngày 20/12/2026')).toBeDefined();
  expect(screen.getByRole('link', { name: 'app.takedown.open' }).getAttribute('href')).toBe('/design-check/gone');
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.change(screen.getByLabelText('app.takedown.reason'), { target: { value: 'COPYRIGHT' } });
  fireEvent.change(screen.getByLabelText('app.takedown.date'), { target: { value: '2026-12-20' } });
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(await screen.findByText('recorded')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => String(call[0]).endsWith('/design-checks/c1/takedowns'));
  expect(JSON.parse(String((sent?.[1] as RequestInit).body))).toEqual({ reason: 'COPYRIGHT', date: '2026-12-20', marketplace: 'ETSY', note: '', pictures: null });
});
