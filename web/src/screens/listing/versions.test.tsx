import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import HistoryScreen from './versions';
import ImagesScreen from './images';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });

function Where() {
  const location = useLocation();
  return <output data-testid="where">{location.pathname + location.search + '|' + ((location.state as { notice?: string } | null)?.notice ?? '')}</output>;
}

function show(element: ReactElement, path: string, answer: (path: string, init?: RequestInit) => Response | Promise<Response>) {
  // the head above the pictures also reads the listing itself, for the tabs the person may open and the rows of its set; what is left to do has its own test (causes.test.tsx)
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => String(input).endsWith('/causes') ? json({}, 404) : String(input).endsWith('/listings/l')
    ? json({ id: 'l', can: {}, rows: [{ id: 'l', sku: 'ETSY-1', parent: true, name: '' }] }) : answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <Routes>
      <Route path="/listings/:id/history" element={element} />
      <Route path="/listings/:id/images" element={element} />
      <Route path="/listings/:id" element={<p>the listing</p>} />
    </Routes><Where /></MemoryRouter></QueryClientProvider>) };
}

const posted = (fetcher: ReturnType<typeof show>['fetcher'], ending: string) =>
  fetcher.mock.calls.filter(entry => String(entry[0]).endsWith(ending) && (entry[1] as RequestInit | undefined)?.method === 'POST').at(-1);

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

// ---------------------------------------------------------------- history of a listing

const version = (number: number, current = false, restorable = true) => ({ version: number, kind: 'Edit', status: 'Draft', by: 'seller@example.test', when: '01/12/2026 10:00', current, restorable, run: null as string | null });
const single = (extra: object = {}) => ({
  id: 'l', kind: 'SINGLE', sku: 'ETSY-1', keep: 50, current: 3, canRestore: true, versions: [version(3, true, false), version(2), version(1)], from: 2, to: 3,
  compare: false, unknown: false, changes: [], saves: [], open: null, children: [], ...extra,
});

it('lists the versions of a listing, marks the current one and compares two of them', async () => {
  const { fetcher, container } = show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history', () => json(single()));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.history.heading' })).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  // the current version cannot be restored
  expect(screen.getAllByRole('button', { name: 'app.history.restore.aria' })).toHaveLength(2);
  expect(screen.getByText('app.history.current')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.history.compare' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toContain('?from=2&to=3'));
  await waitFor(() => expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/history?from=2&to=3'))).toBe(true));
});

it('links a version that a bulk fix wrote to the page of the run', async () => {
  show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history', () => json(single({ versions: [{ ...version(3, true, false), run: 'r9' }, version(2), version(1)] })));
  const link = await screen.findByRole('link', { name: 'app.history.bulkrun' });
  expect(link.getAttribute('href')).toBe('/listings/bulk-fix/runs/r9');
});

it('shows what differs between two versions, and says when a version is no longer kept', async () => {
  show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history?from=1&to=3', () => json(single({
    compare: true, from: 1, to: 3, changes: [{ header: 'title', target: 'Title', before: 'Blue mug', after: null }],
  })));
  expect(await screen.findByText('Blue mug')).toBeDefined();
  // a cell that was empty is said, not left blank
  expect(screen.getByText('app.history.empty.value')).toBeDefined();
  cleanup();
  show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history?from=99', () => json(single({ unknown: true })));
  expect(await screen.findByRole('alert')).toBeDefined();
  expect(screen.getByText('app.history.unknown')).toBeDefined();
});

it('puts a version back as a new one and goes to the listing with what the server said', async () => {
  const { fetcher } = show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'DONE', notice: 'Restored as a new version.' }) : json(single()));
  fireEvent.click((await screen.findAllByRole('button', { name: 'app.history.restore.aria' }))[1]);
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/l|Restored as a new version.'));
  const call = posted(fetcher, '/restore');
  expect(JSON.parse(String((call?.[1] as RequestInit).body))).toEqual({ version: 1, expected: 3 });
  expect(new Headers((call?.[1] as RequestInit).headers).get('X-XSRF-TOKEN')).toBe('token');
});

