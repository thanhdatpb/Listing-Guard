import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import DesignsGivenLine from './given';
import DesignCheckScreen from './index';
import DesignCheckResult from './page';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });

function Where() {
  const place = useLocation();
  return <><output data-testid="where">{place.pathname}</output><output data-testid="search">{place.search}</output></>;
}

function show(element: ReactElement, path: string, answer: (path: string, init?: RequestInit) => Response) {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <Routes>
      <Route path="/design-check" element={element} />
      <Route path="/design-check/:id" element={element} />
      <Route path="*" element={element} />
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
  readingOn: true, pending: false, objectsOn: false, batchMax: 20, newest: 200, cut: false, products: [],
  filters: filters(0, 0, 1, 0),
  items: [row('c1', 'Spring mug', 'CHECKING')],
  ...extra,
});

const words = (number: number, title: string, level = 'FIX', reasons: object[] = [{ message: 'Trùng nhãn', source: 'Danh mục', date: 'dữ liệu ngày 20/12/2026', suggestion: null, link: null }]) => ({
  number, kind: 'WORDS', level, levelLabel: level === 'FIX' ? 'Cần sửa ngay' : 'Nên xem', title, question: false, where: 'Chữ trên ảnh', reasons, object: null, keep: null });
const mark = (number: number, left: number, top: number, right: number, bottom: number, level = 'FIX') => ({ number, level, label: number + ': mark', left, top, right, bottom });
const handed = (extra: object = {}) => ({
  label: 'Bản 1', versions: [{ id: 'c1', label: 'Bản 1' }], newest: true, state: null, line: null, note: null, confirmed: null, canConfirm: false, canKeep: false, parts: [],
  canGive: false, left: null, sellers: [], canRevise: false, canTakeBack: false, canReturn: false, canCreate: false, noteMax: 500, steps: [], ...extra,
});
const page = (extra: object = {}) => ({
  id: 'c1', name: 'Spring mug', projectId: 'p1', project: 'Alpha', marketplace: 'ETSY', level: 'WATCH', levelLabel: 'Nên xem', complete: false,
  notes: ['Chưa đọc hết chữ trên ảnh'], readStatus: 'UNREAD', readLabel: 'Chưa đọc', readFull: false, lines: [], typedText: null, products: null,
  heading: 'Chưa kiểm đủ: hãy tự xem ảnh', tasks: [], marks: [], clear: { label: 'Chữ đã đọc và chữ đã gõ', notes: [], objects: [] },
  width: 60, height: 40, kilobytes: 1, createdAt: '22/12/2026 10:00', checkedAt: '22/12/2026 10:00', uploader: null, pending: false, objects: null,
  canRecheck: true, canReadAgain: false, canAttach: false, handoff: handed(), ...extra,
});

