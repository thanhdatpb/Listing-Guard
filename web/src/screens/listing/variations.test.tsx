import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import ChildrenScreen from './children';
import CustomizeScreen from './customize';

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
      <Route path="/listings/:id/customize" element={element} />
      <Route path="/listings/:id/add-children" element={element} />
      <Route path="/listings/:id" element={<p>the set</p>} />
    </Routes><Where /></MemoryRouter></QueryClientProvider>) };
}

const sent = (fetcher: ReturnType<typeof show>['fetcher'], ending: string) => {
  const call = fetcher.mock.calls.filter(entry => String(entry[0]).endsWith(ending) && (entry[1] as RequestInit | undefined)?.method === 'POST').at(-1);
  return call ? JSON.parse(String((call[1] as RequestInit).body)) : null;
};

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

// ---------------------------------------------------------------- Customize

const row = (id: string, sku: string, has: boolean, parent = false) => ({ id, sku, parent, has, cells: has ? [{ header: 'Surface', value: 'Front' }, { header: 'Text', value: 'Your name' }] : [] });
const customize = (extra: object = {}) => ({
  id: 'p', sku: 'MUG-P', hasTemplate: true, canApply: true, customized: 2,
  rows: [row('p', 'MUG-P', false, true), row('c1', 'MUG-P-01', true), row('c2', 'MUG-P-02', false), row('c3', 'MUG-P-03', true)], ...extra,
});

it('reads the Customize rows of a set and asks before it copies one of them', async () => {
  const { fetcher, container } = show(<CustomizeScreen t={t} csrf="token" />, '/listings/p/customize', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'CONFIRM', notice: '', sku: 'MUG-P-01', targets: 2, replaced: 1 }) : json(customize()));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.customize.title' })).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  const copy = screen.getByRole('button', { name: 'app.customize.copy' }) as HTMLButtonElement;
  // nothing is chosen: no copy
  expect(copy.disabled).toBe(true);
  // only a row that has a Customize row can be copied
  expect(screen.getAllByRole('radio', { name: 'app.customize.source.aria' })).toHaveLength(2);
  fireEvent.click(screen.getAllByRole('radio', { name: 'app.customize.source.aria' })[0]);
  fireEvent.click(screen.getByRole('radio', { name: 'app.customize.to.all' }));
  expect(copy.disabled).toBe(false);
  fireEvent.click(copy);
  expect(await screen.findByRole('alert', { name: 'app.customize.confirm.label' })).toBeDefined();
  expect(sent(fetcher, '/customize')).toEqual({ source: 'c1', to: 'all', targets: [], apply: false });
});