it('stays on the history and says so when somebody saved meanwhile', async () => {
  show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'CONFLICT', notice: 'Somebody saved this listing meanwhile.' }) : json(single()));
  fireEvent.click((await screen.findAllByRole('button', { name: 'app.history.restore.aria' }))[0]);
  expect((await screen.findByRole('alert')).textContent).toBe('Somebody saved this listing meanwhile.');
  expect(screen.getByTestId('where').textContent).toBe('/listings/l/history|');
});

it('offers no restore to a person who may not change the listing', async () => {
  show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history', () => json(single({ canRestore: false, versions: [version(3, true, false), version(2, false, false)] })));
  await screen.findByRole('table');
  expect(screen.queryByRole('button', { name: 'app.history.restore.aria' })).toBeNull();
});

it('says the listing is not there for a listing the person may not see', async () => {
  show(<HistoryScreen t={t} csrf="token" />, '/listings/l/history', () => json({}, 404));
  expect(await screen.findByText('app.listing.missing')).toBeDefined();
});

// ---------------------------------------------------------------- history of a set

const save = (id: string, changed: number) => ({ id, kind: 'Saved', detail: null, by: 'seller@example.test', when: '01/12/2026 10:00', changed, unchanged: 2 });
const set = (extra: object = {}) => ({
  id: 'p', kind: 'SET', sku: 'MUG-P', keep: 50, current: 0, canRestore: false, versions: [], from: 0, to: 0, compare: false, unknown: false, changes: [],
  saves: [save('s1', 1), save('s2', 2)], open: null, children: [], ...extra,
});

it('lists the saves of a set and opens one to read what it wrote to each child', async () => {
  const { fetcher } = show(<HistoryScreen t={t} csrf="token" />, '/listings/p/history', (path) => json(path.includes('save=s2') ? set({
    open: 's2', children: [
      { id: 'c1', sku: 'MUG-P-01', kind: 'Edit', status: 'Draft', gone: false, changes: [{ header: 'item_name', target: 'Title', before: 'Old', after: 'New name' }] },
      { id: 'c2', sku: 'MUG-P-02', kind: 'Edit', status: null, gone: true, changes: [] },
    ],
  }) : set()));
  expect(await screen.findAllByRole('button', { name: 'app.history.open' })).toHaveLength(2);
  fireEvent.click(screen.getAllByRole('button', { name: 'app.history.open' })[1]);
  expect(await screen.findByText('New name')).toBeDefined();
  expect(screen.getByText('app.history.set.gone.child')).toBeDefined();
  expect(screen.getByTestId('where').textContent).toContain('?save=s2');
  expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/history?save=s2'))).toBe(true);
});

it('says there are no saves yet for a set that was never saved', async () => {
  show(<HistoryScreen t={t} csrf="token" />, '/listings/p/history', () => json(set({ saves: [] })));
  expect(await screen.findByText('app.history.set.empty.title')).toBeDefined();
});

// ---------------------------------------------------------------- images

/** The page of a set as the pictures tab reads it: a parent and two children, one of them named by its SKU alone. */
const family = { id: 'p', sku: 'MUG-P', title: 'Plain mug', header: null, can: { images: true, preview: true },
  rows: [{ id: 'p', sku: 'MUG-P', parent: true, name: '' }, { id: 'c1', sku: 'MUG-P-01', parent: false, name: 'Red / S' }, { id: 'c2', sku: 'MUG-P-02', parent: false, name: '' }] };

const image = (id: string, kind: string) => ({ id, kind, kindLabel: kind === 'DESIGN' ? 'Design' : 'Mockup', mime: 'image/png', width: 30, height: 20, kilobytes: 1, marks: [] as object[],
  text: { status: 'EMPTY', statusLabel: 'No text', canReread: false, lines: [] as object[], checked: true, findings: [] as object[] } });
