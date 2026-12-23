import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import CloneScreen from './clone';
import CreateScreen from './create';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });

function Where() {
  const location = useLocation();
  return <output data-testid="where">{location.pathname + location.search + '|' + ((location.state as { notice?: string } | null)?.notice ?? '')}</output>;
}

function show(element: ReactElement, path: string, answer: (path: string, init?: RequestInit) => Response) {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <Routes>
      <Route path="/listings/new" element={element} />
      <Route path="/listings/clone" element={element} />
      <Route path="/listings/:id" element={<p>the listing</p>} />
      <Route path="/listings" element={<p>the list</p>} />
    </Routes><Where /></MemoryRouter></QueryClientProvider>) };
}

const posted = (fetcher: ReturnType<typeof show>['fetcher'], ending: string) => {
  const call = fetcher.mock.calls.filter(entry => String(entry[0]).endsWith(ending) && (entry[1] as RequestInit | undefined)?.method === 'POST').at(-1);
  return call ? JSON.parse(String((call[1] as RequestInit).body)) : null;
};

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

// ---------------------------------------------------------------- a new listing

const form = (extra: object = {}) => ({
  accounts: [], account: { code: 'a1', label: 'Alpha Shop' }, marketplace: 'Etsy', skuPattern: false, problem: null,
  fields: [{ key: 'sku', header: 'SKU', target: 'SKU', multiline: false }, { key: 'description', header: 'Description', target: 'Description', multiline: true }],
  extra: [{ key: 'extra:note', header: 'note', target: '', multiline: false }], ...extra,
});

it('asks for the seller account first and links to the form of each', async () => {
  show(<CreateScreen t={t} csrf="token" />, '/listings/new', () => json({ accounts: [{ code: 'a1', label: 'Alpha Shop' }], account: null, marketplace: null, fields: [], extra: [], skuPattern: false, problem: null }));
  const link = await screen.findByRole('link', { name: 'Alpha Shop' });
  expect(link.getAttribute('href')).toBe('/listings/new?account=a1');
});

it('says there is no account to create in', async () => {
  show(<CreateScreen t={t} csrf="token" />, '/listings/new', () => json({ accounts: [], account: null, marketplace: null, fields: [], extra: [], skuPattern: false, problem: null }));
  expect(await screen.findByText('app.new.none')).toBeDefined();
});

it('sends what is typed and opens the listing that was made', async () => {
  const { fetcher, container } = show(<CreateScreen t={t} csrf="token" />, '/listings/new?account=a1', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'DONE', notice: 'The listing was created as a draft.', open: 'l9', account: 'a1', count: 1 }) : json(form()));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.new.title' })).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.change(screen.getByLabelText(/SKU/), { target: { value: 'NEW-1' } });
  fireEvent.change(screen.getByLabelText(/Description/), { target: { value: 'Plain.' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.new.create' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/l9|The listing was created as a draft.'));
  expect(posted(fetcher, '/listings/new')).toEqual({ account: 'a1', values: { sku: 'NEW-1', description: 'Plain.' } });
});

it('stays on the form and says why when the server refuses', async () => {
  show(<CreateScreen t={t} csrf="token" />, '/listings/new?account=a1', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'REJECTED', notice: 'This account already has a listing with this SKU.', open: null, account: null, count: 0 }) : json(form()));
  fireEvent.click(await screen.findByRole('button', { name: 'app.new.create' }));
  expect((await screen.findByRole('alert')).textContent).toBe('This account already has a listing with this SKU.');
  expect(screen.getByTestId('where').textContent).toBe('/listings/new?account=a1|');
});

it('shows the problem of an account that cannot be used and no form', async () => {
  show(<CreateScreen t={t} csrf="token" />, '/listings/new?account=a1', () => json(form({ problem: 'This seller account is turned off.', fields: [], extra: [] })));
  expect((await screen.findByRole('alert')).textContent).toBe('This seller account is turned off.');
  expect(screen.queryByRole('button', { name: 'app.new.create' })).toBeNull();
});