it('lists the checks with their pictures, always says what can be missed and sends a design', async () => {
  const { fetcher, container } = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', (path, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'ok', id: 'c2', listingId: null })
      : json(list({ products: [{ code: 'apparel', label: 'Quần áo' }, { code: 'mug', label: 'Cốc' }] })));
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
  fireEvent.click(screen.getByRole('checkbox', { name: 'Cốc' }));
  fireEvent.submit(screen.getByRole('button', { name: 'app.designcheck.upload.submit' }).closest('form')!);
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/design-check/c2'));
  const sent = fetcher.mock.calls.find(call => (call[1] as RequestInit | undefined)?.method === 'POST');
  const body = (sent?.[1] as RequestInit).body as FormData;
  expect(body.get('project')).toBe('p1');
  expect(body.get('name')).toBe('Autumn mug');
  expect(body.getAll('product')).toEqual(['mug']);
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
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', () => json(list({ canUpload: false, projects: [{ id: 'p1', name: 'Alpha', enabled: false, everyone: true }],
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

// ------------------------------------------------------------------ between a designer and a seller (ADR-124)

/** What was sent to a path that ends like this, as an object. */
const sentTo = (fetcher: ReturnType<typeof show>['fetcher'], end: string) =>
  fetcher.mock.calls.filter(call => String(call[0]).endsWith(end) && call[1]?.method === 'POST').map(call => JSON.parse(String(call[1]?.body)) as unknown);

const keep = (extra: object = {}) => ({ subject: 'words:brin', label: null, reason: null, by: null, earlier: null, ...extra });

it('shows what is still to do before a seller can have the design, and then the sellers to choose from', async () => {
  const left = 'Trước khi giao còn phải: ghi lý do cho 1 chỗ';
  let given = false;
  let reason: string | null = null;
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (path, init) => {
    if (init?.method === 'POST') {
      if (path.endsWith('/reasons')) reason = (JSON.parse(String(init.body)) as { reason: string }).reason;
      if (path.endsWith('/give')) given = true;
      return json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null });
    }
    if (path.endsWith('/design-checks')) return json(list());
    return json(page({ tasks: [{ ...words(1, 'Brin', 'WATCH'), keep: keep({ reason, by: reason && 'mai@example.test, 23/12/2026 10:00' }) }],
      handoff: handed({ canKeep: !given, canGive: !given, left: reason ? null : left, sellers: reason && !given ? [{ id: 's1', name: 'Mai (mai@example.test)' }, { id: 's2', name: 'An' }] : [],
        state: given ? 'GIVEN' : null, line: given ? 'Đã giao cho An, 23/12/2026 10:01' : null, canTakeBack: given }) }));
  });
  expect(await screen.findByText(left)).toBeDefined();
  expect(screen.queryByLabelText('app.designcheck.give.seller')).toBeNull();
  expect((await axe(container)).violations).toEqual([]);

  const save = screen.getByRole('button', { name: 'app.designcheck.keep.submit: Brin' }) as HTMLButtonElement;
  expect(save.disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('app.designcheck.keep.label: Brin'), { target: { value: 'An old word' } });
  fireEvent.click(save);
  const kept = (await screen.findByText('mai@example.test, 23/12/2026 10:00')).closest('div');
  expect(kept?.textContent).toContain('An old word');
  await waitFor(() => expect(document.activeElement, 'the focus stays where the form was').toBe(kept));
  expect(sentTo(fetcher, '/design-checks/c1/reasons')).toEqual([{ subject: 'words:brin', reason: 'An old word' }]);
  expect(screen.getByText('mai@example.test, 23/12/2026 10:00')).toBeDefined();
  // a reason can be written anew
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.keep.change: Brin' }));
  const again = screen.getByLabelText('app.designcheck.keep.label: Brin') as HTMLTextAreaElement;
  expect(again.value).toBe('An old word');
  expect(document.activeElement).toBe(again);
  expect((screen.getByRole('button', { name: 'app.designcheck.keep.submit: Brin' }) as HTMLButtonElement).disabled, 'nothing new to keep').toBe(true);

  const give = screen.getByRole('button', { name: 'app.designcheck.give.submit' }) as HTMLButtonElement;
  expect(give.disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('app.designcheck.give.seller'), { target: { value: 's2' } });
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(give);
  expect(await screen.findByText('Đã giao cho An, 23/12/2026 10:01')).toBeDefined();
  expect(sentTo(fetcher, '/design-checks/c1/give')).toEqual([{ sellerId: 's2' }]);
  // with the seller nothing of it is changed any more
  expect(screen.queryByRole('button', { name: /^app\.designcheck\.keep\.change/ })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.takeback' }));
  await waitFor(() => expect(sentTo(fetcher, '/design-checks/c1/take-back')).toEqual([{}]));
});

it('chooses the only seller by itself and says when a project has none', async () => {
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page({ handoff: handed({ canGive: true, sellers: [{ id: 's1', name: 'Mai' }] }) })));
  expect(((await screen.findByLabelText('app.designcheck.give.seller')) as HTMLSelectElement).value).toBe('s1');
  expect((screen.getByRole('button', { name: 'app.designcheck.give.submit' }) as HTMLButtonElement).disabled).toBe(false);
  cleanup();
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page({ handoff: handed({ canGive: true }) })));
  expect(await screen.findByText('app.designcheck.give.none')).toBeDefined();
});

