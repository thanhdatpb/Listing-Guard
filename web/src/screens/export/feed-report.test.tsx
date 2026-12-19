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
        return Response.json({ data: { id: 1, layout: 'ROW_PER_MESSAGE', rows: 2, errors: 1, warnings: 0, matched: 1, unmatched: 1,
          listings: { [listing]: [{ sku: 'DEMO-1', listingId: listing, severity: 'ERROR', code: 'E-1', message: 'Invented error', field: 'Title', edited: false }] },
          unknownSkus: [{ sku: 'OUTSIDE', listingId: null, severity: 'INFO', code: null, message: 'Invented notice', field: null, edited: false }] } });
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
