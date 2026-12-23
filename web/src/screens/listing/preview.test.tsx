import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { axe } from 'vitest-axe';
import type { ListingPage } from '../../api/client';
import { discard, typeText } from '../../drafts';
import { amazon, etsy } from '../../preview/sample';
import { EditorHead } from './head';
import PreviewScreen from './preview';

const t = (key: string) => key;

function Where() {
  const location = useLocation();
  return <output data-testid="where">{location.pathname + location.search}</output>;
}

const queries = () => new QueryClient({ defaultOptions: { queries: { retry: false } } });

function show(path: string, answer: (path: string) => object | number = () => amazon, client = queries()) {
  const asked: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string) => {
    if (!input.includes('/preview')) return new Response('{}', { status: 404 });
    asked.push(input);
    const data = answer(input);
    return typeof data === 'number' ? new Response('{}', { status: data }) : new Response(JSON.stringify({ data }), { headers: { 'Content-Type': 'application/json' } });
  }));
  return { asked, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <Routes><Route path="/listings/:id/preview" element={<PreviewScreen t={t} />} /><Route path="*" element={<p>elsewhere</p>} /></Routes><Where /></MemoryRouter></QueryClientProvider>) };
}
const where = () => screen.getByTestId('where').textContent;

/** The window inside the frame, with what it was sent, and its word that it is there. */
async function theFrame() {
  const frame = await screen.findByTitle<HTMLIFrameElement>('app.preview.frame.title');
  const inside = { postMessage: vi.fn() };
  Object.defineProperty(frame, 'contentWindow', { value: inside });
  const say = (data: unknown, origin = window.location.origin, source: unknown = inside) => act(() => {
    window.dispatchEvent(new MessageEvent('message', { data, origin, source: source as Window }));
  });
  return { frame, sent: inside.postMessage.mock.calls, ready: () => say({ kind: 'listing-preview-ready' }), say };
}

beforeEach(() => vi.stubGlobal('ResizeObserver', class {
  constructor(private readonly changed: (entries: unknown[]) => void) {}
  observe() { this.changed([{ contentRect: { width: 960, height: 600 } }]); }
  disconnect() {}
}));
afterEach(() => { cleanup(); act(discard); vi.useRealTimers(); vi.unstubAllGlobals(); });

it('sends the listing to the frame when the frame says it is there, and to nobody else', async () => {
  const { container } = show('/listings/set/preview');
  const { frame, sent, ready, say } = await theFrame();
  expect(frame.getAttribute('src')).toBe('/app/preview-frame');
  say({ kind: 'listing-preview-ready' }, 'https://elsewhere.example');
  say({ kind: 'listing-preview-ready' }, window.location.origin, window);
  say('ready');
  expect(sent).toEqual([]);
  ready();
  expect(sent).toEqual([[{ kind: 'listing-preview-show', preview: amazon, layout: 'CLOTHING', marks: true, focus: null }, window.location.origin]]);
  // a frame that was loaded again is sent the listing again
  ready();
  expect(sent).toHaveLength(2);
  // 1280 px in a room of 960
  expect(frame.style.width).toBe('1280px');
  expect(frame.style.transform).toBe('scale(0.75)');
  expect(frame.style.height).toBe('800px');
  // the page inside the frame is the marketplace's, and no window here has loaded it
  expect((await axe(container, { iframes: false })).violations).toEqual([]);
});

it('is a tab only when it is on, and the row the address names goes along from tab to tab', () => {
  const head = (at: string, preview: boolean, tab: 'content' | 'images' | 'preview' = 'content') => render(<MemoryRouter initialEntries={[at]}>
    <EditorHead t={t} id="set" tab={tab} page={{ can: { preview, images: true } } as ListingPage} /></MemoryRouter>);
  for (const tab of ['content', 'images', 'preview'] as const) {
    head('/listings/set?row=red-m&device=phone', true, tab);
    expect(screen.getByRole('link', { name: 'app.listing.tab.content' }).getAttribute('href')).toBe('/listings/set?row=red-m');
    expect(screen.getByRole('link', { name: 'app.listing.images.open' }).getAttribute('href')).toBe('/listings/set/images?row=red-m');
    expect(screen.getByRole('link', { name: 'app.preview.tab' }).getAttribute('href')).toBe('/listings/set/preview?row=red-m');
    cleanup();
  }
  head('/listings/set', true);
  expect(screen.getByRole('link', { name: 'app.preview.tab' }).getAttribute('href')).toBe('/listings/set/preview');
  cleanup();
  head('/listings/set', false);
  expect(screen.queryByRole('link', { name: 'app.preview.tab' })).toBeNull();
});

