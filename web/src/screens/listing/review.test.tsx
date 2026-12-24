import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import ReviewPanelView from './review';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });
const comment = { id: 'c1', place: 'Title', author: 'lead@example.test', at: '01/12/2026 10:00', body: 'Name the size', resolved: false, resolvedBy: null, row: null, column: null, mayAct: true, replies: [] };
const panel = (extra: object = {}) => ({ id: 'l', statusCode: 'IN_REVIEW', waiting: true, sentBack: false, rowsNew: 0, rowsChanged: 0, canSend: false, resend: false, canTakeBack: true,
  reviewHref: '/app/review/l', sentBy: 'seller@example.test', sentAt: '01/12/2026', comments: [comment], open: 1, mayComment: true, ...extra });

function show(answer: (path: string, init?: RequestInit) => Response, extra: { dirty?: boolean } = {}) {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const changed = vi.fn();
  render(<QueryClientProvider client={client}><MemoryRouter><ReviewPanelView id="l" csrf="token" t={t} onChanged={changed} {...extra} /></MemoryRouter></QueryClientProvider>);
  return { fetcher, changed };
}

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('shows nothing when the listing has no review to speak of', async () => {
  const { fetcher } = show(() => json(panel({ waiting: false, comments: [], open: 0 })));
  await waitFor(() => expect(fetcher).toHaveBeenCalled());
  expect(screen.queryByRole('region')).toBeNull();
});

it('sends a set nobody has seen yet, and only what is saved', async () => {
  const { fetcher, changed } = show((path, init) => init?.method === 'POST' ? json({ message: 'sent', problem: null })
    : json(panel({ waiting: false, statusCode: 'DRAFT', canTakeBack: false, canSend: true, reviewHref: null, comments: [], open: 0, rowsNew: 3 })));
  expect(await screen.findByText(/app\.listing\.review\.draft/)).toBeDefined();
  expect(screen.queryByRole('button', { name: 'app.listing.review.resend' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.review.send' }));
  expect(await screen.findByText('sent')).toBeDefined();
  expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/review/l/resend'))).toBe(true);
  expect(changed).toHaveBeenCalled();
});

it('sends again what a reviewer sent back, also the first time, but not while there is text to save', async () => {
  const back = panel({ waiting: false, statusCode: 'CHANGES_REQUESTED', sentBack: true, canTakeBack: false, canSend: true, reviewHref: null });
  show(() => json(back), { dirty: true });
  const button = await screen.findByRole('button', { name: 'app.listing.review.resend' }) as HTMLButtonElement;
  expect(button.disabled).toBe(true);
  expect(screen.getByText('app.listing.review.needsave')).toBeDefined();
  cleanup();
  show(() => json(back));
  expect((await screen.findByRole('button', { name: 'app.listing.review.resend' }) as HTMLButtonElement).disabled).toBe(false);
});

it('lets the sender take the set back and tell the list', async () => {
  const { fetcher, changed } = show((path, init) => init?.method === 'POST' ? json({ message: 'taken back', problem: null }) : json(panel()));
  fireEvent.click(await screen.findByRole('button', { name: 'app.listing.review.withdraw' }));
  expect(await screen.findByText('taken back')).toBeDefined();
  expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/review/l/withdraw'))).toBe(true);
  expect(changed).toHaveBeenCalled();
});

it('answers and closes a comment of the reviewer', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? json({ message: 'ok', problem: null }) : json(panel()));
  fireEvent.click(await screen.findByRole('button', { name: 'app.listing.review.reply' }));
  fireEvent.change(screen.getByLabelText('app.listing.review.reply.body'), { target: { value: 'Done' } });
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.review.reply.send' }));
  await waitFor(() => expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/review/l/comments'))).toBe(true));
  const sent = fetcher.mock.calls.find(call => String(call[0]).endsWith('/review/l/comments'))![1] as RequestInit;
  expect(JSON.parse(String(sent.body))).toEqual({ replyTo: 'c1', body: 'Done' });
  fireEvent.click(await screen.findByRole('button', { name: 'app.listing.review.resolve' }));
  await waitFor(() => expect(fetcher.mock.calls.some(call => String(call[0]).endsWith('/review/l/comments/c1'))).toBe(true));
});
