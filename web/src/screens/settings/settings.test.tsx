import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import Settings from './index';

const t = (key: string) => key;
const form = (extra: object = {}) => ({
  id: 'rename', action: 'projects/update', title: 'Edit', submit: 'Save', confirm: null,
  fields: [{ name: 'id', type: 'hidden', label: '', value: 'p1', hint: null, max: 0, required: false, options: [] },
    { name: 'name', type: 'text', label: 'Name', value: 'Alpha', hint: null, max: 80, required: true, options: [] }], ...extra,
});
const page = (blocks: object[]) => ({ title: 'Projects', intro: 'Intro text', tabs: [], project: 'p1', projects: [{ value: 'p1', label: 'Alpha' }], links: [], blocks });
const block = (id: string, extra: object = {}) => ({ id, title: 'Block ' + id, note: null, figures: [], tables: [], forms: [], items: [], links: [], ...extra });
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data, csrfToken: 'tok' }), { status, headers: { 'Content-Type': 'application/json' } });

function show(answer: (path: string, init?: RequestInit) => Response, path = '/projects?id=p1') {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}><Settings t={t} csrf="tok" /></MemoryRouter></QueryClientProvider>) };
}

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('draws the page of the server and sends a form with the token, then shows the notice', async () => {
  const { container, fetcher } = show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: 'Saved.', error: null, next: null })
    : json(page([block('record', { forms: [form()] })])));
  expect(await screen.findByRole('heading', { level: 1, name: 'Projects' })).toBeDefined();
  expect(screen.getByText('Intro text')).toBeDefined();
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.change(screen.getByLabelText('Name'), { target: { value: 'Beta' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save' }));
  expect(await screen.findByText('Saved.')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => call[1]?.method === 'POST')!;
  expect(String(sent[0])).toContain('/app-api/settings/projects/update');
  expect(JSON.parse(String(sent[1]?.body))).toEqual({ values: { id: 'p1', name: 'Beta' } });
  expect(new Headers(sent[1]?.headers).get('X-XSRF-TOKEN')).toBe('tok');
});

it('asks before a form that cannot be taken back and sends nothing when the answer is no', async () => {
  const { fetcher } = show(() => json(page([block('danger', { forms: [form({ confirm: 'Remove this person?', submit: 'Remove' })] })])));
  fireEvent.click(await screen.findByRole('button', { name: 'Remove' }));
  expect(await screen.findByText('Remove this person?')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.settings.cancel' }));
  await waitFor(() => expect(screen.queryByText('Remove this person?')).toBeNull());
  expect(fetcher.mock.calls.some(call => call[1]?.method === 'POST')).toBe(false);
});

it('shows the refusal of the server in an alert', async () => {
  show((path, init) => init?.method === 'POST'
    ? json({ status: 'refused', notice: null, error: 'Name is taken.', next: null })
    : json(page([block('record', { forms: [form()] })])));
  fireEvent.click(await screen.findByRole('button', { name: 'Save' }));
  expect((await screen.findByRole('alert')).textContent).toBe('Name is taken.');
});

it('tells a person who may not open the page, without the page', async () => {
  show(() => new Response('{}', { status: 404, headers: { 'Content-Type': 'application/problem+json' } }));
  expect(await screen.findByText('app.settings.none')).toBeDefined();
});

it('sends the same fields to the second action of a form, the preview next to the save', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: null, error: null, next: null })
    : json(page([block('patterns', { forms: [form({ action: 'sku-patterns/save', submit: 'Save', alt: 'sku-patterns/preview', altLabel: 'Preview' })] })])));
  fireEvent.change(await screen.findByLabelText('Name'), { target: { value: '{BRAND}{MM}' } });
  fireEvent.click(screen.getByRole('button', { name: 'Preview' }));
  await waitFor(() => expect(fetcher.mock.calls.some(call => call[1]?.method === 'POST')).toBe(true));
  const sent = fetcher.mock.calls.find(call => call[1]?.method === 'POST')!;
  expect(String(sent[0])).toContain('/app-api/settings/sku-patterns/preview');
  expect(JSON.parse(String(sent[1]?.body))).toEqual({ values: { id: 'p1', name: '{BRAND}{MM}' } });
});

it('draws the links of a block: a page of the app is opened in place, a file is an ordinary download', async () => {
  show(() => json(page([block('account-a1', { links: [
    { label: 'Upload a template', href: '/app/import?mode=template&account=a1', current: false },
    { label: 'Download the file', href: '/app-api/settings/templates/t1/file', current: false }] })])), '/projects/accounts');
  const upload = await screen.findByRole('link', { name: 'Upload a template' });
  expect(upload.getAttribute('href')).toBe('/import?mode=template&account=a1');
  expect(screen.getByRole('link', { name: 'Download the file' }).getAttribute('href')).toBe('/app-api/settings/templates/t1/file');
});

it('asks the server for the accounts and for the requirements of the template in the address, with its filter and column', async () => {
  const { fetcher } = show(() => json(page([block('columns')])), '/projects/requirements?template=t1&level=REQUIRED&page=2&column=size_name&other=x');
  await screen.findByRole('heading', { level: 1, name: 'Projects' });
  expect(String(fetcher.mock.calls[0][0])).toBe('/app-api/settings/requirements?template=t1&level=REQUIRED&page=2&column=size_name');
  cleanup();
  const accounts = show(() => json(page([block('create')])), '/projects/accounts?project=p1');
  await screen.findByRole('heading', { level: 1, name: 'Projects' });
  expect(String(accounts.fetcher.mock.calls[0][0])).toBe('/app-api/settings/accounts');
});