it('lets a person take over the reason of an earlier version, and write one for a part that did not run', async () => {
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null })
      : json(page({ tasks: [{ ...words(1, 'Brin', 'WATCH'), keep: keep({ earlier: 'Our own word' }) }],
        handoff: handed({ canKeep: true, parts: [keep({ subject: 'part:trademark', label: 'Phần kiểm nhãn hiệu chưa chạy đủ' })] }) })));
  fireEvent.click(await screen.findByRole('button', { name: 'app.designcheck.keep.take: Brin' }));
  expect((screen.getByLabelText('app.designcheck.keep.label: Brin') as HTMLTextAreaElement).value).toBe('Our own word');
  expect(screen.getByText('Phần kiểm nhãn hiệu chưa chạy đủ')).toBeDefined();
  expect(screen.getByText('app.designcheck.keep.parts.why')).toBeDefined();
  fireEvent.change(screen.getByLabelText('app.designcheck.keep.label: Phần kiểm nhãn hiệu chưa chạy đủ'), { target: { value: 'Looked up by hand' } });
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.keep.submit: Phần kiểm nhãn hiệu chưa chạy đủ' }));
  await waitFor(() => expect(sentTo(fetcher, '/design-checks/c1/reasons')).toEqual([{ subject: 'part:trademark', reason: 'Looked up by hand' }]));
});

it('asks a person to look before they vouch for the text, and again when they change it', async () => {
  const { fetcher, container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (path, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null })
      : path.endsWith('/design-checks') ? json(list()) : json(page({ typedText: 'HAPPY', handoff: handed({ canConfirm: true, canGive: true, left: 'left' }) })));
  const send = await screen.findByRole('button', { name: 'app.designcheck.confirm.submit' }) as HTMLButtonElement;
  expect(send.disabled).toBe(true);
  const sure = screen.getByLabelText('app.designcheck.confirm.sure') as HTMLInputElement;
  fireEvent.click(sure);
  expect(send.disabled).toBe(false);
  const text = screen.getByRole('textbox', { name: 'app.designcheck.upload.text' }) as HTMLTextAreaElement;
  expect([text.value, text.maxLength]).toEqual(['HAPPY', 2000]);
  fireEvent.change(text, { target: { value: 'HAPPY DAYS' } });
  expect(sure.checked).toBe(false);
  fireEvent.click(sure);
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(send);
  await waitFor(() => expect(sentTo(fetcher, '/design-checks/c1/confirm')).toEqual([{ text: 'HAPPY DAYS' }]));
});

it('asks a person to add what the machine missed where only the text is read', async () => {
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (path, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null })
      : path.endsWith('/design-checks') ? json(list()) : json(page({ readFull: true, readStatus: 'DONE', handoff: handed({ canConfirm: true }) })));
  expect(await screen.findByRole('heading', { name: 'app.designcheck.confirm.read.heading' })).toBeDefined();
  expect(screen.getByText('app.designcheck.confirm.read.text')).toBeDefined();
  fireEvent.click(screen.getByLabelText('app.designcheck.confirm.read.sure'));
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.confirm.submit' }));
  await waitFor(() => expect(sentTo(fetcher, '/design-checks/c1/confirm')).toEqual([{ text: '' }]));
});

