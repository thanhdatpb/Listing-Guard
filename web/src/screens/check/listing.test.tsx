import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { QuickCheckListingContext, QuickCheckListingScan } from '../../api/client';
import Check from '.';

const t = (key: string) => key;
const ID = '00000000-0000-4000-8000-0000000000bb';

const context: QuickCheckListingContext = {
  marketplaces: [{ code: 'ETSY', label: 'Etsy' }], productTypes: [{ code: '', label: 'Chưa chọn' }], marketplace: 'ETSY', productType: '', maxRows: 500,
  rewriteEnabled: false, minutesPerFinding: 2, estimateFormula: '', scanLink: '/app-api/check/listings/scan', sampleLink: '/app-api/check/listings/sample', disclaimer: 'Chỉ tham khảo.', disclaimerNote: 'Bản dịch.',
};
const scan: QuickCheckListingScan = {
  id: ID, marketplace: 'ETSY', productType: '', counts: { total: 2, ready: 1, warning: 0, blocked: 1, unreadable: 0 }, cachedRows: 0,
  estimate: { findings: 1, minutes: 2, formula: '' }, reportLink: '',
  rows: [
    { index: 1, line: 2, level: 'BLOCKED', findings: [{ position: 0, pack: 'rules', ruleId: 'R1', level: 'error', field: 'title', start: 0, end: 4, message: 'Tiêu đề quá dài', evidence: 'Mug mug', explanation: 'Giải thích', explanationUrl: '' },
      { position: -1, pack: 'rules', ruleId: 'R2', level: 'info', field: 'tags', start: -1, end: -1, message: 'Ghi chú', evidence: '', explanation: '', explanationUrl: '' }],
      fixes: [{ code: 'F1', source: 'rules', field: 'title', action: 'REPLACE', before: 'Mug mug', after: 'Mug', description: 'Bỏ từ lặp' }] },
    { index: 2, line: 3, level: 'READY', findings: [], fixes: [] },
  ],
};

