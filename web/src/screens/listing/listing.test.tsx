import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import ListingScreen from './index';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });
const risk = (code: string, label: string) => ({ code, label });
const cell = (name: string, value: string, mark: string | null = null) => ({ name, value, mark, markLabel: mark ? 'Mark ' + mark : null });
const row = (id: string, sku: string, extra: object = {}) => ({
  id, sku, parent: false, title: 'Mug ' + sku, status: { code: 'DRAFT', label: 'Draft' }, risk: risk('NONE', 'Not checked'), version: 1, editable: true, divergent: false,
  stale: false, otherTemplate: false, needsExport: false, errors: 0, warnings: 0, rules: [], hasFindings: true,
  cells: [cell(`v.${id}.item_name`, 'Plain mug ' + sku), cell(`v.${id}.bullet_point1`, 'Holds hot drinks')], ...extra,
});
const page = (extra: object = {}) => ({
  id: 'p', kind: 'SET', sku: 'MUG-P', title: 'Plain mug',
  header: { account: 'Amazon Alpha', marketplace: 'Amazon', project: 'Alpha', brand: 'Zeta Brand', status: { code: 'DRAFT', label: 'Draft' }, owner: 'seller@example.test',
    ownerId: 'o', updatedLabel: '01/01 10:00', lastChange: null, divergent: false },
  risk: risk('FIX', 'Fix now'), gate: { active: true, lines: [{ id: 'c1', sku: 'MUG-P-01', reasons: ['Not checked'], opened: false, openedReason: null }] },
  head: { children: 2, ok: 0, watch: 1, fix: 1, unchecked: 0 },
  columns: [{ key: 'item_name', label: 'Title', target: 'Title', multiline: false, extra: false, required: true, requiredTip: 'Template X', options: null },
    { key: 'bullet_point1', label: 'Bullet 1', target: 'Bullet', multiline: true, extra: false, required: false, requiredTip: null, options: null }],
  rows: [row('p', 'MUG-P', { parent: true }),
    row('c1', 'MUG-P-01', { risk: risk('FIX', 'Fix now'), rules: ['r1'], cells: [cell('v.c1.item_name', 'Plain mug red', 'severe'), cell('v.c1.bullet_point1', 'Holds hot drinks')] }),
    row('c2', 'MUG-P-02', { risk: risk('OK', 'OK'), rules: [] })],
  rules: [{ id: 'r1', severity: 'severe', levelLabel: 'Error', message: 'Title has a banned word', rows: 1, field: 'title', template: false }],
  can: { edit: true, status: true, owner: false, openGate: false, copy: true, export: true, check: true }, focus: null,
  links: { back: '/app/listings', classic: '/console/workspace/families/p', export: '/app/export/sets' }, ...extra,
});
const findings = (extra: object = {}) => ({
  risk: risk('FIX', 'Fix now'), checkedAt: '01/01 10:05', stale: false, trademarkRan: true, total: 1,
  groups: [{ field: 'title', label: 'Title', column: 'item_name', template: false,
    findings: [{ severity: 'severe', level: 'Error', message: 'Banned word', suggestion: 'Remove it', mark: 'red', source: 'Rule', rule: 'banned', start: 10, end: 13, merged: false }] }], ...extra,
});

function Where() {
  const location = useLocation();
  return <output data-testid="where">{location.pathname + location.search}</output>;
}