it('keeps the text a person types about an unread picture when the check changes meanwhile', async () => {
  let late = false;
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (path, init) => {
    if (init?.method === 'POST') {
      late = true;
      return json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null });
    }
    if (path.endsWith('/design-checks')) return json(list());
    // the reading failed after all: the check is a new one, what is saved of its text is not
    return json(page({ checkedAt: late ? '22/12/2026 10:20' : '22/12/2026 10:00', readStatus: late ? 'FAILED' : 'UNREAD', handoff: handed({ canConfirm: true, canRevise: true }) }));
  });
  const text = (await screen.findAllByRole('textbox', { name: 'app.designcheck.upload.text' }))[0] as HTMLTextAreaElement;
  fireEvent.change(text, { target: { value: 'SPRING IS HERE' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.recheck' }));
  await waitFor(() => expect(screen.getByText('app.designcheck.checked_at')).toBeDefined());
  await waitFor(() => expect(screen.getByText('saved')).toBeDefined());
  expect(text.isConnected).toBe(true);
  expect(text.value).toBe('SPRING IS HERE');
});

it('offers the text a person vouched for with the next version', async () => {
  let typed: string | null = null;
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (path, init) => {
    if (init?.method === 'POST') {
      typed = (JSON.parse(String(init.body)) as { text: string }).text;
      return json({ outcome: 'DONE', notice: 'saved', id: 'c1', listingId: null });
    }
    return path.endsWith('/design-checks') ? json(list()) : json(page({ typedText: typed, handoff: handed({ canConfirm: true, canRevise: true, confirmed: typed && 'Mai, 10:20' }) }));
  });
  const boxes = () => screen.getAllByRole('textbox', { name: 'app.designcheck.upload.text' }) as HTMLTextAreaElement[];
  await screen.findByRole('button', { name: 'app.designcheck.confirm.submit' });
  fireEvent.change(boxes()[0], { target: { value: 'SPRING IS HERE' } });
  fireEvent.click(screen.getByLabelText('app.designcheck.confirm.sure'));
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.confirm.submit' }));
  await waitFor(() => expect(boxes()[1].value).toBe('SPRING IS HERE'));
  expect((screen.getByLabelText('app.designcheck.confirm.sure') as HTMLInputElement).checked).toBe(false);
});