it('makes the listing of a design: only the accounts of its project, and its id goes with what is typed', async () => {
  const design = { id: 'c1', name: 'Spring mug' };
  // two accounts to choose from: the design stays in the address
  const two = show(<CreateScreen t={t} csrf="token" />, '/listings/new?design=c1', () => json(form({ account: null, marketplace: null, fields: [], extra: [], design,
    accounts: [{ code: 'a1', label: 'Alpha Shop' }, { code: 'a2', label: 'Alpha Two' }] })));
  expect((await screen.findByRole('link', { name: 'Alpha Two' })).getAttribute('href')).toBe('/listings/new?account=a2&design=c1');
  expect(String(two.fetcher.mock.calls[0][0])).toBe('/app-api/listings/new?design=c1');
  expect(screen.getByText('app.new.design')).toBeDefined();
  cleanup();
  // the only one was chosen by the server, so the address has none
  const { fetcher } = show(<CreateScreen t={t} csrf="token" />, '/listings/new?design=c1', (_, init) => init?.method === 'POST'
    ? json({ outcome: 'DONE', notice: 'With the design.', open: 'l9', account: 'a1', count: 1 }) : json(form({ design })));
  fireEvent.change(await screen.findByLabelText(/SKU/), { target: { value: 'NEW-1' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.new.create' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/l9|With the design.'));
  expect(posted(fetcher, '/listings/new')).toEqual({ account: 'a1', values: { sku: 'NEW-1' }, design: 'c1' });
});

it('says why no listing can be made of a design and leads back to it', async () => {
  const { container } = show(<CreateScreen t={t} csrf="token" />, '/listings/new?design=c1', () => json(form({ account: null, marketplace: null, fields: [], extra: [],
    problem: 'Hãy gửi trả cho designer.', design: { id: 'c1', name: 'Spring mug' } })));
  expect((await screen.findByRole('alert')).textContent).toBe('Hãy gửi trả cho designer.');
  expect(screen.getByRole('link', { name: 'Spring mug' }).getAttribute('href')).toBe('/design-check/c1');
  expect(screen.queryByText('app.new.none')).toBeNull();
  expect((await axe(container)).violations).toEqual([]);
});

// ---------------------------------------------------------------- clone

const item = (id: string, sku: string, newSku: string, problems: string[] = []) => ({ id, sku, newSku, title: 'A mug', role: 'Parent', problems, parent: null });
const preview = (extra: object = {}) => ({
  source: 'Alpha', target: { code: 'a1', label: 'Alpha' }, targets: [{ code: 'a1', label: 'Alpha' }, { code: 'a2', label: 'Beta' }], sameAccount: true, amazon: true,
  projectSku: false, skuMode: 'pattern', canWrite: true, max: 500, pairs: 12, customizations: 0, items: [item('i1', 'MUG-1', 'CP-MUG-1')], unmapped: [], free: [], notices: [], problems: [], ...extra,
});

it('previews the clone from the server and writes only after it was seen', async () => {
  const { fetcher, container } = show(<CloneScreen t={t} csrf="token" />, '/listings/clone?ids=i1', path => {
    if (path.endsWith('/clone/preview')) return json(preview());
    return json({ outcome: 'DONE', notice: 'Cloned 1 listings as drafts.', open: 'n1', account: 'a1', count: 1 });
  });
  expect(await screen.findByText('CP-MUG-1')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  expect(posted(fetcher, '/clone/preview')).toMatchObject({ ids: ['i1'], family: false, skuMode: '' });
  fireEvent.click(screen.getByRole('button', { name: 'app.clone.commit' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/n1|Cloned 1 listings as drafts.'));
  expect(posted(fetcher, '/clone')).toMatchObject({ ids: ['i1'], target: '' });
});

it('cannot clone while a problem stands or while the preview is out of date', async () => {
  const { fetcher } = show(<CloneScreen t={t} csrf="token" />, '/listings/clone?ids=i1&family=1', () => json(preview({
    canWrite: false, items: [item('i1', 'MUG-1', 'MUG-1', ['This account already has a listing with this SKU.'])] })));
  const commit = await screen.findByRole('button', { name: 'app.clone.commit' }) as HTMLButtonElement;
  expect(commit.disabled).toBe(true);
  expect(screen.getByText('This account already has a listing with this SKU.')).toBeDefined();
  expect(screen.getByText('app.clone.blocked')).toBeDefined();
  expect(posted(fetcher, '/clone/preview')).toMatchObject({ family: true });
  // a choice changed: the preview is asked again before anything is written
  fireEvent.change(screen.getAllByRole('textbox')[2], { target: { value: 'CP-' } });
  expect(screen.getByText('app.clone.stale')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.clone.refresh' }));
  await waitFor(() => expect(posted(fetcher, '/clone/preview')).toMatchObject({ prefix: 'CP-' }));
});

it('asks where each column without a partner goes and sends the choice', async () => {
  const { fetcher } = show(<CloneScreen t={t} csrf="token" />, '/listings/clone?ids=i1', () => json(preview({
    sameAccount: false, unmapped: [{ key: 'size', header: 'Size', target: '', filled: 2, chosen: '' }], free: [{ code: 'weight', label: 'Weight' }] })));
  fireEvent.change(await screen.findByLabelText('app.clone.columns.aria'), { target: { value: 'weight' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.clone.refresh' }));
  await waitFor(() => expect(posted(fetcher, '/clone/preview')).toMatchObject({ map: { size: 'weight' } }));
});

it('says when no listing was chosen', async () => {
  show(<CloneScreen t={t} csrf="token" />, '/listings/clone', () => json(preview()));
  expect(await screen.findByText('app.clone.none')).toBeDefined();
});