const images = (extra: object = {}) => ({ id: 'l', sku: 'ETSY-1', canEdit: true, canAdd: true, max: 2, maxMegabytes: 10, maxMegapixels: 25, items: [image('a1', 'DESIGN')], ...extra });

it('lists the pictures of a listing and shows each one from the server', async () => {
  const { container } = show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', () => json(images()));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.images.heading' })).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  const shown = screen.getByRole('img', { name: 'app.images.alt' });
  expect(shown.getAttribute('src')).toBe('/app-api/listings/l/images/a1/file');
  expect(screen.getByText('Design')).toBeDefined();
});

it('stands at the pictures the whole set shares, and at those of the child a person chooses', async () => {
  const of = (id: string) => images({ id, sku: id, max: 20, items: id === 'p' ? [image('a1', 'MOCKUP')] : [image('b1', 'DESIGN')] });
  const { fetcher, container } = show(<ImagesScreen t={t} csrf="token" />, '/listings/p/images', (path, init) => init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'Done.' })
    : json(path.endsWith('/listings/p') ? family : of(path.split('/')[3])));
  const chooser = await screen.findByRole<HTMLSelectElement>('combobox', { name: 'app.images.row' });
  expect([...chooser.options].map(option => option.text)).toEqual(['app.images.row.shared', 'Red / S · MUG-P-01', 'MUG-P-02']);
  expect(chooser.value).toBe('p');
  expect(screen.getByRole('img', { name: 'app.images.alt' }).getAttribute('src')).toBe('/app-api/listings/p/images/a1/file');
  expect(screen.queryByText('app.images.row.borrows')).toBeNull();
  expect((await axe(container)).violations).toEqual([]);

  chooser.focus();
  fireEvent.change(chooser, { target: { value: 'c1' } });
  await waitFor(() => expect(screen.getByRole('img', { name: 'app.images.alt' }).getAttribute('src')).toBe('/app-api/listings/c1/images/b1/file'));
  expect(screen.getByTestId('where').textContent).toBe('/listings/p/images?row=c1|');
  // it is the same chooser, so the keyboard stays on it, and the row goes along to the other tabs
  expect(document.activeElement).toBe(chooser);
  expect(screen.getByRole('link', { name: 'app.listing.tab.content' }).getAttribute('href')).toBe('/listings/p?row=c1');
  expect(screen.getByRole('link', { name: 'app.preview.tab' }).getAttribute('href')).toBe('/listings/p/preview?row=c1');
  // a design is no mockup: the preview draws this child with the pictures of the set
  expect(screen.getByText('app.images.row.borrows')).toBeDefined();
  // what is done is done to the child
  fireEvent.click(screen.getByRole('button', { name: 'app.images.delete.aria' }));
  fireEvent.click(screen.getByRole('button', { name: 'app.images.delete.confirm' }));
  expect(await screen.findByText('Done.')).toBeDefined();
  expect(String(posted(fetcher, '/delete')?.[0])).toBe('/app-api/listings/c1/images/b1/delete');
});

it('moves the address of a child to its set with the child chosen, and shows nothing of a row that is not in the set', async () => {
  const answer = (path: string) => json(path.endsWith('/listings/p') || path.endsWith('/listings/c1') ? family : images({ id: path.split('/')[3] }));
  show(<ImagesScreen t={t} csrf="token" />, '/listings/c1/images', answer);
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/p/images?row=c1|'));
  expect((await screen.findByRole<HTMLSelectElement>('combobox', { name: 'app.images.row' })).value).toBe('c1');
  cleanup();
  const { fetcher } = show(<ImagesScreen t={t} csrf="token" />, '/listings/p/images?row=other', answer);
  expect(await screen.findByText('app.listing.missing')).toBeDefined();
  expect(fetcher.mock.calls.some(call => String(call[0]).includes('/listings/other'))).toBe(false);
});

