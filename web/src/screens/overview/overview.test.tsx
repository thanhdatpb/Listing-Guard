import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Overview from './index';

const t = (key: string) => key;
const table = (id: string, rows: unknown[][] = []) => ({
  id, caption: id, columns: [{ label: 'Name', number: false }, { label: 'Sets', number: true }], rows, empty: 'Nothing ' + id,
});
const figure = (code: string, extra: object = {}) => ({ code, label: code, value: '3', href: null, severity: null, note: null, ...extra });

const view = {
  title: 'Portfolio dashboard', scopeName: 'All', project: 'all', projects: [], days: 30,
  periods: [{ value: '7', label: '7 days' }, { value: '30', label: '30 days' }], generated: 'Made now', updated: 'Updated now', partial: null, empty: false,
  board: {
    portfolio: true,
    cards: [{ id: 'p1', name: 'Alpha', href: '/app/overview?project=p1&days=30', noLead: true, disabled: false, blocks: [{
      code: 'stuck', title: 'Stuck', figures: [figure('blocked', { href: '/console/workspace?check=BLOCKED', severity: 'severe' }),
        figure('waiting', { href: '/app/review?project=p1' })],
    }] }],
    summary: table('summary'), breakdown: [], peopleHidden: null, trademarkFigures: [], triggers: table('triggers'), accuracyFigures: [],
    reviewRules: table('rules', [[{ text: 'Title length', href: null, number: false, chip: null }, { text: '2', href: null, number: true, chip: null }]]),
    ruleChanges: table('changes'), templateText: 'Templates complete', templates: null,
    charts: [{ id: 'c1', title: 'Exports', lines: false, categories: ['01/12', '08/12'], series: [{ name: 'Sets', values: [1, 4] }] },
      { id: 'c2', title: 'Risk', lines: true, categories: ['01/12', '08/12'], series: [{ name: 'New', values: [0, 2] }] }],
    topRules: table('toprules'), topMarks: table('topmarks'),
  },
};

function show(status: number, data: unknown) {
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(status === 200 ? { data } : { code: 'not-found' }), {
    status, headers: { 'Content-Type': status === 200 ? 'application/json' : 'application/problem+json' },
  })));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={['/overview']}><Overview t={t} /></MemoryRouter></QueryClientProvider>);
}

afterEach(() => vi.unstubAllGlobals());

it('shows the board: figures that open their list, tables and charts with their numbers', async () => {
  const { container } = show(200, view);
  expect(await screen.findByRole('heading', { level: 1, name: 'Portfolio dashboard' })).toBeDefined();
  const card = screen.getByRole('article');
  const links = within(card).getAllByRole('link').map(link => link.getAttribute('href'));
  expect(links).toContain('/console/workspace?check=BLOCKED');
  expect(links).toContain('/review?project=p1');
  expect(within(card).getByText('app.overview.severe')).toBeDefined();
  expect(within(card).getByText('app.overview.nolead')).toBeDefined();
  expect(screen.getByRole('rowheader', { name: 'Title length' })).toBeDefined();
  expect(screen.getByText('Nothing triggers')).toBeDefined();
  expect(screen.getByRole('link', { name: '7 days' }).getAttribute('href')).toBe('/overview?days=7');
  expect((await axe(container)).violations).toEqual([]);
});

it('says so to a person who leads no project', async () => {
  show(404, null);
  expect(await screen.findByText('app.overview.none')).toBeDefined();
});

it('keeps partial coverage visible and separates portfolio from project workload', async () => {
  const { container } = show(200, { ...view, partial: 'Coverage is incomplete' });
  expect((await screen.findByText('Coverage is incomplete')).getAttribute('role')).toBe('status');
  expect(container.querySelector('.overview-portfolio .overview-trademark')).not.toBeNull();
  expect(container.querySelector('.overview-portfolio .overview-card-grid article')).not.toBeNull();
});