let calls: { url: string; body: unknown }[] = [];
let needMapping = false;
const step = {
  header: true, rows: 1, problems: [], separators: [{ key: 'comma', label: 'Dấu phẩy' }], choices: [{ target: 'tags', label: 'Tags', separator: 'comma' }],
  targets: [{ key: 'sku', label: 'SKU', separable: false }, { key: 'title', label: 'Tiêu đề', separable: false }],
  columns: [{ index: 0, letter: 'A', label: 'Mã', samples: ['A-1'], target: '' }, { index: 1, letter: 'B', label: 'Tên bán', samples: ['Mug'], target: 'title' }],
};
function serve() {
  calls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, body: init?.body ? JSON.parse(String(init.body)) : null });
    const ok = (data: unknown) => new Response(JSON.stringify({ data, meta: {} }), { status: 200 });
    if (url.endsWith('/mapping')) return ok(step);
    if (url.endsWith('/scan') && needMapping && !(init?.body && String(init.body).includes('mapping'))) return new Response(JSON.stringify({ code: 'columns' }), { status: 400 });
    if (url.endsWith('/scan')) return ok(scan);
    if (url.endsWith('/preview-fix')) return ok({ levelBefore: 'BLOCKED', levelAfter: 'WARNING', before: { title: 'Mug mug' }, after: { title: 'Mug' }, applicable: true,
      verification: 'VARIATIONS_NOT_CHECKED', resolved:[{ pack: 'listing-rules', ruleId: 'R1', level: 'error', field: 'title', message: 'Tiêu đề quá dài', evidence: null }],
      remaining: [{ pack: 'trademark-risk', ruleId: 'T1', level: 'medium', field: 'title', message: 'Trùng nhãn', evidence: 'mug' }], newWords: ['plain'] });
    if (url.endsWith('/apply-fix')) return ok({ applied: true, levelBefore: 'BLOCKED', levelAfter: 'READY', before: { title: 'Mug mug' }, after: { title: 'Mug' } });
    if (url.endsWith('/sample')) return ok({ marketplace: 'ETSY', productType: '', delimiter: 'TAB', rows: 1, data: 'SKU\tTitle\nA\tMug' });
    return ok(context);
  }));
}
function show() {
  return render(<QueryClientProvider client={new QueryClient()}>
    <MemoryRouter initialEntries={['/check']}><Check t={t} csrf="masked" /></MemoryRouter>
  </QueryClientProvider>);
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('the sample fills the box, the check shows the rows with the words of the levels and no axe violation', async () => {
  serve();
  const { container } = show();
  fireEvent.click(await screen.findByRole('button', { name: 'app.check.lsample' }));
  await waitFor(() => expect((screen.getByLabelText('app.check.llabel') as HTMLTextAreaElement).value).toContain('Mug'));
  fireEvent.click(screen.getByRole('button', { name: 'app.check.lrun' }));
  expect(await screen.findByText('app.check.lcounts')).toBeTruthy();
  expect(calls.find(call => call.url.endsWith('/scan'))?.body).toEqual({ data: 'SKU\tTitle\nA\tMug', marketplace: 'ETSY', productType: '' });
  // a finding's own level has its own word, not the word of an unreadable row
  expect(screen.getByText(/Tiêu đề quá dài/).textContent).toContain('app.check.level.blocked');
  // and a finding that only informs is noted, not called fine
  expect(screen.getByText(/Ghi chú/).textContent).toContain('app.hist.level.info');
  expect((await axe(container)).violations).toEqual([]);
});

test('a fix is previewed, then applied; the changed field is shown before and after', async () => {
  serve();
  show();
  fireEvent.change(await screen.findByLabelText('app.check.llabel'), { target: { value: 'SKU\tTitle\nA\tMug mug' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.lrun' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.check.lfix.preview' }));
  expect(await screen.findByRole('group', { name: 'app.check.lfix.result' })).toBeTruthy();
  expect(calls.find(call => call.url.endsWith('/preview-fix'))?.body).toEqual({ id: ID, row: 1, fixCode: 'F1' });
  expect(screen.getByText('app.check.lfix.resolved')).toBeTruthy();
  expect(screen.getByText(/Trùng nhãn/).textContent).toContain('app.check.level.warning');
  expect(screen.getByText('app.check.lfix.newwords')).toBeTruthy();
  expect(screen.getByText('app.check.lfix.textonly')).toBeTruthy();
  expect(screen.getByText('app.check.lfix.novariations')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'app.check.lfix.apply' }));
  expect(await screen.findByText('app.check.lfix.applied')).toBeTruthy();
});

test('the explanation holds the sentences of the result and the disclaimer of the ruleset', async () => {
  serve();
  show();
  expect(await screen.findByText('app.check.explain.ok.text')).toBeTruthy();
  expect(screen.getByText('Bản dịch.')).toBeTruthy();
  expect(screen.getByText(/Chỉ tham khảo\./)).toBeTruthy();
});

test('a table whose header names nothing is mapped by the person and then checked with the mapping', async () => {
  needMapping = true;
  serve();
  show();
  fireEvent.change(await screen.findByLabelText('app.check.llabel'), { target: { value: 'Mã;Tên bán\nA-1;Mug' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.lrun' }));
  const first = await screen.findByLabelText(/A · Mã/);
  fireEvent.change(first, { target: { value: 'sku' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.map.run' }));
  expect(await screen.findByText('app.check.lcounts')).toBeTruthy();
  const sent = calls.filter(call => call.url.endsWith('/scan')).map(call => call.body as { mapping?: Record<string, string> });
  expect(sent[0].mapping).toBeUndefined();
  expect(sent[1].mapping).toEqual({ 'col.0': 'sku', 'col.1': 'title', 'sep.tags': 'comma' });
  needMapping = false;
});