it('sends the chosen file to the server and reads the list again', async () => {
  let items = [image('a1', 'DESIGN')];
  const { fetcher, container } = show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', (path, init) => {
    if (init?.method !== 'POST') return json(images({ items }));
    items = [...items, image('a2', 'MOCKUP')];
    return json({ outcome: 'DONE', notice: 'The image was added.' });
  });
  await screen.findByRole('list', { name: 'app.images.caption' });
  const file = new File([new Uint8Array([137, 80, 78, 71])], 'mine.png', { type: 'image/png' });
  fireEvent.change(container.querySelector('input[type="file"]') as HTMLInputElement, { target: { files: [file] } });
  fireEvent.click(screen.getByRole('button', { name: 'app.images.upload.submit' }));
  expect(await screen.findByText('The image was added.')).toBeDefined();
  const call = posted(fetcher, '/images');
  const body = (call?.[1] as RequestInit).body as FormData;
  expect(body.get('kind')).toBe('MOCKUP');
  expect((body.get('file') as File).size).toBe(4);
  expect(new Headers((call?.[1] as RequestInit).headers).get('X-XSRF-TOKEN')).toBe('token');
  await waitFor(() => expect(screen.getAllByRole('img', { name: 'app.images.alt' })).toHaveLength(2));
});

it('says which row an answer is about when it comes after another row was chosen, and leaves the file of that one alone', async () => {
  let end: (response: Response) => void = () => undefined;
  const { fetcher, container } = show(<ImagesScreen t={t} csrf="token" />, '/listings/p/images?row=c1', (path, init) => init?.method === 'POST'
    ? new Promise<Response>(resolve => { end = resolve; }) : json(path.endsWith('/listings/p') ? family : images({ id: path.split('/')[3], items: [] })));
  const chooser = await screen.findByRole('combobox', { name: 'app.images.row' });
  const input = () => container.querySelector('input[type="file"]') as HTMLInputElement;
  const pick = (name: string) => fireEvent.change(input(), { target: { files: [new File(['x'], name, { type: 'image/png' })] } });
  await waitFor(() => expect(input()).not.toBeNull());
  pick('first.png');
  fireEvent.click(screen.getByRole('button', { name: 'app.images.upload.submit' }));
  await waitFor(() => expect(posted(fetcher, '/listings/c1/images')).toBeDefined());
  fireEvent.change(chooser, { target: { value: 'c2' } });
  await waitFor(() => expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/listings/c2/images'))).toBe(true));
  pick('second.png');
  const reads = () => fetcher.mock.calls.filter(call => String(call[0]).endsWith('/listings/c1/images') && !call[1]?.method).length;
  const before = reads();
  end(json({ outcome: 'DONE', notice: 'Added.' }));
  expect(await screen.findByText('MUG-P-01: Added.')).toBeDefined();
  // the pictures of the first row are read again when it is chosen, and the file for the second is still there to send
  fireEvent.click(screen.getByRole('button', { name: 'app.images.upload.submit' }));
  await waitFor(() => expect(posted(fetcher, '/listings/c2/images')).toBeDefined());
  expect(((posted(fetcher, '/listings/c2/images')?.[1] as RequestInit).body as FormData).get('file')).toHaveProperty('name', 'second.png');
  end(json({ outcome: 'DONE', notice: 'Added.' }));
  expect(await screen.findByText('Added.')).toBeDefined();
  fireEvent.change(chooser, { target: { value: 'c1' } });
  await waitFor(() => expect(reads()).toBeGreaterThan(before));
});

it('asks for a file before it sends anything, and says what the server refused', async () => {
  const { fetcher, container } = show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'REJECTED', notice: 'Only a readable PNG or JPEG is accepted.' }) : json(images()));
  await screen.findByRole('list', { name: 'app.images.caption' });
  fireEvent.click(screen.getByRole('button', { name: 'app.images.upload.submit' }));
  expect((await screen.findByRole('alert')).textContent).toBe('app.images.pick');
  expect(posted(fetcher, '/images')).toBeUndefined();
  fireEvent.change(container.querySelector('input[type="file"]') as HTMLInputElement, { target: { files: [new File(['x'], 'a.png', { type: 'image/png' })] } });
  fireEvent.click(screen.getByRole('button', { name: 'app.images.upload.submit' }));
  await waitFor(() => expect(screen.getByRole('alert').textContent).toBe('Only a readable PNG or JPEG is accepted.'));
});

