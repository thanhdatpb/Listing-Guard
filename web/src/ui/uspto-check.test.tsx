import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import type { UsptoCheck } from '../api/client';
import { UsptoStatus, useUsptoPolling } from './UsptoCheck';

const t = (key: string) => key;
const filing = (extra: Partial<UsptoCheck> = {}): UsptoCheck => ({ serial: '90000001', status: 'Not checked again', detail: null, note: null, pending: false, ...extra });
const answer = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });
const ask = () => screen.getByRole('button', { name: 'app.uspto.check' }) as HTMLButtonElement;

function show(reply: () => Response) {
  vi.stubGlobal('fetch', vi.fn(async () => reply()));
  const client = new QueryClient();
  const changed = vi.fn();
  const drawn = (known: UsptoCheck) => <QueryClientProvider client={client}>
    <UsptoStatus t={t} csrf="token" filing={known} path="/trademark/uspto-check" changed={changed} /></QueryClientProvider>;
  const view = render(drawn(filing()));
  return { changed, draw: (known: UsptoCheck) => view.rerender(drawn(known)) };
}

afterEach(() => { cleanup(); vi.useRealTimers(); vi.unstubAllGlobals(); });

it('waits while the filing is checked and shows the result in place of what asking came to', async () => {
  const { changed, draw } = show(() => answer({ outcome: 'QUEUED', notice: 'Requested' }));
  fireEvent.click(ask());
  await waitFor(() => expect(changed).toHaveBeenCalledTimes(1));
  draw(filing({ note: 'Being checked', pending: true }));
  expect(screen.getByText('Requested')).toBeDefined();
  expect(ask().disabled).toBe(true);
  draw(filing({ status: 'No longer in force', detail: 'Status date 01/01/2026' }));
  expect(screen.getByText('No longer in force')).toBeDefined();
  expect(screen.getByText('Status date 01/01/2026')).toBeDefined();
  expect(screen.queryByText('Requested')).toBeNull();
  expect(ask().disabled).toBe(false);
});

it('says why nothing was asked, and says that asking failed', async () => {
  let reply = answer({ outcome: 'LIMITED', notice: 'Too many this hour' });
  show(() => reply);
  fireEvent.click(ask());
  expect(await screen.findByText('Too many this hour')).toBeDefined();
  expect(screen.getByText('Not checked again')).toBeDefined();
  expect(ask().disabled).toBe(false);
  reply = answer(null, 500);
  fireEvent.click(ask());
  expect((await screen.findByRole('alert')).textContent).toBe('app.uspto.error');
  expect(screen.getByText('Not checked again')).toBeDefined();
});

it('reads again every five seconds while a filing is being checked, for two minutes each time', () => {
  vi.useFakeTimers();
  const next = renderHook(() => useUsptoPolling()).result.current;
  expect(next('a', undefined)).toBe(false);
  expect(next('a', true)).toBe(5000);
  vi.advanceTimersByTime(119_999);
  expect(next('a', true)).toBe(5000);
  vi.advanceTimersByTime(1);
  expect(next('a', true)).toBe(false);
  // another query of the screen has its own two minutes
  expect(next('b', true)).toBe(5000);
  // the result came; somebody asks again later
  expect(next('a', false)).toBe(false);
  expect(next('a', true)).toBe(5000);
});