it('says on every tab of the listing that text typed on the content is not saved', () => {
  const row = { id: 'red-m', version: 1, designText: '', cells: [{ value: 'Mug' }] };
  render(<MemoryRouter><EditorHead t={t} id="set" tab="preview" /></MemoryRouter>);
  const content = () => screen.getByRole('link', { name: /^app\.listing\.tab\.content/ }).textContent;
  expect(content()).not.toContain('app.listing.row.unsaved');
  act(() => typeText({ id: 'set', columns: [{ key: 'item_name' }], rows: [row] } as unknown as ListingPage, row as never, 'item_name', 'Mug', 'Blue mug'));
  expect(content()).toContain('app.listing.row.unsaved');
  act(discard);
  expect(content()).not.toContain('app.listing.row.unsaved');
});

it('keeps the choices in the address, and leaves the usual ones out of it', async () => {
  const { asked } = show('/listings/set/preview?project=one', path => path.includes('row=red-m') ? { ...amazon, row: 'red-m' } : amazon);
  const { frame, sent, ready } = await theFrame();
  ready();
  fireEvent.click(screen.getByRole('button', { name: 'app.preview.device.phone' }));
  expect(where()).toBe('/listings/set/preview?project=one&device=phone');
  expect(frame.style.width).toBe('390px');
  expect(frame.style.transform).toBe('scale(1)');
  fireEvent.click(screen.getByRole('button', { name: 'app.preview.device.desktop' }));
  fireEvent.change(screen.getByRole('combobox', { name: 'app.preview.layout' }), { target: { value: 'HOME_VERTICAL' } });
  fireEvent.click(screen.getByRole('checkbox', { name: 'app.preview.marks' }));
  expect(where()).toBe('/listings/set/preview?project=one&layout=HOME_VERTICAL&marks=off');
  expect(sent.at(-1)?.[0]).toMatchObject({ layout: 'HOME_VERTICAL', marks: false });
  const rows = screen.getByRole<HTMLSelectElement>('combobox', { name: 'app.preview.row' });
  expect([...rows.options].map(option => option.text)).toEqual(['app.preview.row.parent', 'Red / S · JRS-1-RS', 'Red / M · JRS-1-RM']);
  fireEvent.change(rows, { target: { value: 'red-m' } });
  await waitFor(() => expect(asked.at(-1)).toContain('/listings/set/preview?row=red-m'));
  await waitFor(() => expect(sent.at(-1)?.[0]).toMatchObject({ preview: { row: 'red-m' }, layout: 'HOME_VERTICAL' }));
  // the same frame all along: it is not loaded again for a choice
  expect(screen.getByTitle('app.preview.frame.title')).toBe(frame);
});

it('opens as the address says, and has no layout and no variation to choose for a listing of Etsy', async () => {
  show('/listings/mug/preview?device=phone&layout=HOME_VERTICAL&marks=off', () => etsy);
  const { sent, ready } = await theFrame();
  ready();
  expect(sent[0][0]).toMatchObject({ layout: null, marks: false });
  expect(screen.getByRole('button', { name: 'app.preview.device.phone' }).getAttribute('aria-pressed')).toBe('true');
  expect(screen.queryByRole('combobox')).toBeNull();
  // the selling account decides on the marketplace: there is nothing to switch
  expect(screen.queryByText(/amazon|etsy/i)).toBeNull();
});

