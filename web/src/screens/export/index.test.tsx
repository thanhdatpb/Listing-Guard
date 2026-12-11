import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Export from '.';

const t = (key: string) => key;
const account = '00000000-0000-4000-8000-00000000e001';

const form = {
  accounts: [{ code: account, label: 'Synthetic shop (txt)', disabled: false }], account, status: 'READY_TO_EXPORT',
  statuses: [{ code: 'READY_TO_EXPORT', label: 'Ready', disabled: false }], owners: [{ code: '', label: 'Anyone', disabled: false }],
  maxListings: 500, escapeShown: true, log: [{ when: '01/12/2026 10:00', format: 'TXT', template: 'v1 Amazon bulk', listings: 2, blocked: 0, by: 'me@example.test' }],
  templates: [{ label: 'v1 Amazon bulk', href: '/app-api/export/templates/1/file' }], sets: true,
};
const plan = (medium: string) => ({
  account, exportable: 2, canExport: true, notices: [], problems: [], counts: [{ label: 'Listings exported', value: 2 }], groups: [], warnings: [], held: [], heldTotal: 0,
  kind: 'BULK', kinds: [{ code: 'BULK', label: 'Bulk', disabled: false }], medium,
  media: [{ code: 'TXT', label: 'Text file', disabled: false }, { code: 'CLIPBOARD', label: 'Paste', disabled: false }],
  mediumNotes: [], versions: [], templateId: '', encoding: 'UTF-8', encodings: [{ code: 'UTF-8', label: 'UTF-8', disabled: false }],
  withHeader: true, checkValues: false, escape: true,
});

let calls: { url: string; body: Record<string, unknown> }[] = [];

function serve(file?: () => Response) {
  calls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const body = init?.body ? JSON.parse(init.body as string) : {};
    calls.push({ url, body });
    if (url === '/app-api/export/preview') return Response.json({ data: plan(body.medium ?? 'TXT') });
    if (url === '/app-api/export/paste') return Response.json({ data: { text: 'IX-1\nIX-2', notes: ['Listings exported: 2'] } });
    if (url === '/app-api/export/file') return file!();
    return Response.json({ data: form });
  }));
}

const show = () => render(<QueryClientProvider client={new QueryClient()}>
  <MemoryRouter initialEntries={['/export?account=' + account]}><Export t={t} csrf="synthetic" /></MemoryRouter>
</QueryClientProvider>);

/** Asks for the preview, then confirms the export of what it shows. */
async function exportAfterPreview(button: string) {
  fireEvent.click(await screen.findByRole('button', { name: 'app.export.preview' }));
  fireEvent.click(await screen.findByRole('button', { name: button }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'app.export.confirm.yes' }));
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

test('downloads the file the server names, with the count that was shown', async () => {
  serve(() => new Response('item_sku\nIX-1', { headers: { 'Content-Disposition': 'attachment; filename="synthetic.txt"' } }));
  URL.createObjectURL = vi.fn(() => 'blob:synthetic');
  URL.revokeObjectURL = vi.fn();
  const clicked: string[] = [];
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { clicked.push(this.download); });
  const { container } = show();
  await screen.findByRole('table', { name: 'app.export.log' });

  await exportAfterPreview('app.export.go.file');

  await waitFor(() => expect(clicked).toEqual(['synthetic.txt']));
  expect(calls.find(call => call.url === '/app-api/export/file')!.body).toMatchObject({ account, status: 'READY_TO_EXPORT', medium: 'TXT', confirm: 2 });
  expect((await axe(container)).violations).toEqual([]);
});

test('shows the text to paste when that form is chosen', async () => {
  serve();
  const { container } = show();
  fireEvent.click(await screen.findByRole('button', { name: 'app.export.preview' }));
  fireEvent.click(await screen.findByRole('radio', { name: 'Paste' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.export.go.paste' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'app.export.confirm.yes' }));

  expect(await screen.findByRole('textbox', { name: 'app.export.paste' })).toHaveProperty('value', 'IX-1\nIX-2');
  expect(container.querySelectorAll('[data-primary]')).toHaveLength(1);
});

test('says why an export was refused and asks the server again when the listings changed', async () => {
  serve(() => Response.json({ code: 'export.changed', detail: 'The listings changed. Read them again.' }, { status: 422 }));
  show();

  await exportAfterPreview('app.export.go.file');

  expect((await screen.findByRole('alert')).textContent).toBe('The listings changed. Read them again.');
  await waitFor(() => expect(calls.filter(call => call.url === '/app-api/export/preview')).toHaveLength(2));
});
