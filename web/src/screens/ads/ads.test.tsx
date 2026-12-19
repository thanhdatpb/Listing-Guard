import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import Ads from './index';
import { amount, newRow, pasteKeywords, withOperation } from './rows';

const t = (key: string) => key;
const account = '00000000-0000-4000-8000-00000000a001';
const id = '00000000-0000-4000-8000-00000000b001';
const base = '/app-api/ads/accounts/' + account;

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const setup = (write = true) => ({
  policy: { namingPattern: '[SKU]-[desc]', maxCampaigns: 200, brandKeywordLevel: 'WATCH', suggestedBidLevel: 'HIGH', roleMapping: 'PROJECT_ROLES',
    marketplaces: { US: { currency: 'USD', budgetMin: 1, budgetMax: 1000, bidMin: 0.02, bidMax: 10 } } },
  rights: { manage: false, write, writeAll: false, readAll: false },
  template: { uploadedAt: '19/12/2026 10:00', dialect: 'current', columns: [], validValues: { matchType: ['Exact'], biddingStrategy: ['Synthetic Fixed'] } },
  indexedEntities: 0, bids: null, sellers: [], product: 'SP', products: ['SP'],
});

/** Answers the ads routes from invented data and keeps what was posted. */
function server(over: { write?: boolean; batch?: object; findings?: object[]; results?: object; skus?: object[]; products?: string[] } = {}) {
  const posted: { url: string; method: string; body: unknown }[] = [];
  let saved: Record<string, unknown> | null = (over.batch as Record<string, unknown>) ?? null;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const method = init?.method ?? 'GET';
    const body = typeof init?.body === 'string' ? JSON.parse(init.body) as Record<string, unknown> : init?.body;
    if (method !== 'GET') posted.push({ url, method, body });
    const data = (value: unknown) => Response.json({ data: value });
    if (url === '/app-api/ads/accounts') return data([{ id: account, name: 'Synthetic shop', projectId: null }]);
    if (url === base + '/setup') return data({ ...setup(over.write), products: over.products ?? ['SP'] });
    if (url === base + '/setup?product=SD' || url === base + '/setup?product=SB') {
      return data({ ...setup(over.write), product: url.slice(-2), products: over.products ?? ['SP'],
        policy: { ...setup().policy, productLimits: {} },
        template: { uploadedAt: '19/12/2026 10:00', dialect: 'current', columns: [], validValues: { tactic: ['T00'], costType: ['cpx'] } } });
    }
    if (url === base + '/batches' && method === 'GET') return data([]);
    if (url === base + '/batches' || url === `${base}/batches/${id}?version=1`) {
      saved = { ...(body as object), id, accountId: account, status: 'DRAFT', version: 1 };
      return data(saved);
    }
    if (url === `${base}/batches/${id}`) return data(saved);
    if (url === `${base}/batches/${id}/validate`) {
      const findings = over.findings ?? [];
      return data({ findings, blocked: findings.some(finding => (finding as { level: string }).level === 'FIX') });
    }
    if (url === `${base}/batches/${id}/results`) return data({ result: over.results ?? null });
    if (url.startsWith(base + '/skus')) return data({ items: over.skus ?? [], total: 1, page: 0, pages: 1 });
    if (url === base + '/suggested-bids/fill') {
      const rows = (body as { rows: { entity: string }[] }).rows.map(row => (row.entity === 'KEYWORD' ? { ...row, bid: 0.6 } : row));
      return data({ rows, filled: 1, missing: [] });
    }
    return new Response('{}', { status: 404 });
  }));
  return posted;
}

const open = (search = '') => render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/ads' + search]}>
  <Ads t={t} csrf="synthetic" />
</MemoryRouter></QueryClientProvider>);