it('removes a picture only after a second click', async () => {
  const { fetcher } = show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'DONE', notice: 'The image was removed.' }) : json(images()));
  fireEvent.click(await screen.findByRole('button', { name: 'app.images.delete.aria' }));
  expect(posted(fetcher, '/delete')).toBeUndefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.images.delete.confirm' }));
  expect(await screen.findByText('The image was removed.')).toBeDefined();
  expect(String(posted(fetcher, '/delete')?.[0])).toBe('/app-api/listings/l/images/a1/delete');
});

it('offers neither the upload nor the removal to a person who may only look, and says when the listing is full', async () => {
  show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', () => json(images({ canEdit: false, canAdd: false })));
  await screen.findByRole('list', { name: 'app.images.caption' });
  expect(screen.queryByRole('button', { name: 'app.images.upload.submit' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'app.images.upload.open' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'app.images.delete.aria' })).toBeNull();
  expect(screen.getByText('app.images.readonly')).toBeDefined();
  cleanup();
  show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', () => json(images({ canAdd: false })));
  expect(await screen.findByText('app.images.full')).toBeDefined();
});

it('records a takedown of the listing with its design and says which picture is like one', async () => {
  const takedowns = { canRecord: true, marketplace: 'ETSY', today: '2026-12-22', noteMax: 300, reasons: [{ code: 'TRADEMARK', label: 'Trademark' }], entries: [] };
  const taken = { level: 'WATCH', levelLabel: 'Nên xem', message: 'Gần giống thiết kế đã bị gỡ ngày 20/12/2026', href: '/listings/other' };
  const { fetcher } = show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'DONE', notice: 'Recorded.' }) : json(images({ takedowns, items: [{ ...image('a1', 'DESIGN'), takenDown: taken },
      { ...image('a2', 'MOCKUP'), elsewhere: 'Ảnh này đang có ở 3 listing khác' }] })));
  expect(await screen.findByText('Gần giống thiết kế đã bị gỡ ngày 20/12/2026')).toBeDefined();
  expect(screen.getByRole('link', { name: 'app.takedown.open' }).getAttribute('href')).toBe('/listings/other');
  expect((screen.getByRole('checkbox', { name: /Ảnh này đang có ở 3 listing khác$/ }) as HTMLInputElement).checked).toBe(false);
  fireEvent.change(screen.getByLabelText('app.takedown.reason'), { target: { value: 'TRADEMARK' } });
  fireEvent.change(screen.getByLabelText('app.takedown.date'), { target: { value: '2026-12-20' } });
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(await screen.findByText('Recorded.')).toBeDefined();
  const call = posted(fetcher, '/takedowns');
  expect(String(call?.[0])).toBe('/app-api/listings/l/takedowns');
  expect(JSON.parse(String((call?.[1] as RequestInit).body))).toMatchObject({ pictures: ['a1'] });
});

it('the images screen asks about an AI person on an Amazon listing and shows the finding', async () => {
  const picture = { ...image('a1', 'MOCKUP'), containsAiPerson: null,
    aiFinding: { reason: 'ai_media_check_people', level: 'WARNING', levelLabel: 'Look', message: 'Is a person made by AI?' } };
  show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', () => json(images({ aiDeclaration: true, items: [picture] })));
  expect(await screen.findByText('Is a person made by AI?')).toBeTruthy();
  expect(screen.getAllByRole('combobox', { name: 'app.images.ai.label' }).length).toBeGreaterThan(0);
});

const read = (extra: object) => ({ ...image('a1', 'MOCKUP'), text: { ...image('a1', 'MOCKUP').text, ...extra } });