it('reads the page again when somebody else did something with the design, and offers no more than there is', async () => {
  let back = false;
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (path, init) => {
    if (init?.method === 'POST') {
      back = true;
      return json({}, 403);
    }
    if (path.endsWith('/design-checks')) return json(list());
    return json(page({ handoff: handed(back ? { state: 'RETURNED', line: 'Mai gửi trả', note: 'Chữ bị cắt' } : { state: 'GIVEN', line: 'Đã giao cho Mai', canTakeBack: true }) }));
  });
  fireEvent.click(await screen.findByRole('button', { name: 'app.designcheck.takeback' }));
  expect(await screen.findByText('Chữ bị cắt')).toBeDefined();
  expect(screen.queryByRole('button', { name: 'app.designcheck.takeback' })).toBeNull();
  expect(sentTo(fetcher, '/design-checks/c1/take-back')).toHaveLength(1);
  cleanup();

  // a seller whose design was taken back meanwhile
  let gone = false;
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (path, init) => {
    if (init?.method === 'POST') gone = true;
    return path.endsWith('/design-checks') ? json(list()) : gone ? json({}, 404) : json(page({ handoff: handed({ state: 'GIVEN', line: 'Mai giao cho bạn', canReturn: true }) }));
  });
  fireEvent.change(await screen.findByLabelText('app.designcheck.return.note'), { target: { value: 'Chữ bị cắt' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.return.submit' }));
  expect(await screen.findByText('app.designcheck.missing')).toBeDefined();
});

it('leaves a person where they are when a large picture arrives after they went on', async () => {
  let arrived: (response: Response) => void = () => undefined;
  // as in the app, the list is another screen than the page of a design
  function Pages() {
    const { pathname } = useLocation();
    return pathname === '/design-check' ? <p>the list</p> : <DesignCheckResult key={pathname} t={t} csrf="token" />;
  }
  const { fetcher } = show(<Pages />, '/design-check/c1', () => json(page({ handoff: handed({ canRevise: true }) })));
  const input = await screen.findByLabelText('app.designcheck.revise.file');
  fetcher.mockImplementation((_: string, init?: RequestInit) => init?.method === 'POST' ? new Promise<Response>(resolve => { arrived = resolve; }) : Promise.resolve(json(page())));
  fireEvent.change(input, { target: { files: [file('a.png')] } });
  fireEvent.submit(input.closest('form')!);
  await waitFor(() => expect(fetcher.mock.calls.some(call => call[1]?.method === 'POST')).toBe(true));
  fireEvent.click(screen.getByRole('link', { name: 'app.designcheck.back' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/design-check'));
  arrived(json({ outcome: 'DONE', notice: 'version sent', id: 'c2', listingId: null }));
  await new Promise(resolve => setTimeout(resolve, 20));
  expect(screen.getByTestId('where').textContent).toBe('/design-check');
});

it('sends a new version of a design and goes to its page', async () => {
  const two = [{ id: 'c2', label: 'Bản 2' }, { id: 'c1', label: 'Bản 1' }];
  const { fetcher } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1?level=FIX', (path, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'version sent', id: 'c2', listingId: null })
      : path.endsWith('/c2') ? json(page({ id: 'c2', handoff: handed({ label: 'Bản 2', versions: two, canRevise: true }) }))
        : json(page({ level: 'FIX', levelLabel: 'Cần sửa ngay', typedText: 'HAPPY', handoff: handed({ state: 'RETURNED', line: 'Mai gửi trả', note: 'Chữ bị cắt', canRevise: true }) })));
  const fold = (await screen.findByText('app.designcheck.revise.heading')).closest('details') as HTMLDetailsElement;
  expect(fold.open).toBe(true);
  expect(screen.getByText('Chữ bị cắt').tagName).toBe('BLOCKQUOTE');
  const send = screen.getByRole('button', { name: 'app.designcheck.upload.submit' }) as HTMLButtonElement;
  expect(send.disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('app.designcheck.revise.file'), { target: { files: [file('secret name.png')] } });
  expect(send.disabled).toBe(false);
  fireEvent.submit(send.closest('form')!);
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/design-check/c2'));
  expect(screen.getByTestId('search').textContent).toBe('?level=FIX');
  const body = fetcher.mock.calls.find(call => String(call[0]).endsWith('/design-checks/c1/versions'))?.[1]?.body as FormData;
  expect([body.get('text'), (body.get('file') as File).name]).toEqual(['HAPPY', 'design']);
  expect(await screen.findByRole('heading', { level: 1, name: 'Spring mug · Bản 2' })).toBeDefined();
  expect(screen.getByRole('link', { name: 'Bản 2' }).getAttribute('aria-current')).toBe('page');
  expect(screen.getByRole('link', { name: 'Bản 1' }).getAttribute('href')).toBe('/design-check/c1?level=FIX');
});

it('says why a new version was not taken and keeps what was typed', async () => {
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', (_, init) =>
    init?.method === 'POST' ? json({ outcome: 'REJECTED', notice: 'Hãy lấy lại trước', id: null, listingId: null }) : json(page({ handoff: handed({ canRevise: true }) })));
  const text = await screen.findByLabelText('app.designcheck.upload.text') as HTMLTextAreaElement;
  fireEvent.change(text, { target: { value: 'NEW WORDS' } });
  fireEvent.change(screen.getByLabelText('app.designcheck.revise.file'), { target: { files: [file('a.png')] } });
  fireEvent.submit(text.closest('form')!);
  expect((await screen.findByRole('alert')).textContent).toBe('Hãy lấy lại trước');
  expect(text.value).toBe('NEW WORDS');
  expect(screen.getByTestId('where').textContent).toBe('/design-check/c1');
});

it('tells a seller with an older version that a newer one is being made, and leads nowhere', async () => {
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page({ canRecheck: false,
    handoff: handed({ newest: false, state: 'USED', line: 'Mai giao cho bạn', versions: [{ id: 'c1', label: 'Bản 1' }] }) })));
  expect(await screen.findByText('app.designcheck.old.seller')).toBeDefined();
  expect(screen.queryByText('app.designcheck.old')).toBeNull();
  expect(screen.queryByRole('link', { name: 'app.designcheck.old.open' })).toBeNull();
});

