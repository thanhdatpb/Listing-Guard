import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import FeedReport from './feed-report';

const t = (key: string) => key;
const account = '00000000-0000-4000-8000-00000000e001';
const listing = '00000000-0000-4000-8000-00000000e002';

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

test('uploads a synthetic report for the chosen account and links matched rows', async () => {
  const posted: FormData[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/app-api/feed-reports') {
      if (init?.method === 'POST') {
        posted.push(init.body as FormData);
        return Response.json({ data: { id: 1, layout: 'ROW_PER_MESSAGE', rows: 2, errors: 1, warnings: 0, matched: 1, unmatched: 1, unknownLevels: 0, fileMessages: [],
          listings: { [listing]: [{ sku: 'DEMO-1', listingId: listing, severity: 'ERROR', code: 'E-1', message: 'Invented error', field: 'Title', edited: false, rawLevel: null }] },
          unknownSkus: [{ sku: 'OUTSIDE', listingId: null, severity: 'INFO', code: null, message: 'Invented notice', field: null, edited: false, rawLevel: null }] } });
      }
      return Response.json({ data: [{ id: account, name: 'Synthetic shop' }] });
    }
    return Response.json({ data: [] });
  }));
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter>
    <FeedReport t={t} csrf="synthetic" />
  </MemoryRouter></QueryClientProvider>);
  fireEvent.change(await screen.findByLabelText('app.feed.account'), { target: { value: account } });
  fireEvent.change(screen.getByLabelText('app.feed.file'), { target: { files: [new File(['Seller SKU\tSeverity'], 'synthetic.txt')] } });
  fireEvent.submit(screen.getByRole('button', { name: 'app.feed.upload' }).closest('form')!);
  await waitFor(() => expect(posted).toHaveLength(1));
  expect(posted[0].get('account')).toBe(account);
  expect(await screen.findByRole('link', { name: 'DEMO-1' })).toHaveProperty('href', expect.stringContaining(listing));
  expect(screen.getByText('app.feed.unmatched.title')).toBeTruthy();
});

test('lists the past uploads of the account and opens a stored result', async () => {
  const item = { sku: '', listingId: null, severity: 'WARNING', code: null, message: 'Invented file problem', field: null, edited: false, hint: null,
    rawLevel: 'SEVERE-DEMO' };
  const asked: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    asked.push(url);
    if (url === '/app-api/feed-reports') return Response.json({ data: [{ id: account, name: 'Synthetic shop' }] });
    if (url.startsWith('/app-api/feed-reports/exports')) return Response.json({ data: [] });
    if (url === '/app-api/feed-reports/history?account=' + account) {
      return Response.json({ data: [{ id: 7, fileName: 'synthetic.txt', uploadedAt: '19/12/2026 10:00 (UTC+7)', rows: 1, errors: 0, warnings: 1,
        matched: 0, unmatched: 0, unknownLevels: 1, fileMessages: 1 }] });
    }
    return Response.json({ data: { id: 7, layout: 'ROW_PER_MESSAGE', rows: 1, errors: 0, warnings: 1, matched: 0, unmatched: 0, unknownLevels: 1,
      listings: {}, unknownSkus: [], fileMessages: [item] } });
  }));
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter>
    <FeedReport t={t} csrf="synthetic" />
  </MemoryRouter></QueryClientProvider>);
  fireEvent.change(await screen.findByLabelText('app.feed.account'), { target: { value: account } });
  fireEvent.click(await screen.findByRole('button', { name: /synthetic\.txt/ }));
  expect(await screen.findByText(/Invented file problem/)).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'app.feed.file.messages' })).toBeTruthy();
  expect(screen.getByText(/SEVERE-DEMO/)).toBeTruthy();
  expect(asked).toContain('/app-api/feed-reports/7');
});

test('sends the export the person chose and offers a hint for a code to a person who may write it', async () => {
  const posted: FormData[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/app-api/feed-reports') {
      if (init?.method === 'POST') {
        posted.push(init.body as FormData);
        return Response.json({ data: { id: 2, layout: 'ROW_PER_MESSAGE', rows: 1, errors: 1, warnings: 0, matched: 0, unmatched: 1, unknownLevels: 0, fileMessages: [],
          listings: {}, project: null, canAddHint: true,
          unknownSkus: [{ sku: 'OUTSIDE', listingId: null, severity: 'ERROR', code: 'E-9', message: 'Invented raw message', field: null, edited: false,
            hint: 'Invented hint', rawLevel: null }] } });
      }
      return Response.json({ data: [{ id: account, name: 'Synthetic shop' }] });
    }
    if (url.startsWith('/app-api/feed-reports/exports')) {
      return Response.json({ data: [{ id: 12, exportedAt: 'later', removal: false, rows: 3 }, { id: 11, exportedAt: 'earlier', removal: true, rows: 1 }] });
    }
    return Response.json({ data: [] });
  }));
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter>
    <FeedReport t={t} csrf="synthetic" />
  </MemoryRouter></QueryClientProvider>);
  fireEvent.change(await screen.findByLabelText('app.feed.account'), { target: { value: account } });
  fireEvent.change(await screen.findByLabelText('app.feed.export'), { target: { value: '11' } });
  fireEvent.change(screen.getByLabelText('app.feed.file'), { target: { files: [new File(['Seller SKU\tSeverity'], 'synthetic.txt')] } });
  fireEvent.submit(screen.getByRole('button', { name: 'app.feed.upload' }).closest('form')!);
  await waitFor(() => expect(posted).toHaveLength(1));
  expect(posted[0].get('export')).toBe('11');
  expect(await screen.findByText(/Invented raw message/)).toBeTruthy();
  expect(screen.getByText(/Invented hint/)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'app.hint.add' })).toHaveProperty('href', expect.stringContaining('code=E-9'));
});
