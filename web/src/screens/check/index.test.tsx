import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { KeywordContext, KeywordResult } from '../../api/client';
import Check from '.';

const t = (key: string) => key;

const context = (extra: Partial<KeywordContext> = {}): KeywordContext => ({
  state: 'READY', maxPhrases: 2000, productTypes: [{ code: '', label: 'Chưa chọn' }, { code: 'mug', label: 'Cốc' }], productType: '',
  marketplaces: [{ code: 'ETSY', label: 'Etsy' }], marketplace: 'ETSY', runLink: '/app-api/check/keywords', ...extra,
});

const result = (): KeywordResult => ({
  id: '00000000-0000-4000-8000-0000000000aa', marketplace: 'ETSY', catalogDate: '05/12/2026', complete: true, disclaimer: 'Chỉ là cảnh báo tham khảo.',
  summary: { phrases: 3, duplicates: 0, dropped: 0, fuzzySkipped: 0 },
  groups: [
    { code: 'BLOCK', label: 'Không dùng', count: 1, rows: [{ phrase: 'demomark mug', volume: 900, match: 'DEMOMARK · nhãn đã đăng ký', reason: 'Trùng nguyên từ', url: 'https://tsdr.uspto.gov/#caseNumber=99000001', finding: 0, unchecked: false, row: 0 }] },
    { code: 'REVIEW', label: 'Cần xem', count: 1, rows: [{ phrase: 'demomrk', volume: 10, match: 'DEMOMARK', reason: 'Viết khác đi: gần giống DEMOMARK', url: null, finding: 1, unchecked: false, row: 1 }] },
    { code: 'CLEAR', label: 'Dùng được', count: 1, rows: [{ phrase: 'linen tumbler', volume: 40, match: null, reason: null, url: null, finding: null, unchecked: false, row: 2 }] },
  ],
  sheet: '/app-api/check/keywords/aa/sheet', report: '/app-api/check/keywords/aa/report',
});

let fetched: { url: string; init?: RequestInit }[] = [];
let columns: { columns: { code: string; label: string }[]; phrase: number; volume: number } = { columns: [], phrase: -1, volume: -1 };

function serve(ctx: KeywordContext, run?: () => Response, text = '') {
  fetched = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    fetched.push({ url, init });
    if (init?.method === 'POST' && url.endsWith('/columns')) return new Response(JSON.stringify({ data: columns, meta: {} }), { status: 200 });
    if (init?.method === 'POST' && url.endsWith('/report')) return new Response(JSON.stringify({ data: { saved: true }, meta: {} }), { status: 200 });
    if (init?.method === 'POST') return run?.() ?? new Response(JSON.stringify({ data: result(), meta: {} }), { status: 200 });
    if (url.includes('/sheet')) return new Response(text, { status: 200 });
    if (url.includes('/history')) return new Response('{}', { status: 403 });
    return new Response(JSON.stringify({ data: ctx, meta: {} }), { status: 200 });
  }));
}

function show(initial = '/check/keywords') {
  return render(<QueryClientProvider client={new QueryClient()}>
    <MemoryRouter initialEntries={[initial]}><Check t={t} csrf="masked" /></MemoryRouter>
  </QueryClientProvider>);
}

const box = () => screen.getByLabelText('app.check.list.label') as HTMLTextAreaElement;