function show(answer: (path: string) => Response, path = '/listings/p') {
  const fetcher = vi.fn(async (input: string) => answer(String(input)));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <Routes><Route path="/listings/:id" element={<ListingScreen t={t} />} /></Routes><Where /></MemoryRouter></QueryClientProvider>) };
}

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('draws a set as a grid with the words of the checks and no "OK" for what was not checked', async () => {
  const { container } = show(() => json(page()));
  expect(await screen.findByRole('heading', { level: 1, name: 'MUG-P' })).toBeDefined();
  const grid = screen.getByRole('table');
  expect(within(grid).getAllByRole('row')).toHaveLength(4);
  expect(within(grid).getByText('Plain mug red').getAttribute('data-mark')).toBe('severe');
  // the parent was never checked: its chip says so
  const parent = within(grid).getByRole('row', { name: /MUG-P app\.listing\.row\.parent/ });
  expect(within(parent).getByText('Not checked')).toBeDefined();
  expect(within(parent).queryByText('OK')).toBeNull();
  expect(screen.getAllByText('Fix now').length).toBeGreaterThan(0);
  expect(screen.getByRole('link', { name: 'app.listing.edit.classic' }).getAttribute('href')).toBe('/console/workspace/families/p');
  expect((await axe(container)).violations).toEqual([]);
});

it('narrows the rows to the ones that have a finding when the person picks it, and shows all again', async () => {
  show(() => json(page()));
  await screen.findByRole('table');
  fireEvent.click(screen.getByRole('button', { name: /Title has a banned word/ }));
  expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(2);
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.rules.all' }));
  expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(4);
});

it('reads the findings of a row when it is opened, marks the place and goes to the cell', async () => {
  const { fetcher } = show(path => path.includes('/findings/') ? json(findings()) : json(page()));
  await screen.findByRole('table');
  expect(fetcher.mock.calls.some(call => String(call[0]).includes('/findings/'))).toBe(false);
  fireEvent.click(screen.getAllByRole('button', { name: 'app.listing.findings.show' })[1]);
  expect(await screen.findByText('Banned word')).toBeDefined();
  expect(String(fetcher.mock.calls.find(call => String(call[0]).includes('/findings/'))![0])).toContain('/app-api/listings/p/findings/c1');
  expect(document.querySelector('mark')?.textContent).toBe('red');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.findings.goto' }));
  expect(document.activeElement?.id).toBe('cell-c1-item_name');
});

it('says a result of text that has changed is not a result, never an empty list', async () => {
  show(path => path.includes('/findings/') ? json(findings({ stale: true, checkedAt: null, total: 0, groups: [], risk: risk('NONE', 'Not checked') })) : json(page()));
  await screen.findByRole('table');
  fireEvent.click(screen.getAllByRole('button', { name: 'app.listing.findings.show' })[1]);
  expect(await screen.findByText('app.listing.findings.stale')).toBeDefined();
  expect(screen.queryByText('app.listing.findings.none')).toBeNull();
});

it('draws a listing that stands alone as its fields and reads its findings at once', async () => {
  const { fetcher } = show(path => path.includes('/findings/') ? json(findings())
    : json(page({ kind: 'SINGLE', rows: [row('p', 'ETSY-1', { parent: true })], rules: [], gate: { active: false, lines: [] } })));
  expect(await screen.findByRole('heading', { level: 2, name: 'app.listing.fields' })).toBeDefined();
  expect(screen.queryByRole('table')).toBeNull();
  expect(await screen.findByText('Banned word')).toBeDefined();
  expect(document.getElementById('cell-p-item_name')?.textContent).toBe('Plain mug ETSY-1');
  expect(fetcher.mock.calls.some(call => String(call[0]).includes('/findings/p'))).toBe(true);
});

it('moves the address of a child to the address of its set, with the row in view', async () => {
  show(path => json(path.includes('/listings/c2') ? page({ id: 'p', focus: 'c2' }) : page()), '/listings/c2');
  await screen.findByRole('table');
  await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/listings/p?row=c2'));
});

it('tells a person who may not see the listing, without the listing', async () => {
  show(() => new Response(JSON.stringify({ title: 'Not Found', status: 404 }), { status: 404, headers: { 'Content-Type': 'application/problem+json' } }));
  expect(await screen.findByText('app.listing.missing')).toBeDefined();
  expect(screen.queryByRole('table')).toBeNull();
});
