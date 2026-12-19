import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Keywords from './keywords';

const t = (key: string) => key;
const context = { state: 'READY', maxPhrases: 100, productTypes: [{ code: '', label: 'Any' }], productType: '', marketplaces: [{ code: 'AMAZON', label: 'Amazon' }],
  marketplace: 'AMAZON', runLink: '' };
const answer = {
  id: 'run-1', marketplace: 'AMAZON', catalogDate: '02/12/2026', complete: true, disclaimer: 'd', summary: { phrases: 1, duplicates: 0, dropped: 0, fuzzySkipped: 0 },
  groups: [{ code: 'BLOCK', label: 'Cần sửa ngay', count: 1, rows: [{ phrase: 'demomark tee', match: 'DEMOMARK', finding: 0, unchecked: false, row: 0 }] }],
  sheet: '', report: '',
};
const detail = {
  phrase: 'demomark tee', level: { code: 'FIX', label: 'Cần sửa ngay' }, catalogDate: '02/12/2026',
  marks: [{ mark: 'DEMOMARK', serial: '123', classes: '25', live: false, status: 'Expired', url: 'https://example.test/123' }],
  reasons: [{ code: 'TM_EXACT', text: 'Same words as a mark' }],
  listings: [{ id: 'l1', sku: 'SKU-1', title: 'Demomark tee', account: 'Shop', status: 'Draft', level: { code: 'UNCHECKED', label: 'Chưa kiểm' }, places: 'Title', href: '/app/listings/l1' }],
  moreListings: false,
};
const past = { rows: [{ phrase: 'old phrase', level: { code: 'OK', label: 'Ổn' }, marketplace: 'AMAZON', catalogDate: '01/12/2026', checker: 'lan@example.test', checkedAt: '18/12 10:00' }],
  total: 1, page: 0, pages: 1, retentionDays: 90 };

let fetched: { url: string; init?: RequestInit }[] = [];

function show() {
  fetched = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    fetched.push({ url, init });
    const data = init?.method === 'POST' ? answer : url.includes('/phrase/') ? detail : url.includes('/history') ? past : context;
    return new Response(JSON.stringify({ data, meta: {} }), { status: 200 });
  }));
  return render(<QueryClientProvider client={new QueryClient()}><MemoryRouter><Keywords t={t} csrf="masked" /></MemoryRouter></QueryClientProvider>);
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('one phrase is checked from the box at the top; the result carries its data date', async () => {
  show();
  const box = await screen.findByRole('textbox', { name: 'app.check.quick' });
  fireEvent.change(box, { target: { value: ' demomark tee ' } });
  fireEvent.submit(box.closest('form')!);
  expect(await screen.findByRole('button', { name: 'demomark tee' })).toBeTruthy();
  expect(JSON.parse(String(fetched.find(call => call.init?.method === 'POST')!.init!.body)).data).toBe('demomark tee');
  expect(screen.getByText('app.check.catalogdate')).toBeTruthy();
});

test('a phrase opens its drawer: the marks, the reasons and the listings that use it', async () => {
  const { container } = show();
  const box = await screen.findByRole('textbox', { name: 'app.check.quick' });
  fireEvent.change(box, { target: { value: 'demomark tee' } });
  fireEvent.submit(box.closest('form')!);
  fireEvent.click(await screen.findByRole('button', { name: 'demomark tee' }));
  const drawer = await screen.findByRole('dialog', { name: 'demomark tee' });
  expect(await within(drawer).findByText('DEMOMARK')).toBeTruthy();
  expect(within(drawer).getByText('app.check.detail.dead')).toBeTruthy();
  expect(within(drawer).getByRole('link', { name: 'Demomark tee' }).getAttribute('href')).toBe('/listings/l1');
  expect(within(drawer).getByText('Chưa kiểm')).toBeTruthy();
  expect((await axe(container, { rules: { 'color-contrast': { enabled: false } } })).violations).toEqual([]);
  fireEvent.click(within(drawer).getByRole('button', { name: 'app.web.close' }));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
});

test('past checks are listed and searched by phrase', async () => {
  show();
  expect(await screen.findByText('old phrase')).toBeTruthy();
  const search = screen.getByRole('searchbox', { name: 'app.check.past.search' });
  fireEvent.change(search, { target: { value: 'old' } });
  fireEvent.submit(search.closest('form')!);
  await waitFor(() => expect(fetched.some(call => call.url.includes('/check/keywords/history?q=old&page=0'))).toBe(true));
});