it('writes the copy only when it is confirmed and reads the rows again', async () => {
  let rows = customize();
  const { fetcher } = show(<CustomizeScreen t={t} csrf="token" />, '/listings/p/customize', (path, init) => {
    if (init?.method !== 'POST') return json(rows);
    const body = JSON.parse(String(init.body)) as { apply: boolean };
    if (!body.apply) return json({ outcome: 'CONFIRM', notice: '', sku: 'MUG-P-01', targets: 1, replaced: 0 });
    rows = customize({ customized: 3 });
    return json({ outcome: 'DONE', notice: 'Customize of MUG-P-01 copied: 1 rows written, 0 already the same.', sku: 'MUG-P-01', targets: 1, replaced: 0 });
  });
  await screen.findByRole('table');
  fireEvent.click(screen.getAllByRole('radio', { name: 'app.customize.source.aria' })[0]);
  fireEvent.click(screen.getAllByRole('checkbox', { name: 'app.customize.target.aria' })[0]);
  fireEvent.click(screen.getByRole('button', { name: 'app.customize.copy' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.customize.confirm.apply' }));
  expect(await screen.findByText('Customize of MUG-P-01 copied: 1 rows written, 0 already the same.')).toBeDefined();
  expect(sent(fetcher, '/customize')).toMatchObject({ source: 'c1', to: 'chosen', apply: true });
  await waitFor(() => expect(fetcher.mock.calls.filter(entry => (entry[1] as RequestInit | undefined)?.method !== 'POST').length).toBeGreaterThan(1));
});

it('lets a reader read the rows and gives no way to change them', async () => {
  show(<CustomizeScreen t={t} csrf="token" />, '/listings/p/customize', () => json(customize({ canApply: false })));
  await screen.findByRole('table');
  expect(screen.getByText('app.customize.readonly')).toBeDefined();
  expect(screen.queryByRole('button', { name: 'app.customize.copy' })).toBeNull();
  expect(screen.queryAllByRole('radio')).toHaveLength(0);
});

it('says an account without a Customize template has none', async () => {
  show(<CustomizeScreen t={t} csrf="token" />, '/listings/p/customize', () => json(customize({ hasTemplate: false, customized: 0, rows: [] })));
  expect(await screen.findByText('app.customize.empty.title')).toBeDefined();
});

it('says a set the person does not see is missing', async () => {
  show(<CustomizeScreen t={t} csrf="token" />, '/listings/p/customize', () => new Response(JSON.stringify({ title: 'Not Found', status: 404 }),
    { status: 404, headers: { 'Content-Type': 'application/problem+json' } }));
  expect(await screen.findByText('app.listing.missing')).toBeDefined();
});

// ---------------------------------------------------------------- adding children

const children = (extra: object = {}) => ({
  id: 'p', sku: 'MUG-P', have: 2, max: 65, samples: [{ code: 'c1', label: 'MUG-P-01' }, { code: 'c2', label: 'MUG-P-02' }],
  sample: { id: 'c1', sku: 'MUG-P-01', cells: [{ header: 'Title', value: 'Plain mug' }, { header: 'Colour', value: 'Red' }] },
  columns: [{ key: 'color_name', header: 'Colour', sampleValue: 'Red' }], ...extra,
});
const child = (index: number, sku: string, value: string, extra: object = {}) => ({ index, sku, value, title: 'Plain mug - ' + value, fromPattern: true, problems: [], check: 'OK', findings: 0, ...extra });
const plan = (extra: object = {}) => ({
  outcome: 'PLAN', notice: '', retryAfter: null, counts: { usable: 2, existing: 1, repeated: 1, blank: 1 }, have: 2, max: 65, problems: [], titleProblems: [],
  patternSkus: true, canCreate: true, children: [child(0, 'MUG-PN1', 'Pink'), child(1, 'MUG-PN2', 'Purple')], ...extra,
});
const addPath = '/listings/p/add-children';

const toValues = async () => {
  await screen.findByRole('heading', { level: 1, name: 'app.children.title' });
  fireEvent.click(screen.getByRole('button', { name: 'app.children.next' }));
  fireEvent.change(await screen.findByRole('combobox', { name: /app\.children\.column\.label/ }), { target: { value: 'color_name' } });
  fireEvent.change(screen.getByRole('textbox', { name: /app\.children\.pasted\.label/ }), { target: { value: 'Pink\nRed\n\npink\nPurple' } });
};

it('walks the three steps: the sample, the values counted, the preview with a SKU and a test for each child', async () => {
  const { fetcher, container } = show(<ChildrenScreen t={t} csrf="token" />, addPath, (path, init) => init?.method === 'POST' ? json(plan()) : json(children()));
  await screen.findByRole('heading', { level: 1, name: 'app.children.title' });
  expect(screen.getByRole('listitem', { current: 'step' }).textContent).toContain('app.children.step.sample');
  expect((await axe(container)).violations).toEqual([]);
  await toValues();
  // what the lines came to, nothing tested
  fireEvent.click(screen.getByRole('button', { name: 'app.children.count' }));
  expect(await screen.findByText('app.children.counts.usable')).toBeDefined();
  expect(screen.getByText('app.children.counts.existing')).toBeDefined();
  expect(sent(fetcher, '/children/plan')).toMatchObject({ sample: 'c1', column: 'color_name', pasted: 'Pink\nRed\n\npink\nPurple', test: false });
  // the preview
  fireEvent.click(screen.getByRole('button', { name: 'app.children.preview' }));
  const table = await screen.findByRole('table');
  expect(within(table).getAllByRole('row')).toHaveLength(3);
  expect(sent(fetcher, '/children/plan')).toMatchObject({ test: true });
  expect((screen.getAllByRole('textbox', { name: 'app.children.sku.aria' })[0] as HTMLInputElement).value).toBe('MUG-PN1');
  expect((await axe(container)).violations).toEqual([]);
});

it('writes the number of children the person saw and goes back to the set with the row in view and what was done said', async () => {
  const { fetcher } = show(<ChildrenScreen t={t} csrf="token" />, addPath, (path, init) => {
    if (init?.method !== 'POST') return json(children());
    return path.endsWith('/children/plan') ? json(plan()) : json({ outcome: 'DONE', notice: '2 children were added.', focus: 'n1', added: 2 });
  });
  await toValues();
  fireEvent.click(screen.getByRole('button', { name: 'app.children.preview' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.children.create' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/p?row=n1|2 children were added.'));
  expect(sent(fetcher, '/children')).toMatchObject({ column: 'color_name', confirm: 2, test: false });
});

it('sends the SKU a person typed over the pattern and keeps the preview when the server says a child is wrong', async () => {
  const { fetcher } = show(<ChildrenScreen t={t} csrf="token" />, addPath, (path, init) => init?.method === 'POST'
    ? json(plan({ canCreate: false, children: [child(0, 'TAKEN-1', 'Pink', { fromPattern: false, problems: ['A listing of the account already has this SKU'] }), child(1, 'MUG-PN2', 'Purple')] }))
    : json(children()));
  await toValues();
  fireEvent.click(screen.getByRole('button', { name: 'app.children.preview' }));
  await screen.findByRole('table');
  expect(screen.getByText('A listing of the account already has this SKU')).toBeDefined();
  expect((screen.getByRole('button', { name: 'app.children.create' }) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.change(screen.getAllByRole('textbox', { name: 'app.children.sku.aria' })[0], { target: { value: 'MUG-NEW-1' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.children.recheck' }));
  await waitFor(() => expect(sent(fetcher, '/children/plan')).toMatchObject({ skus: { 0: 'MUG-NEW-1' } }));
});

it('says a refusal of the write and stays where it is', async () => {
  show(<ChildrenScreen t={t} csrf="token" />, addPath, (path, init) => {
    if (init?.method !== 'POST') return json(children());
    return path.endsWith('/children/plan') ? json(plan()) : json({ outcome: 'REJECTED', notice: 'The set is not the one you saw. Check the preview again.', focus: null, added: 0 });
  });
  await toValues();
  fireEvent.click(screen.getByRole('button', { name: 'app.children.preview' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.children.create' }));
  expect(await screen.findByText('The set is not the one you saw. Check the preview again.')).toBeDefined();
  expect(screen.getByTestId('where').textContent).toBe('/listings/p/add-children|');
});

it('says a person who may not add children finds nothing', async () => {
  show(<ChildrenScreen t={t} csrf="token" />, addPath, () => new Response(JSON.stringify({ title: 'Forbidden', status: 403 }),
    { status: 403, headers: { 'Content-Type': 'application/problem+json' } }));
  expect(await screen.findByText('app.listing.missing')).toBeDefined();
});