test('a new batch is saved and checked, and cannot be exported while something must be fixed now', async () => {
  const posted = server({ findings: [{ rowId: null, level: 'FIX', code: 'empty-batch', message: 'Invented problem', matchedMark: null }] });
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'app.ads.new_batch' }));
  fireEvent.change(screen.getByLabelText('app.ads.batch_name'), { target: { value: 'Synthetic plan' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.ads.add_campaign' }));
  fireEvent.change(screen.getByLabelText('app.ads.campaign app.ads.campaigns 1'), { target: { value: 'Synthetic campaign' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.ads.check' }));
  expect(await screen.findByText(/Invented problem/)).toBeTruthy();
  expect(screen.getByRole('button', { name: 'app.ads.export' })).toHaveProperty('disabled', true);
  expect(posted.map(call => call.url)).toEqual([base + '/batches', `${base}/batches/${id}/validate`]);
  const draft = posted[0].body as { name: string; marketplace: string; rows: { campaign: string; targeting: string }[] };
  expect(draft).toMatchObject({ name: 'Synthetic plan', marketplace: 'US' });
  expect(draft.rows[0]).toMatchObject({ campaign: 'Synthetic campaign', targeting: 'MANUAL' });
});

test('a clean check opens the export, a change closes it again, and the findings of a row stand under it', async () => {
  const row = newRow('CAMPAIGN', { campaign: 'Synthetic campaign', targeting: 'MANUAL' });
  server({ batch: { id, accountId: account, name: 'Saved plan', marketplace: 'US', status: 'DRAFT', version: 1, rows: [row] },
    findings: [{ rowId: row.id, level: 'WATCH', code: 'naming', message: 'Invented naming note', matchedMark: null }] });
  open(`?batch=${id}`);
  fireEvent.click(await screen.findByRole('button', { name: 'app.ads.check' }));
  await waitFor(() => expect(screen.getByRole('button', { name: 'app.ads.export' })).toHaveProperty('disabled', false));
  expect(screen.getByRole('button', { name: 'app.ads.campaigns 1' })).toBeTruthy();
  expect(screen.getAllByText(/Invented naming note/)).toHaveLength(2);
  fireEvent.change(screen.getByLabelText('app.ads.batch_name'), { target: { value: 'Changed' } });
  expect(screen.getByRole('button', { name: 'app.ads.export' })).toHaveProperty('disabled', true);
});

test('pasted keywords are added, their bids filled at the level of the account, and a SKU that cannot be used says why', async () => {
  const rows = [newRow('CAMPAIGN', { campaign: 'C', targeting: 'MANUAL' }), newRow('AD_GROUP', { campaign: 'C', adGroup: 'G', bid: 0.2 })];
  const posted = server({ batch: { id, accountId: account, name: 'Plan', marketplace: 'US', status: 'DRAFT', version: 1, rows },
    skus: [{ sku: 'SYN-1', state: 'NOT_LIVE', risk: 'OK', live: false, usable: false, reason: 'Invented reason' }] });
  open(`?batch=${id}`);
  const keywords = within(await screen.findByRole('region', { name: 'app.ads.keywords' }));
  fireEvent.change(keywords.getByLabelText('app.ads.into_campaign'), { target: { value: 'C' } });
  fireEvent.change(keywords.getByLabelText('app.ads.paste_lines'), { target: { value: 'synthetic mug\texact\nbad bid\texact\t0,5' } });
  fireEvent.click(keywords.getByRole('button', { name: 'app.ads.add_keywords' }));
  expect(keywords.getByLabelText('app.ads.keyword app.ads.keywords 1')).toHaveProperty('value', 'synthetic mug');
  expect(keywords.getByRole('alert').textContent).toBe('app.ads.bad_lines');
  expect(keywords.getByLabelText('app.ads.bid_level')).toHaveProperty('value', 'HIGH');
  fireEvent.click(keywords.getByRole('button', { name: 'app.ads.fill_bids' }));
  await waitFor(() => expect(keywords.getByLabelText('app.ads.bid app.ads.keywords 1')).toHaveProperty('value', '0.6'));
  expect(posted[0].body).toMatchObject({ marketplace: 'US', level: 'HIGH' });

  const ads = screen.getByRole('region', { name: 'app.ads.product_ads' });
  const picker = ads.querySelector('details')!;
  picker.open = true;
  fireEvent(picker, new Event('toggle'));
  expect(await within(ads).findByText('Invented reason')).toBeTruthy();
});

test('an exported batch is read only, can be copied, and shows the errors of the results file', async () => {
  const row = newRow('CAMPAIGN', { campaign: 'C', targeting: 'MANUAL' });
  server({ batch: { id, accountId: account, name: 'Sent', marketplace: 'US', status: 'EXPORTED', version: 2, rows: [row] },
    results: { id, rows: [{ fileRow: 2, rowId: row.id, code: 'E-1', message: 'Invented error', resolution: 'MATCHED' },
      { fileRow: 3, rowId: null, code: 'E-2', message: 'Invented stray', resolution: 'UNMATCHED' }] } });
  open(`?batch=${id}`);
  // the matched error stands under its row in the plan
  expect(await screen.findByText(/E-1 · Invented error/)).toBeTruthy();
  expect(screen.getByRole('button', { name: 'app.ads.copy' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'app.ads.check' })).toBeNull();
  expect(screen.getByLabelText('app.ads.batch_name').closest('fieldset')).toHaveProperty('disabled', true);
  fireEvent.click(screen.getByRole('tab', { name: 'app.ads.results' }));
  expect(screen.getByText(/Invented stray/)).toBeTruthy();
  expect(screen.getByText('app.ads.unmatched')).toBeTruthy();
});

test('a person who may only read gets no button that changes a batch', async () => {
  server({ write: false });
  open();
  expect(await screen.findByText('app.ads.no_batches')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'app.ads.new_batch' })).toBeNull();
});

test('pasted lines take the default match type, and an amount is a number with a decimal point or nothing', () => {
  const pasted = pasteKeywords('a mug\n\nb cup\tPhrase\t0.5', { campaign: 'C', adGroup: 'G', matchType: 'Exact', negative: false }, ['Exact', 'Phrase']);
  expect(pasted.rows.map(row => [row.keyword, row.matchType, row.bid])).toEqual([['a mug', 'Exact', null], ['b cup', 'Phrase', 0.5]]);
  expect(pasted.badLines).toEqual([]);
  expect([amount('1.20'), amount('1,2'), amount(''), amount('-1')]).toEqual([1.2, null, null, null]);
  expect(withOperation(newRow('CAMPAIGN', { targeting: 'MANUAL', budget: 2 }), 'UPDATE')).toMatchObject({ state: null, targeting: null, budget: 2 });
});

test('choosing Sponsored Display changes the fields, has no keywords and saves the product with its typed values', async () => {
  const posted = server({ products: ['SP', 'SB', 'SD'] });
  open();
  fireEvent.change(await screen.findByLabelText('app.ads.product'), { target: { value: 'SD' } });
  fireEvent.click(await screen.findByRole('button', { name: 'app.ads.new_batch' }));
  expect(screen.getByText('app.ads.no_limits')).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'app.ads.keywords' })).toBeNull();
  expect(screen.getByRole('region', { name: 'app.ads.targets' })).toBeTruthy();
  fireEvent.change(screen.getByLabelText('app.ads.batch_name'), { target: { value: 'Synthetic display' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.ads.add_campaign' }));
  expect(screen.queryByLabelText('app.ads.targeting app.ads.campaigns 1')).toBeNull();
  fireEvent.change(screen.getByLabelText('app.ads.tactic app.ads.campaigns 1'), { target: { value: 'T00' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.ads.save' }));
  await waitFor(() => expect(posted).toHaveLength(1));
  expect(posted[0].body).toMatchObject({ product: 'SD', rows: [{ targeting: null, extra: { tactic: 'T00' } }] });
});

test('Sponsored Brands takes typed creative fields, and an Update keeps only what says which target it is', async () => {
  server({ products: ['SP', 'SB'] });
  open('?product=SB');
  fireEvent.click(await screen.findByRole('button', { name: 'app.ads.new_batch' }));
  expect(screen.getByText('app.ads.asset_note')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'app.ads.add_campaign' }));
  expect(screen.getByLabelText('app.ads.headline app.ads.campaigns 1')).toBeTruthy();
  expect(screen.getByLabelText('app.ads.budget_amount app.ads.campaigns 1')).toBeTruthy();
  const target = newRow('TARGET', { extra: { targetingExpression: 'x', headline: 'y' } });
  expect(withOperation(target, 'UPDATE', 'SB').extra).toEqual({ targetingExpression: 'x' });
});