beforeEach(() => {
  vi.stubGlobal('CSS', { escape: (value: string) => value });
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('the count follows the typing and the button names it, with one primary button on the screen', async () => {
  serve(context());
  const { container } = show();
  await screen.findByText('app.check.list.title');
  expect(screen.getByRole('button', { name: 'app.check.run' }).hasAttribute('disabled')).toBe(true);
  fireEvent.change(box(), { target: { value: 'demomark mug\n\nlinen tumbler\ndemomrk' } });
  expect(screen.getByRole('status').textContent).toBe('app.check.count');
  expect(screen.getByRole('button', { name: 'app.check.run' }).hasAttribute('disabled')).toBe(false);
  expect(container.querySelectorAll('[data-primary]').length).toBe(1);
  expect((await axe(container, { rules: { 'color-contrast': { enabled: false } } })).violations).toEqual([]);
});

test('a table offers its columns and the chosen ones are sent with the run', async () => {
  columns = { columns: [{ code: '0', label: 'Note' }, { code: '1', label: 'Keyword Phrase' }, { code: '2', label: 'Search Volume' }], phrase: 1, volume: 2 };
  serve(context());
  show();
  await screen.findByText('app.check.list.title');
  fireEvent.change(box(), { target: { value: 'Note,Keyword Phrase,Search Volume\nx,linen tumbler,10' } });
  const phrase = await screen.findByLabelText('app.check.columns.phrase', undefined, { timeout: 3000 }) as HTMLSelectElement;
  expect(phrase.value).toBe('1');
  fireEvent.change(phrase, { target: { value: '0' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.run' }));
  await waitFor(() => expect(fetched.some(call => call.url.endsWith('/check/keywords') && call.init?.method === 'POST')).toBe(true));
  const sent = JSON.parse(String(fetched.find(call => call.url.endsWith('/check/keywords') && call.init?.method === 'POST')?.init?.body));
  expect(sent.phraseColumn).toBe(0);
  expect(sent.volumeColumn).toBe(2);
  columns = { columns: [], phrase: -1, volume: -1 };
});

test('over the ceiling the button stays off and the sentence says what to do', async () => {
  serve(context({ maxPhrases: 2 }));
  show();
  await screen.findByText('app.check.list.title');
  fireEvent.change(box(), { target: { value: 'a\nb\nc' } });
  expect(screen.getByRole('status').textContent).toBe('app.check.count.over');
  expect(screen.getByRole('button', { name: 'app.check.run' }).hasAttribute('disabled')).toBe(true);
});

test('a header line of a Cerebro file is not a phrase', async () => {
  serve(context({ maxPhrases: 2 }));
  show();
  await screen.findByText('app.check.list.title');
  fireEvent.change(box(), { target: { value: 'Keyword Phrase,Search Volume\ndemomark mug,900\nlinen tumbler,40' } });
  expect(screen.getByRole('button', { name: 'app.check.run' }).hasAttribute('disabled')).toBe(false);
});

test('the answer is three groups with their counts; the reasons and the USPTO link are the server words', async () => {
  serve(context());
  show();
  await screen.findByText('app.check.list.title');
  fireEvent.change(box(), { target: { value: 'demomark mug\ndemomrk\nlinen tumbler' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.run' }));
  expect(await screen.findByRole('tab', { name: 'Không dùng 1' })).toBeTruthy();
  expect(screen.getByRole('tab', { name: 'Cần xem 1' })).toBeTruthy();
  expect(screen.getByRole('tab', { name: 'Dùng được 1' })).toBeTruthy();
  expect(screen.getByText(/Trùng nguyên từ/)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'app.check.uspto' }).getAttribute('href')).toContain('tsdr.uspto.gov');
  expect(JSON.parse(String(fetched.find(call => call.init?.method === 'POST')?.init?.body))).toEqual({ data: 'demomark mug\ndemomrk\nlinen tumbler', marketplace: 'ETSY', productType: '' });
  fireEvent.click(screen.getByRole('tab', { name: 'Dùng được 1' }));
  expect(screen.getByRole('link', { name: 'app.check.download' }).getAttribute('href')).toBe('/app-api/check/keywords/00000000-0000-4000-8000-0000000000aa/sheet?format=csv&group=CLEAR');
});

test('the copy button asks the server for the TSV of the group on show', async () => {
  const written: string[] = [];
  vi.stubGlobal('navigator', { clipboard: { writeText: async (text: string) => { written.push(text); } } });
  serve(context(), undefined, 'phrase\tgroup\treason\ndemomark mug\tKhông dùng\tTrùng nguyên từ\n');
  show();
  await screen.findByText('app.check.list.title');
  fireEvent.change(box(), { target: { value: 'demomark mug' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.run' }));
  await screen.findByRole('tab', { name: 'Không dùng 1' });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.copy' }));
  await waitFor(() => expect(written.length).toBe(1));
  expect(fetched.some(call => call.url.endsWith('/sheet?format=tsv&group=BLOCK'))).toBe(true);
  expect(written[0]).toContain('demomark mug\tKhông dùng');
});

test('"Báo nhầm" takes a short reason and posts the position of the finding', async () => {
  serve(context());
  show();
  await screen.findByText('app.check.list.title');
  fireEvent.change(box(), { target: { value: 'demomark mug' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.run' }));
  await screen.findByRole('tab', { name: 'Không dùng 1' });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.report' }));
  fireEvent.change(screen.getByLabelText('app.check.report.reason'), { target: { value: 'Đây là từ chung' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.report.send' }));
  await waitFor(() => expect(fetched.some(call => call.url.endsWith('/report'))).toBe(true));
  expect(JSON.parse(String(fetched.find(call => call.url.endsWith('/report'))?.init?.body))).toEqual({ position: 0, reason: 'Đây là từ chung' });
});

test('a refusal with a code shows the sentence for that code, not a generic failure', async () => {
  serve(context(), () => new Response(JSON.stringify({ code: 'phrase-daily-limit' }), { status: 429 }));
  show();
  await screen.findByText('app.check.list.title');
  fireEvent.change(box(), { target: { value: 'demomark mug' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.check.run' }));
  expect((await screen.findByRole('alert')).textContent).toBe('app.check.error.daily');
});

test('a feature that is off says so', async () => {
  serve(context({ state: 'DISABLED' }));
  show('/check/keywords');
  expect(await screen.findByText('app.check.state.disabled')).toBeTruthy();
});
