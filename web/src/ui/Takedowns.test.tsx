import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { Takedowns } from '../api/client';
import { TakedownsBlock, TakenDownNote } from './Takedowns';

const t = (key: string) => key;
afterEach(cleanup);

const takedowns = (extra: Partial<Takedowns> = {}): Takedowns => ({
  canRecord: true, marketplace: 'ETSY', today: '2026-12-22', noteMax: 300,
  reasons: [{ code: 'TRADEMARK', label: 'Trademark' }, { code: 'OTHER', label: 'Another reason' }],
  entries: [{ id: 'd1', facts: 'Trademark · 20/12/2026 · Etsy', note: 'second one', compared: 'compared with 1', recorded: 'Recorded 21/12/2026', undone: null }], ...extra,
});
type Picture = { id: string; label: string; design: boolean; elsewhere?: string | null };
const pictures: Picture[] = [{ id: 'a1', label: 'Mockup', design: false }, { id: 'a2', label: 'Design', design: true }];
const block = (given: Takedowns, record = vi.fn(), undo = vi.fn(), own = pictures) =>
  ({ record, undo, ...render(<TakedownsBlock t={t} takedowns={given} pictures={own} busy={false} record={record} undo={undo} />) });

it('records what was taken down with the designs chosen to begin with', async () => {
  const { container, record } = block(takedowns({ entries: [] }));
  expect(screen.getByText('app.takedown.none')).toBeDefined();
  expect((screen.getByRole('checkbox', { name: '1 · Mockup' }) as HTMLInputElement).checked).toBe(false);
  expect((screen.getByRole('checkbox', { name: '2 · Design' }) as HTMLInputElement).checked).toBe(true);
  const date = screen.getByLabelText('app.takedown.date') as HTMLInputElement;
  expect(date.max).toBe('2026-12-22');
  expect((screen.getByLabelText('app.takedown.marketplace') as HTMLSelectElement).value).toBe('ETSY');
  fireEvent.change(screen.getByLabelText('app.takedown.reason'), { target: { value: 'TRADEMARK' } });
  fireEvent.change(date, { target: { value: '2026-12-20' } });
  fireEvent.change(screen.getByLabelText('app.takedown.note'), { target: { value: 'first' } });
  expect((await axe(container)).violations).toEqual([]);
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(record).toHaveBeenCalledWith({ reason: 'TRADEMARK', date: '2026-12-20', marketplace: 'ETSY', note: 'first', pictures: ['a2'] });
});

it('chooses nothing of a listing without a design and says in how many other listings a picture is', async () => {
  const shared = 'Ảnh này đang có ở 2 listing khác';
  const { container, record } = block(takedowns({ entries: [] }), vi.fn(), vi.fn(),
    [{ id: 'a1', label: 'Mockup', design: false, elsewhere: shared }, { id: 'a2', label: 'Mockup', design: false, elsewhere: null }]);
  const chart = screen.getByRole('checkbox', { name: '1 · Mockup ' + shared }) as HTMLInputElement;
  const own = screen.getByRole('checkbox', { name: '2 · Mockup' }) as HTMLInputElement;
  expect([chart.checked, own.checked]).toEqual([false, false]);
  expect(screen.getAllByText(shared)).toHaveLength(1);
  expect((await axe(container)).violations).toEqual([]);
  // nothing chosen is sent as nothing chosen, and the server says so
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(record.mock.calls[0]?.[0]).toMatchObject({ pictures: [] });
  fireEvent.click(own);
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(record.mock.calls[1]?.[0]).toMatchObject({ pictures: ['a2'] });
});

it.each([[false, []], [true, ['a1']]])('asks about the only picture of a listing too (a design: %s)', (design, sent) => {
  const { record } = block(takedowns(), vi.fn(), vi.fn(), [{ id: 'a1', label: 'Picture', design }]);
  expect((screen.getByRole('checkbox', { name: '1 · Picture' }) as HTMLInputElement).checked).toBe(design);
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(record.mock.calls[0]?.[0]).toMatchObject({ pictures: sent });
});

it('sends no picture for a design check, which has one', () => {
  const { record } = block(takedowns(), vi.fn(), vi.fn(), []);
  expect(screen.queryByRole('checkbox')).toBeNull();
  fireEvent.submit(screen.getByRole('form', { name: 'app.takedown.submit' }));
  expect(record.mock.calls[0]?.[0]).toMatchObject({ pictures: null });
});

it('takes a takedown back only after a second click', () => {
  const { undo } = block(takedowns());
  fireEvent.click(screen.getByRole('button', { name: 'app.takedown.undo: Trademark · 20/12/2026 · Etsy' }));
  expect(undo).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'app.takedown.cancel' }));
  fireEvent.click(screen.getByRole('button', { name: /^app\.takedown\.undo: / }));
  fireEvent.click(screen.getByRole('button', { name: 'app.takedown.undo.confirm' }));
  expect(undo).toHaveBeenCalledWith('d1');
});

it('shows the history without the form to a person who may not record, and offers no second undo', () => {
  block(takedowns({ canRecord: false }));
  expect(screen.getByText('Trademark · 20/12/2026 · Etsy')).toBeDefined();
  expect(screen.queryByRole('form')).toBeNull();
  expect(screen.queryByRole('button')).toBeNull();
  cleanup();
  block(takedowns({ entries: [{ ...takedowns().entries[0]!, undone: 'Taken back 22/12/2026' }] }));
  expect(screen.getByText(/Taken back 22\/12\/2026/)).toBeDefined();
  expect(screen.queryByRole('button', { name: /^app\.takedown\.undo/ })).toBeNull();
});

it('links the design that was taken down only when the server gives the way to it', () => {
  const note = (href: string | null) => render(<MemoryRouter><TakenDownNote t={t} match={{ level: 'FIX', levelLabel: 'Cần sửa ngay', message: 'Giống thiết kế đã bị gỡ ngày 20/12/2026', href }} /></MemoryRouter>);
  note('/design-check/c9');
  expect(screen.getByText('Giống thiết kế đã bị gỡ ngày 20/12/2026')).toBeDefined();
  expect(screen.getByRole('link', { name: 'app.takedown.open' }).getAttribute('href')).toBe('/design-check/c9');
  cleanup();
  note(null);
  expect(screen.queryByRole('link')).toBeNull();
});
