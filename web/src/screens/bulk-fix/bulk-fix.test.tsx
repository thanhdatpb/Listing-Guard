import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Choose from './form';
import GroupImpact from './impact';
import Preview from './preview';
import { Run, Runs } from './runs';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });

function Where() {
  const location = useLocation();
  return <output data-testid="where">{location.pathname + location.search}</output>;
}

type Entry = string | { pathname: string; state: unknown };

function show(entry: Entry, answer: (path: string, init?: RequestInit) => Response) {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const at = (element: ReactElement) => element;
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[entry as never]}>
    <Routes>
      <Route path="/listings/bulk-fix" element={at(<Choose t={t} csrf="token" />)} />
      <Route path="/listings/bulk-fix/impact" element={at(<GroupImpact t={t} />)} />
      <Route path="/listings/bulk-fix/preview/:token" element={at(<Preview t={t} csrf="token" />)} />
      <Route path="/listings/bulk-fix/runs" element={at(<Runs t={t} />)} />
      <Route path="/listings/bulk-fix/runs/:id" element={at(<Run t={t} csrf="token" />)} />
      <Route path="/listings" element={<p>the list</p>} />
    </Routes><Where /></MemoryRouter></QueryClientProvider>) };
}

const posted = (fetcher: ReturnType<typeof show>['fetcher'], ending: string) => {
  const call = fetcher.mock.calls.filter(entry => String(entry[0]).endsWith(ending) && (entry[1] as RequestInit | undefined)?.method === 'POST').at(-1);
  return call ? JSON.parse(String((call[1] as RequestInit).body)) : null;
};

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const form = (extra: object = {}) => ({
  project: 'p1', projectName: 'Alpha', kind: 'MARK', key: 'C:zephyr', scope: 'all', account: '', listings: ['l1', 'l2'], count: 2, tooMany: false, limit: 500,
  groupTitle: 'Mark Zephyr', accounts: [], columns: ['item_name', 'description'], fillColumns: [], values: {}, suggestion: false,
  defaults: { operation: 'DELETE', find: 'Zephyr', replacement: '', wholeWord: true, ignoreCase: true, where: 'cells', columns: [], column: '', value: '' }, problem: null, ...extra,
});

