import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import ProducedFiles from './files';

const t = (key: string) => key === 'app.files.status.errors' ? 'errors ({0})' : key;
const account = '00000000-0000-4000-8000-00000000e001';

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

test('lists the produced files with their derived states and filters in the address', async () => {
  const asked: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    asked.push(url);
    return Response.json({ data: { accounts: [{ id: account, name: 'Synthetic shop' }], adsShown: true, more: false, files: [
      { id: 'export-2', kind: 'REMOVAL', at: '19/12/2026 11:00', person: null, account: 'Synthetic shop', rows: 2, status: 'WAITING', errors: 0,
        unknownLevels: 0, href: null },
      { id: 'export-1', kind: 'FLAT_FILE', at: '19/12/2026 10:00', person: 'lead@example.test', account: 'Synthetic shop', rows: 3, status: 'ERRORS',
        errors: 4, unknownLevels: 0, href: '/export/feed-report?account=' + account + '&report=7' },
    ] } });
  }));
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter>
    <ProducedFiles t={t} />
  </MemoryRouter></QueryClientProvider>);
  const link = await screen.findByRole('link', { name: /errors \(4\)/ });
  expect(link).toHaveProperty('href', expect.stringContaining('report=7'));
  expect(screen.getAllByText('app.files.status.waiting').length).toBeGreaterThan(0);
  fireEvent.change(screen.getByLabelText('app.files.kind'), { target: { value: 'ADS' } });
  await screen.findByRole('link', { name: /errors \(4\)/ });
  expect(asked.some(url => url.endsWith('/export/files?kind=ADS'))).toBe(true);
});
