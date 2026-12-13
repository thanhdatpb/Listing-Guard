import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { CheckHistoryPage } from '../../api/client';
import Check from '.';

const t = (key: string) => key;
const ID = '00000000-0000-4000-8000-0000000000cc';
const page = (rows: CheckHistoryPage['rows']): CheckHistoryPage => ({
  rows, total: rows.length, page: 0, pages: 1, first: rows.length ? 1 : 0, last: rows.length, checkers: ['seller@example.test'],
  filters: { period: 'all', status: '', marketplace: '', checker: '', sku: '', active: false },
});
const row = { pack: 'listing-rules', id: ID, when: '13/12/2026 09:00', checker: 'seller@example.test', marketplace: 'ETSY', sku: 'S-1', status: 'COMPLETE', rows: 1, errors: 2, trademarks: 0, feedbackGiven: 0, feedbackTotal: 2 };

let urls: string[] = [];
function serve(list: CheckHistoryPage) {
  urls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    urls.push(url);
    const data = url.includes(`/check/history/listing-rules/${ID}`)
      ? { pack: 'listing-rules', id: ID, marketplace: 'ETSY', status: 'COMPLETE', findings: [{ ruleId: 'R', level: 'error', field: 'title', message: 'Tiêu đề quá dài', suggestion: 'Rút gọn', value: 'x', mark: null, source: null }] }
      : list;
    return new Response(JSON.stringify({ data, meta: {} }), { status: 200 });
  }));
}
const show = (initial: string) => render(<QueryClientProvider client={new QueryClient()}>
  <MemoryRouter initialEntries={[initial]}><Check t={t} csrf="masked" /></MemoryRouter></QueryClientProvider>);

afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

test('the history lists the stored checks, filters by the form and opens one', async () => {
  serve(page([row]));
  const { container } = show('/check/history');
  expect(await screen.findByText('13/12/2026 09:00')).toBeTruthy();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.change(screen.getByLabelText('app.hist.sku'), { target: { value: 'S-1' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.hist.filter' }));
  await vi.waitFor(() => expect(urls.some(url => url.includes('sku=S-1'))).toBe(true));
});

test('a stored result shows its findings and the way back', async () => {
  serve(page([row]));
  show(`/check/history?open=listing-rules/${ID}`);
  expect(await screen.findByText(/Tiêu đề quá dài/)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'app.hist.back' })).toBeTruthy();
});

test('an empty history says so', async () => {
  serve(page([]));
  show('/check/history');
  expect(await screen.findByText('app.hist.empty')).toBeTruthy();
});