it('leads from an older version to the newest and offers nothing on it', async () => {
  const { container } = show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page({ canRecheck: false,
    handoff: handed({ newest: false, versions: [{ id: 'c2', label: 'Bản 2' }, { id: 'c1', label: 'Bản 1' }], steps: ['Bản 1: Mai gửi, 22/12/2026', 'Bản 2: Mai gửi, 23/12/2026'] }) })));
  expect((await screen.findByRole('link', { name: 'app.designcheck.old.open' })).getAttribute('href')).toBe('/design-check/c2');
  expect(screen.queryByRole('button')).toBeNull();
  expect(screen.getByText('app.designcheck.history').closest('details')?.querySelectorAll('li')).toHaveLength(2);
  expect((await axe(container)).violations).toEqual([]);
});

it('gives the seller a listing to make, a listing to attach to and the way back with a note', async () => {
  const { fetcher, container } = show(<><DesignCheckResult t={t} csrf="token" /></>, '/design-check/c1', (path, init) =>
    init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'went back', id: 'c1', listingId: null }) : path.endsWith('/design-checks') ? json(list())
      : json(page({ canRecheck: false, canAttach: true, tasks: [{ ...words(1, 'Brin', 'WATCH'), keep: keep({ reason: 'An old word', by: 'mai, 23/12' }) }],
        handoff: handed({ state: 'GIVEN', line: 'Mai giao cho bạn', confirmed: 'Người xác nhận, máy chưa đọc: Mai', canReturn: true, canCreate: true }) })));
  expect((await screen.findByRole('link', { name: 'app.designcheck.create' })).getAttribute('href')).toBe('/listings/new?design=c1');
  expect(screen.getByLabelText('app.designcheck.attach.sku')).toBeDefined();
  expect(screen.getByText('Người xác nhận, máy chưa đọc: Mai')).toBeDefined();
  expect(screen.getByText(/An old word/)).toBeDefined();
  expect(screen.queryByRole('button', { name: /^app\.designcheck\.keep\.change/ })).toBeNull();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.change(screen.getByLabelText('app.designcheck.return.note'), { target: { value: 'Chữ bị cắt' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.return.submit' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/design-check'));
  expect(sentTo(fetcher, '/design-checks/c1/return')).toEqual([{ note: 'Chữ bị cắt' }]);
});

it('shows a seller who has to give the design back only that', async () => {
  show(<DesignCheckResult t={t} csrf="token" />, '/design-check/c1', () => json(page({ level: 'FIX', levelLabel: 'Cần sửa ngay', canRecheck: false,
    handoff: handed({ state: 'GIVEN', line: 'Mai giao cho bạn', left: 'Hãy gửi trả cho designer.', canReturn: true }) })));
  expect(await screen.findByText('Hãy gửi trả cho designer.')).toBeDefined();
  expect(screen.queryByRole('link', { name: 'app.designcheck.create' })).toBeNull();
  expect(screen.queryByLabelText('app.designcheck.attach.sku')).toBeNull();
  expect(screen.getByRole('button', { name: 'app.designcheck.return.submit' })).toBeDefined();
});

it('is the list of the designs a seller was given for whoever sends none', async () => {
  const received = { ...row('c1', 'Spring mug', 'RECEIVED', 'Dùng cho listing'), version: 'Bản 2' };
  const answer = list({ projects: [], canUpload: false, items: [received], filters: [filter('RECEIVED', 'Mới được giao', 1), filter('USED', 'Đã dùng', 0), filter('ALL', 'Tất cả', 1)] });
  const { container } = show(<DesignCheckScreen t={t} csrf="token" />, '/design-check?level=RECEIVED', () => json(answer));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.nav.designs_given' })).toBeDefined();
  expect(screen.getByText('app.designcheck.sub.given')).toBeDefined();
  expect(screen.queryByText('app.designcheck.upload.none')).toBeNull();
  expect(screen.getByRole('tab', { name: 'Mới được giao 1' }).getAttribute('aria-selected')).toBe('true');
  expect(screen.getByText(/Bản 2/)).toBeDefined();
  expect(screen.getByRole('link', { name: 'Dùng cho listing: Spring mug' }).getAttribute('href')).toBe('/design-check/c1?level=RECEIVED');
  expect((await axe(container)).violations).toEqual([]);
  cleanup();
  // a choice this person does not have shows everything
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check?level=ANSWER', () => json(answer));
  expect((await screen.findByRole('tab', { name: 'Tất cả 1' })).getAttribute('aria-selected')).toBe('true');
  cleanup();
  show(<DesignCheckScreen t={t} csrf="token" />, '/design-check', () => json({ ...answer, items: [] }));
  expect(await screen.findByText('app.designcheck.list.empty.given')).toBeDefined();
});