it('lists the issues by zone, leads each to its tab and scrolls the frame to the one that is chosen', async () => {
  show('/listings/set/preview?marks=off');
  const { sent, ready } = await theFrame();
  ready();
  const text = within(screen.getByRole('region', { name: 'app.preview.zone.text' }));
  expect(text.getAllByRole('listitem')).toHaveLength(3);
  expect(text.getAllByRole('link').map(link => link.getAttribute('href'))).toEqual(Array(3).fill('/listings/set?row=red-s'));
  // the third has no place on the page, and says so instead of leading to a wrong one
  expect(text.getAllByRole('button')).toHaveLength(2);
  expect(text.getByText('app.preview.issue.unmarked')).toBeDefined();
  const image = within(screen.getByRole('region', { name: 'app.preview.zone.image' }));
  expect(image.getByRole('link', { name: 'app.preview.issue.images' }).getAttribute('href')).toBe('/listings/set/images?row=red-s');
  expect(image.queryByRole('button')).toBeNull();

  const first = text.getByRole('button', { name: /Quiet Harbor is a registered mark/ });
  fireEvent.click(first);
  // the marks were off: a place that is not marked cannot be shown
  expect(where()).toBe('/listings/set/preview');
  expect(sent.at(-1)?.[0]).toMatchObject({ marks: true, focus: { issue: 1, turn: 1 } });
  expect(first.getAttribute('aria-pressed')).toBe('true');
  fireEvent.click(first);
  expect(sent.at(-1)?.[0]).toMatchObject({ focus: { issue: 1, turn: 2 } });
});

it('says that it draws the saved content, why there is no picture, what is missing and that a check is out of date', async () => {
  show('/listings/set/preview', () => ({ ...amazon, pictures: [], pictureNote: 'JRS-1-RS has no mockup yet.', issues: [], marks: [],
    missing: [{ field: 'brand', label: 'Brand' }], check: { state: 'STALE', level: null, line: 'The check is out of date.' } }));
  expect(await screen.findByText('app.preview.saved')).toBeDefined();
  expect(screen.getByText('JRS-1-RS has no mockup yet.')).toBeDefined();
  expect(within(screen.getByRole('region', { name: 'app.preview.missing' })).getByText('Brand')).toBeDefined();
  expect(screen.getByText('The check is out of date.')).toBeDefined();
  // nothing found is said of a check that holds, not of this one
  expect(screen.queryByText('app.preview.issues.none')).toBeNull();
});

it('leads an issue of a shared picture to the pictures of the parent, and calls nothing fine while those were not checked in full', async () => {
  const shared = { ...amazon.issues[3], number: 1, field: 'Text on the picture · 1 · Mockup · picture of the parent listing', row: 'set' };
  show('/listings/set/preview', () => ({ ...amazon, issues: [shared], marks: [], pictureNote: 'These are the shared pictures of the set.', buttonNote: 'Nobody can tell the button.' }));
  expect((await screen.findByRole('link', { name: 'app.preview.issue.images.shared' })).getAttribute('href')).toBe('/listings/set/images?row=set');
  expect(screen.getByText('These are the shared pictures of the set.')).toBeDefined();
  expect(screen.getByText('Nobody can tell the button.')).toBeDefined();
  cleanup();
  show('/listings/set/preview', () => ({ ...amazon, issues: [], marks: [], check: { ...amazon.check, level: null, sharedLine: 'The shared pictures were not checked in full.' } }));
  expect(await screen.findByText('The shared pictures were not checked in full.')).toBeDefined();
  expect(screen.queryByText('app.preview.issues.none')).toBeNull();
});

it('says that the frame did not load when it stays silent, until it speaks', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  show('/listings/set/preview');
  const { ready } = await theFrame();
  expect(screen.queryByRole('alert')).toBeNull();
  act(() => { vi.advanceTimersByTime(10_000); });
  expect(screen.getByRole('alert').textContent).toBe('app.preview.frame.failed');
  ready();
  expect(screen.queryByRole('alert')).toBeNull();
});

it('is read again each time it is opened, and never shows what was saved before', async () => {
  const client = queries();
  show('/listings/set/preview', () => amazon, client);
  await theFrame();
  cleanup();
  await new Promise(resolve => { setTimeout(resolve); });
  // the listing may have been saved meanwhile, and now it cannot be read
  show('/listings/set/preview', () => 500, client);
  expect(await screen.findByText('app.web.failed')).toBeDefined();
  expect(document.querySelector('iframe')).toBeNull();
});

it('shows neither a frame nor a name for a listing the person may not see', async () => {
  show('/listings/other/preview', () => 404);
  expect(await screen.findByText('app.listing.missing')).toBeDefined();
  expect(document.querySelector('iframe')).toBeNull();
});