it('opens from a group, asks what to do and starts the preview', async () => {
  const { fetcher, container } = show('/listings/bulk-fix?project=p1&kind=MARK&key=C%3Azephyr', (path, init) => init?.method === 'POST'
    ? json({ outcome: 'STARTED', token: 'tok1', notice: null }) : json(form()));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.bulkfix.title' })).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  expect((screen.getByLabelText('app.bulkfix.find') as HTMLInputElement).value).toBe('Zephyr');
  expect(screen.queryByLabelText('app.bulkfix.replacement')).toBeNull();
  fireEvent.click(screen.getByLabelText('app.bulkfix.op.replace'));
  fireEvent.change(screen.getByLabelText('app.bulkfix.replacement'), { target: { value: 'Quill' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.bulkfix.preview' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/bulk-fix/preview/tok1'));
  expect(posted(fetcher, '/bulk-fix/preview')).toMatchObject({ project: 'p1', kind: 'MARK', key: 'C:zephyr', operation: 'REPLACE', find: 'Zephyr', replacement: 'Quill', where: 'cells' });
});

it('opens from the sets chosen on the list, asking the server for their members', async () => {
  const { fetcher } = show({ pathname: '/listings/bulk-fix', state: { ids: ['s1', 's2'] } }, () => json(form({ kind: '', key: '', listings: ['a', 'b', 'c'], count: 3,
    defaults: { operation: 'REPLACE', find: '', replacement: '', wholeWord: true, ignoreCase: true, where: 'columns', columns: [], column: '', value: '' } })));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.bulkfix.title' })).toBeDefined();
  expect(posted(fetcher, '/bulk-fix/selection')).toEqual({ listings: ['s1', 's2'] });
  expect(screen.queryByLabelText('app.bulkfix.where.cells')).toBeNull();
});

it('says what to do when nothing was chosen, and when the group is not there', async () => {
  show('/listings/bulk-fix', () => json(form()));
  expect(await screen.findByText('app.bulkfix.none')).toBeDefined();
  cleanup();
  show('/listings/bulk-fix?project=p1&kind=MARK&key=x', () => json({ title: 'Not found' }, 404));
  expect(await screen.findByText('app.bulkfix.missing')).toBeDefined();
});

it('narrows a group that is too large by account and does not offer the form', async () => {
  show('/listings/bulk-fix?project=p1&kind=MARK&key=x', () => json(form({ tooMany: true, count: 900, accounts: [{ value: 'a1', label: 'Alpha Shop', count: 400 }, { value: 'a2', label: 'Beta Shop', count: 500 }] })));
  expect(await screen.findByRole('alert')).toBeDefined();
  expect(screen.getAllByRole('link').some(link => (link.getAttribute('href') ?? '').includes('account=a1'))).toBe(true);
  expect(screen.queryByRole('button', { name: 'app.bulkfix.preview' })).toBeNull();
});

const row = (extra: object = {}) => ({
  id: 'l1', sku: 'MUG-1', account: 'Alpha', parent: false, result: 'Clean', severity: 'success', reason: null, chosen: true, selectable: true,
  cells: [{ header: 'item_name', before: 'Zephyr mug', after: 'Quill mug' }], fresh: [], href: '/app/listings/l1', ...extra,
});

const preview = (extra: object = {}) => ({
  state: 'DONE', progress: null, failed: null, applied: null, operationText: 'Replace Zephyr with Quill', shownText: '1 of 1 rows', page: 0, pages: 1,
  sets: [{ unit: 'a|MUG-P', family: 'MUG-P', account: 'Alpha', status: 'Draft', chosen: true, selectable: true, rows: [row()] }],
  impact: { headline: 'It writes 1 rows in 1 sets', figures: [{ code: 'sets', label: 'Sets', value: '1', severity: 'note' }], statuses: [], notes: ['Back to draft: 1'], sample: [] },
  apply: { rows: 1, children: 1, sets: 1, label: 'Write 1 rows', confirm: 'This writes 1 rows. You can undo it.' }, ...extra,
});

it('shows the preview cell by cell, takes a row out and applies after asking again', async () => {
  const { fetcher, container } = show('/listings/bulk-fix/preview/tok1', (path) => {
    if (path.endsWith('/apply')) return json({ outcome: 'DONE', notice: 'Written.', run: 'r9' });
    if (path.endsWith('/select')) return json({ outcome: 'DONE', notice: null });
    if (path.includes('/runs/')) return json({});
    return json(preview());
  });
  expect(await screen.findByText('Quill mug')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  expect(screen.getByText('Replace Zephyr with Quill')).toBeDefined();
  expect(screen.getByText('It writes 1 rows in 1 sets')).toBeDefined();
  fireEvent.click(screen.getByRole('checkbox', { name: 'app.bulkfix.row.keep' }));
  await waitFor(() => expect(posted(fetcher, '/select')).toEqual({ shown: ['l1'], keep: [] }));
  fireEvent.click(screen.getByRole('button', { name: 'app.bulkfix.set.exclude' }));
  await waitFor(() => expect(posted(fetcher, '/select')).toEqual({ set: 'a|MUG-P', include: false }));
  fireEvent.click(screen.getByRole('button', { name: 'Write 1 rows' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText('This writes 1 rows. You can undo it.')).toBeDefined();
  fireEvent.click(within(dialog).getByRole('button', { name: 'Write 1 rows' }));
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/bulk-fix/runs/r9'));
});

it('shows how far a preview is, and offers to cancel it', async () => {
  const { fetcher } = show('/listings/bulk-fix/preview/tok1', (_path, init) => init?.method === 'POST' ? json({ outcome: 'DONE', notice: null })
    : json(preview({ state: 'RUNNING', progress: { text: '10 of 40', done: 10, total: 40 }, sets: [], impact: null, apply: null })));
  expect(await screen.findByText('10 of 40')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.bulkfix.cancel' }));
  await waitFor(() => expect(posted(fetcher, '/cancel')).not.toBeNull());
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings'));
});

it('says a preview is gone, failed or already applied', async () => {
  show('/listings/bulk-fix/preview/tok1', () => json(preview({ state: 'GONE', sets: [], impact: null, apply: null })));
  expect(await screen.findByText('app.bulkfix.gone')).toBeDefined();
  cleanup();
  show('/listings/bulk-fix/preview/tok1', () => json(preview({ state: 'FAILED', failed: 'The preview did not finish.', sets: [], impact: null, apply: null })));
  expect((await screen.findByRole('alert')).textContent).toBe('The preview did not finish.');
  cleanup();
  show('/listings/bulk-fix/preview/tok1', () => json(preview({ applied: 'r9' })));
  expect(await screen.findByRole('link', { name: 'app.bulkfix.openrun' })).toBeDefined();
});

const run = (extra: object = {}) => ({
  id: 'r9', operationText: 'Replace Zephyr with Quill', projectName: 'Alpha', who: 'lead@example.test', at: '13/12/2026', status: 'Applied', undone: null, rows: 2, sets: 1,
  clean: 1, withFindings: 1, incomplete: 0, skipped: 1, skippedReasons: [{ reason: 'Changed since', count: 1 }], exports: [{ label: 'Export Alpha (1 sets)', href: '/app/export/sets?member=l1' }],
  exportNotes: ['One set is still a draft.'], auditPending: false, undoable: true, undoUntil: '14/12/2026', undoConfirm: 'This puts back 2 rows.', shownText: '2 of 2 rows', page: 0, pages: 1,
  lines: [{ sku: 'MUG-1', account: 'Alpha', href: '/app/listings/l1', outcome: 'Changed', severity: 'success', detail: 'Clean', undo: null }], ...extra,
});

it('shows a run with its exports and undoes it after asking again', async () => {
  const { fetcher, container } = show('/listings/bulk-fix/runs/r9', (path, init) => init?.method === 'POST' ? json({ outcome: 'DONE', notice: 'Put back 2 rows.' }) : json(run()));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.bulkfix.run.title' })).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  expect(screen.getByRole('link', { name: 'Export Alpha (1 sets)' }).getAttribute('href')).toBe('/app/export/sets?member=l1');
  expect(screen.getByText('Changed since: 1')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.bulkfix.run.undo' }));
  const dialog = await screen.findByRole('dialog');
  expect(within(dialog).getByText('This puts back 2 rows.')).toBeDefined();
  fireEvent.click(within(dialog).getByRole('button', { name: 'app.bulkfix.run.undo.confirm' }));
  expect(await screen.findByText('Put back 2 rows.')).toBeDefined();
  expect(posted(fetcher, '/runs/r9/undo')).toEqual({});
});

it('lists the runs, or says there is none', async () => {
  show('/listings/bulk-fix/runs', () => json({ lines: [{ id: 'r9', at: '13/12/2026', who: 'lead@example.test', operation: 'Replace Zephyr with Quill', status: 'Applied', rows: 2, sets: 1, project: 'Alpha' }] }));
  const link = await screen.findByRole('link', { name: '13/12/2026' });
  expect(link.getAttribute('href')).toBe('/listings/bulk-fix/runs/r9');
  cleanup();
  show('/listings/bulk-fix/runs', () => json({ lines: [] }));
  expect(await screen.findByText('app.bulkfix.runs.empty')).toBeDefined();
});

it('says what a group touches and leads to the fix', async () => {
  const { container } = show('/listings/bulk-fix/impact?project=p1&kind=MARK&key=C%3Azephyr', () => json({
    impact: { headline: '5 rows in 2 sets', figures: [{ code: 'sets', label: 'Sets', value: '2', severity: 'note' }], statuses: [{ label: 'Draft', sets: 2, rows: 5 }], notes: ['Only a read.'],
      sample: [{ sku: 'MUG-1', account: 'Alpha', href: '/app/listings/l1', result: null, severity: 'note', cells: [{ header: 'item_name', before: 'Zephyr mug', after: '' }] }] },
    fix: '/app/listings/bulk-fix?project=p1&kind=MARK&key=C%3Azephyr&scope=all',
  }));
  expect(await screen.findByText('5 rows in 2 sets')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  expect(screen.getByRole('link', { name: 'app.bulkfix.impact.fix' }).getAttribute('href')).toBe('/listings/bulk-fix?project=p1&kind=MARK&key=C%3Azephyr&scope=all');
  expect(screen.getByText('Only a read.')).toBeDefined();
});

it('says a group is not there, or that the person may not see it', async () => {
  show('/listings/bulk-fix/impact', () => json({}));
  expect(await screen.findByText('app.bulkfix.missing')).toBeDefined();
});