it.each([
  ['DONE', 'Text read'], ['EMPTY', 'No text'], ['INCOMPLETE', 'Not read in full'], ['FAILED', 'Could not read'], ['OFF', 'Reading is off'],
])('says of a picture that its text is %s', async (status, statusLabel) => {
  show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', () => json(images({ items: [read({ status, statusLabel })] })));
  expect(await screen.findByText(statusLabel)).toBeTruthy();
  expect(screen.queryByText('app.images.text.caveat')).toBeNull();
  expect(screen.queryByRole('button', { name: 'app.images.text.reread.aria' })).toBeNull();
});

it('shows the text read from a picture with what was found in it, and reads it again on request', async () => {
  const picture = read({ status: 'DONE', statusLabel: 'Text read', canReread: true, lines: [{ text: 'ZORVEX', unsure: true }],
    findings: [{ severity: 'severe', level: 'Fix now', message: 'Matches a mark', source: 'Picture', mark: 'zorvex' }] });
  const { fetcher, container } = show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images',
    (path, init) => init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'Read again.' }) : json(images({ items: [picture] })));
  expect(await screen.findByText('ZORVEX')).toBeTruthy();
  expect(screen.getByText('app.images.text.caveat')).toBeTruthy();
  expect(screen.getByText('Matches a mark')).toBeTruthy();
  expect(screen.getByText('Fix now')).toBeTruthy();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: 'app.images.text.reread.aria' }));
  expect(await screen.findByText('Read again.')).toBeTruthy();
  expect(posted(fetcher, '/images/a1/read')).toBeDefined();
});

it('puts the numbers of what was found on the picture, the text first and the things seen after it', async () => {
  const thing = { code: 'smartphone', name: 'điện thoại', headline: 'Có thể có điện thoại', level: 'WATCH', levelLabel: 'Nên xem', canAnswer: true, answered: false, answeredBy: null,
    answeredAt: null, fix: 'draw another', questions: [{ code: 'apple_logo', text: 'Apple logo?', answer: null }], number: 2 };
  const picture = { ...read({ status: 'DONE', lines: [{ text: 'ZORVEX', unsure: false }],
    findings: [{ severity: 'severe', level: 'Fix now', message: 'Matches a mark', source: 'Picture', mark: 'zorvex', number: 1 },
      { severity: 'note', level: 'Note', message: 'Only noted', source: 'Picture', mark: 'mug', number: null }] }),
  objects: { status: 'DONE', level: 'WATCH', levelLabel: 'Nên xem', note: 'guess only', pending: false, canLookAgain: false, objects: [thing] },
  marks: [{ number: 1, level: 'FIX', label: '1: zorvex, Fix now', left: 3, top: 2, right: 15, bottom: 6 }, { number: 2, level: 'WATCH', label: '2: điện thoại', left: 0, top: 10, right: 30, bottom: 20 }] };
  const { container } = show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', () => json(images({ items: [picture, image('a2', 'MOCKUP')] })));
  const first = await screen.findByRole('link', { name: '1: zorvex, Fix now' });
  // the way to the full size stays, and only the picture with something found is drawn in its own shape
  expect(screen.getAllByRole('link', { name: 'app.images.open' }).map(link => link.getAttribute('href'))).toEqual(['/app-api/listings/l/images/a1/file', '/app-api/listings/l/images/a2/file']);
  expect(container.querySelectorAll('.marked-picture')).toHaveLength(1);
  expect(container.querySelectorAll('li[data-marked]')).toHaveLength(1);
  fireEvent.click(first);
  expect(document.activeElement?.textContent).toContain('Matches a mark');
  fireEvent.click(screen.getByRole('link', { name: '2: điện thoại' }));
  expect(document.activeElement?.textContent).toContain('Có thể có điện thoại');
  expect((await axe(container)).violations).toEqual([]);
});

it('says why the text read before has no numbers', async () => {
  show(<ImagesScreen t={t} csrf="token" />, '/listings/l/images', () => json(images({ items: [read({ status: 'DONE', canReread: true, unplaced: 'read it again' })] })));
  expect(await screen.findByText('read it again')).toBeTruthy();
});
