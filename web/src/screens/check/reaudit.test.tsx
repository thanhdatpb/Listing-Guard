import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { ReauditForm, ReauditRun } from '../../api/client';
import Check from '.';

const t = (key: string) => key;
// The server sends null where a value is missing; the generated types call every member present.
const form = { marketplaces: [{ code: 'ETSY', label: 'Etsy' }], marketplace: 'ETSY', account: '', labels: ['Shop A'], recent: [], notice: null, maxRows: 500, maxBytes: 2097152 } as unknown as ReauditForm;
const done = {
  problem: null,
  result: {
    runId: 'r', marketplace: 'Etsy', account: 'Shop A', adapter: 'etsy-export', when: '13/12/2026', catalogVersion: 'v1', watchlistRevision: null, previousWhen: null,
    previousCatalogVersion: null, catalogVersionMissing: false, rowsTotal: 2, rowsChecked: 2, weakMatches: [], changes: null, skipped: [], notes: [], disclaimer: 'Chỉ tham khảo.',
    csvHref: 'data:text/csv;charset=utf-8,x',
    newRisks: [{ line: 2, sku: 'S-1', pack: 'trademark-risk', ruleId: 'tm', source: 'CATALOG', field: 'title', mark: 'DEMOMARK', level: 'high', levelLabel: 'Rủi ro cao', message: 'Trùng nhãn', suggestion: 'Bỏ từ này', fresh: true }],
    knownRisks: [],
  },
} as unknown as ReauditRun;

let posted: { url: string; body: unknown }[] = [];
function serve(answer: ReauditRun) {
  posted = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (init?.method === 'POST') { posted.push({ url, body: init.body }); return new Response(JSON.stringify({ data: answer, meta: {} }), { status: 200 }); }
    return new Response(JSON.stringify({ data: form, meta: {} }), { status: 200 });
  }));
}
const show = () => render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/check/reaudit']}><Check t={t} csrf="masked" /></MemoryRouter></QueryClientProvider>);
const pick = () => fireEvent.change(screen.getByLabelText('app.reaud.file'), { target: { files: [new File(['SKU,TITLE\nS-1,x'], 'export.csv', { type: 'text/csv' })] } });

afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

test('a file is sent as a form and the result tells the new risks first', async () => {
  serve(done);
  const { container } = show();
  await screen.findByText('app.reaud.title');
  pick();
  fireEvent.click(screen.getByRole('button', { name: 'app.reaud.run' }));
  expect(await screen.findByText('Trùng nhãn')).toBeTruthy();
  expect(posted[0].url).toContain('/check/reaudit/run');
  expect(posted[0].body instanceof FormData).toBe(true);
  expect(screen.getByText('app.reaud.first')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'app.reaud.csv' }).getAttribute('download')).toBe('listing-guard-reaudit-fixes.csv');
  expect((await axe(container)).violations).toEqual([]);
});

test('a refusal is shown as the sentence the server gave and nothing else', async () => {
  serve({ problem: 'File này không đọc được.', result: null } as unknown as ReauditRun);
  show();
  await screen.findByText('app.reaud.title');
  pick();
  fireEvent.click(screen.getByRole('button', { name: 'app.reaud.run' }));
  expect((await screen.findByRole('alert')).textContent).toBe('File này không đọc được.');
});
