import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Import from '.';

const t = (key: string) => key;
const stage = '00000000-0000-4000-8000-00000000f001';
const account = '00000000-0000-4000-8000-00000000e001';

const start = {
  accounts: [{ code: account, label: 'Synthetic shop' }], kinds: [{ code: 'AMAZON_BULK', label: 'Amazon bulk' }], statuses: [{ code: 'DRAFT', label: 'Draft' }],
  owners: [{ code: '', label: 'Nobody' }, { code: 'me', label: 'me@example.test' }], me: 'me', maxRows: 2000, maxMegabytes: 20, canTemplate: true, chooseOwner: true,
};
const sheet = {
  fileName: 'synthetic.tsv', sheets: ['Sheet1'], sheet: 'Sheet1', fieldRow: 3, firstDataRow: 4, headerGuessed: true, guessConfident: true, macro: false,
  letters: ['A', 'B'], preview: [{ number: 3, cells: ['item_sku', 'item_name'] }], columns: [{ index: 0, label: 'A — item_sku' }], skuColumn: 0,
};
const mapping = {
  kindLabel: 'Amazon bulk', readOnly: false, hasTemplate: false, separators: [], separatorOptions: [],
  rows: [{ index: 0, letters: 'A', header: 'item_sku', target: 'sku', origin: 'guessed' }, { index: 1, letters: 'B', header: 'item_name', target: '', origin: 'none' }],
  targets: [{ code: '', label: 'Keep as it is' }, { code: 'sku', label: 'SKU' }, { code: 'title', label: 'Title' }],
};
const plan = {
  kindLabel: 'Amazon bulk', templateAction: 'A template is made', rows: 2, created: 1, updated: 1, unchanged: 0, errors: 0, blocking: null, canWrite: true,
  issues: [], moreIssues: 0, warnings: [], moreWarnings: 0, notes: [],
  edited: [{ line: 5, sku: 'SKU-2', change: 'Edited', when: '01/12/2026 10:00', overwrite: false, parentOfOthers: false }],
};

let calls: { url: string; init?: RequestInit }[] = [];

function serve(answers: Record<string, () => Response> = {}) {
  calls = [];
  const data = (value: unknown) => () => Response.json({ data: value });
  const routes: Record<string, () => Response> = {
    '/app-api/import/files': data({ stage }), '/app-api/import/sheet': data(sheet), '/app-api/import/mapping': data(mapping),
    '/app-api/import/preview': data(plan), '/app-api/import/commit': data({ message: 'Written: 1 new, 1 updated.', warning: null }), ...answers,
  };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (init?.method === 'DELETE') return new Response(null, { status: 204 });
    return (routes[url] ?? data(start))();
  }));
}

const show = () => render(<QueryClientProvider client={new QueryClient()}><MemoryRouter><Import t={t} csrf="synthetic" /></MemoryRouter></QueryClientProvider>);
const call = (url: string) => calls.find(item => item.url === url)!.init!;
const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }));

async function paste() {
  fireEvent.change(await screen.findByLabelText('app.import.paste'), { target: { value: 'item_sku\titem_name' } });
  press('app.import.next');
  await screen.findByText('synthetic.tsv');
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('takes a file through the four steps and sends the choices again with each one', async () => {
  serve();
  const { container } = show();
  await paste();
  expect(screen.getByRole('list', { name: 'app.import.steps' }).querySelectorAll('[data-complete]')).toHaveLength(1);
  const upload = call('/app-api/import/files').body as FormData;
  expect([upload.get('mode'), upload.get('account'), upload.get('kind'), upload.get('text')]).toEqual(['import', account, 'AMAZON_BULK', 'item_sku\titem_name']);
  expect(new Headers(call('/app-api/import/files').headers).get('X-XSRF-TOKEN')).toBe('synthetic');

  press('app.import.next');
  // both selects carry the same words here, because the translator of the test returns the key
  const targets = await screen.findAllByRole('combobox', { name: 'app.import.target.for' });
  fireEvent.change(targets[1], { target: { value: 'title' } });
  press('app.import.columns.next');
  fireEvent.click(await screen.findByRole('checkbox', { name: 'app.import.edited.row' }));
  expect(container.querySelectorAll('[data-primary]')).toHaveLength(1);
  expect((await axe(container)).violations).toEqual([]);
  press('app.import.commit');

  expect((await screen.findByRole('status')).textContent).toBe('Written: 1 new, 1 updated.');
  expect(JSON.parse(call('/app-api/import/commit').body as string)).toMatchObject({
    stage, account, kind: 'AMAZON_BULK', owner: 'me', status: 'DRAFT', sheet: 'Sheet1', fieldRow: 3, firstDataRow: 4, skuColumn: 0,
    columns: { 0: 'sku', 1: 'title' }, overwriteLines: [5],
  });
});

test('shows the words of a refusal and goes back to the file when it expired', async () => {
  serve({
    '/app-api/import/mapping': () => Response.json({ code: 'stage.expired', detail: 'The file waited too long. Choose it again.' }, { status: 422 }),
  });
  show();
  await paste();
  press('app.import.next');

  expect((await screen.findByRole('alert')).textContent).toBe('The file waited too long. Choose it again.');
  expect(screen.getByLabelText('app.import.account')).toBeDefined();
});

test('asks for a file before anything is sent, and throws the file away on cancel', async () => {
  serve();
  show();
  await screen.findByLabelText('app.import.account');
  press('app.import.next');
  expect(screen.getByRole('alert').textContent).toBe('app.import.required');
  expect(calls.map(item => item.url)).toEqual(['/app-api/import?mode=import&project=']);

  await paste();
  press('app.import.cancel');
  await waitFor(() => expect(calls.some(item => item.url === '/app-api/import/files/' + stage && item.init?.method === 'DELETE')).toBe(true));
});
