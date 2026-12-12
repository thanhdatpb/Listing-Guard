import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Report from './report';

const t = (key: string) => key;
const table = (id: string) => ({
  id, caption: id, columns: [{ label: 'Pack', number: false }, { label: 'Results', number: true }],
  rows: [[{ text: 'listing-rules', href: null, number: false, chip: null }, { text: '12', href: null, number: true, chip: null }]], empty: 'Nothing ' + id,
});
const section = (id: string, extra: object = {}) => ({ id, title: 'Title ' + id, note: null, figures: [], tables: [], charts: [], ...extra });
const frame = { from: '2026-12-05', to: '2026-12-11', marketplace: '', marketplaces: [{ value: '', label: 'All' }, { value: 'ETSY', label: 'ETSY' }],
  limit: 'At most 92 days.', error: null, period: 'Dec 5 to Dec 11', coverage: 'Every pack covers the period.', coverageComplete: true,
  csv: '/app-api/overview/report.csv?from=2026-12-05&to=2026-12-11' };
const health = { ...frame, sections: [
  section('figures', { figures: [{ code: 'fig-listing', label: 'Results', value: '12', href: null, severity: null, note: null }] }),
  section('packs', { tables: [table('packs')] }),
  section('by-week', { charts: [{ id: 'weeks', title: 'Weeks', lines: false, categories: ['2026-W49'], series: [{ name: 'Results', values: [12] }] }] }),
] };
const verdicts = { ...frame, period: null, coverage: null, sections: [section('stats-totals', { tables: [table('verdict-table')] })] };

function Where() {
  return <output>{useLocation().search}</output>;
}

function show(answer: (path: string) => Response) {
  const fetcher = vi.fn(async (path: string) => answer(path));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={['/overview/report']}><Report t={t} /><Where /></MemoryRouter></QueryClientProvider>) };
}

const json = (data: unknown) => new Response(JSON.stringify({ data }), { status: 200, headers: { 'Content-Type': 'application/json' } });

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('shows the report and the verdicts, each from its own request, with the file for a manager', async () => {
  const { container, fetcher } = show(path => json(String(path).includes('/verdicts') ? verdicts : health));
  expect(await screen.findByRole('heading', { level: 1, name: 'app.overview.report' })).toBeDefined();
  expect(await screen.findByRole('heading', { level: 2, name: 'Title packs' })).toBeDefined();
  expect(await screen.findByRole('heading', { level: 2, name: 'Title stats-totals' })).toBeDefined();
  expect(screen.getByText('Dec 5 to Dec 11')).toBeDefined();
  expect(screen.getByText('Every pack covers the period.')).toBeDefined();
  expect(screen.getByRole('link', { name: 'app.overview.report.csv' }).getAttribute('href')).toBe('/app-api/overview/report.csv?from=2026-12-05&to=2026-12-11');
  expect(screen.getByRole('link', { name: 'app.overview.board' }).getAttribute('href')).toBe('/overview');
  expect(fetcher.mock.calls.map(call => String(call[0]))).toEqual(expect.arrayContaining([
    expect.stringContaining('/app-api/overview/report?'), expect.stringContaining('/app-api/overview/report/verdicts?')]));
  expect((await axe(container)).violations).toEqual([]);
});

it('asks again for the period that was chosen', async () => {
  show(path => json(String(path).includes('/verdicts') ? verdicts : health));
  await screen.findByRole('heading', { level: 2, name: 'Title packs' });
  fireEvent.change(screen.getByLabelText('app.overview.report.from'), { target: { value: '2026-12-01' } });
  fireEvent.change(screen.getByLabelText('app.overview.report.marketplace'), { target: { value: 'ETSY' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.overview.report.apply' }));
  await waitFor(() => expect(screen.getByRole('status').textContent).toContain('from=2026-12-01'));
  expect(screen.getByRole('status').textContent).toContain('marketplace=ETSY');
});

it('says why a period cannot be used and shows no part of the report then', async () => {
  show(() => json({ ...frame, error: 'from must not be after to.', coverage: null, period: null, csv: null, sections: [] }));
  expect((await screen.findByRole('alert')).textContent).toBe('from must not be after to.');
  expect(screen.queryByRole('heading', { level: 2 })).toBeNull();
});

it('says so to a person who may not read the report', async () => {
  show(() => new Response(JSON.stringify({ code: 'not-found' }), { status: 404, headers: { 'Content-Type': 'application/problem+json' } }));
  expect(await screen.findByText('app.overview.report.none')).toBeDefined();
});