const given = (extra: object = {}) => ({ count: 1, label: 'Thiết kế mới được giao (1)', items: [{ id: 'c1', name: 'Spring mug', level: 'OK', levelLabel: 'Ổn',
  line: 'Mai giao cho bạn, 23/12/2026 10:00', canUse: true }], ...extra });

it('shows a seller on "Listing" the designs that are new for them, with a listing to make or to attach to', async () => {
  let used = false;
  const { fetcher, container } = show(<DesignsGivenLine t={t} csrf="token" />, '/listings', (path, init) => {
    if (init?.method === 'POST') {
      used = true;
      return json({ outcome: 'DONE', notice: 'attached', id: 'c1', listingId: 'l1' });
    }
    if (path.includes('/listings?')) return json({ items: [{ listingId: 'l1', sku: 'DC-2', account: 'Alpha Shop', marketplace: 'ETSY' }] });
    return json(used ? given({ count: 0, label: '', items: [] }) : given());
  });
  expect(await screen.findByRole('heading', { level: 2, name: 'Thiết kế mới được giao (1)' })).toBeDefined();
  expect(container.querySelector('img')?.getAttribute('src')).toBe('/app-api/design-checks/c1/small');
  expect(screen.getByRole('link', { name: 'app.designcheck.create: Spring mug' }).getAttribute('href')).toBe('/listings/new?design=c1');
  expect(screen.getByRole('link', { name: 'app.designcheck.given.open: Spring mug' }).getAttribute('href')).toBe('/design-check/c1');
  expect(screen.queryByRole('link', { name: 'app.designcheck.given.all' })).toBeNull();
  const existing = screen.getByRole('button', { name: 'app.designcheck.existing: Spring mug' });
  expect(existing.getAttribute('aria-expanded')).toBe('false');
  fireEvent.click(existing);
  expect(existing.getAttribute('aria-expanded')).toBe('true');
  fireEvent.change(screen.getByLabelText('app.designcheck.attach.sku'), { target: { value: 'DC-2' } });
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: 'app.designcheck.attach.find' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.designcheck.attach.submit' }));
  // the design is used, so its line goes; what happened stays to be read
  expect((await screen.findByText('attached')).getAttribute('role')).toBe('status');
  await waitFor(() => expect(screen.queryByRole('heading', { level: 2 })).toBeNull());
  expect(sentTo(fetcher, '/design-checks/c1/attach')).toEqual([{ listingId: 'l1' }]);
});

it('draws nothing on "Listing" without a design or when the request fails, and only the way back for one that needs fixing', async () => {
  const none = show(<DesignsGivenLine t={t} csrf="token" />, '/listings', () => json(given({ count: 0, label: '', items: [] })));
  await waitFor(() => expect(none.fetcher).toHaveBeenCalled());
  expect(none.container.querySelector('section')).toBeNull();
  cleanup();
  const failed = show(<DesignsGivenLine t={t} csrf="token" />, '/listings', () => json({}, 500));
  await waitFor(() => expect(failed.fetcher).toHaveBeenCalled());
  expect(failed.container.querySelector('section')).toBeNull();
  cleanup();
  show(<DesignsGivenLine t={t} csrf="token" />, '/listings', () => json(given({ count: 5, items: [{ ...given().items[0], level: 'FIX', levelLabel: 'Cần sửa ngay', canUse: false }] })));
  expect(await screen.findByRole('link', { name: 'app.designcheck.given.open: Spring mug' })).toBeDefined();
  expect(screen.queryByRole('link', { name: /^app\.designcheck\.create/ })).toBeNull();
  expect(screen.queryByRole('button')).toBeNull();
  expect(screen.getByRole('link', { name: 'app.designcheck.given.all' }).getAttribute('href')).toBe('/design-check');
});
