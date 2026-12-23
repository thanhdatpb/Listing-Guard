import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { BrowserRouter, Link, MemoryRouter, Route, Routes, useLocation } from 'react-router';
import { afterEach, beforeEach, expect, it } from 'vitest';
import type { ListingPage } from './api/client';
import { discard, editBody, typeText } from './drafts';
import { useLeaving } from './leave';

const row = { id: 'c1', version: 1, designText: '', cells: [{ value: 'Mug' }] };
const page = { id: 'set', columns: [{ key: 'title' }], rows: [row] } as unknown as ListingPage;
const type = () => act(() => typeText(page, row as never, 'title', 'Mug', 'Blue mug'));

/** A frame like the one of the app: it draws the page of the address it is told, and the links of its menu. */
function Frame() {
  const { location, question } = useLeaving(key => key);
  return <>
    <Link to="/listings/set/images?row=c1">pictures</Link> <Link to="/listings/c1">child</Link> <Link to="/overview">overview</Link>
    <Routes location={location}><Route path="/listings/:id/*" element={<Inside />} /><Route path="*" element={<p>elsewhere</p>} /></Routes>
    {question}
    <output data-testid="bar">{useLocation().pathname}</output>
  </>;
}
const Inside = () => <p>at {useLocation().pathname}</p>;
const show = (router: ReactNode) => render(router);
const bar = () => screen.getByTestId('bar').textContent;

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function showModal() { this.setAttribute('open', ''); };
  HTMLDialogElement.prototype.close = function close() { this.removeAttribute('open'); };
});
afterEach(() => { cleanup(); act(discard); });

it('lets a person go anywhere while nothing is typed, and from tab to tab and row to row with text that is not saved', () => {
  show(<MemoryRouter initialEntries={['/listings/set']}><Frame /></MemoryRouter>);
  fireEvent.click(screen.getByText('overview'));
  expect(screen.getByText('elsewhere')).toBeDefined();
  fireEvent.click(screen.getByText('child'));
  type();
  fireEvent.click(screen.getByText('pictures'));
  expect(screen.getByText('at /listings/set/images')).toBeDefined();
  fireEvent.click(screen.getByText('child'));
  expect(screen.getByText('at /listings/c1')).toBeDefined();
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(editBody(page).rows).toHaveLength(1);
});

it('asks before the listing is left: the page stays until the answer, and the text goes only with a yes', () => {
  show(<MemoryRouter initialEntries={['/listings/set']}><Frame /></MemoryRouter>);
  type();
  fireEvent.click(screen.getByText('overview'));
  expect(screen.getByRole('dialog', { name: 'app.listing.leave.title' })).toBeDefined();
  expect(screen.getByText('at /listings/set')).toBeDefined();
  // the question starts on the answer that loses nothing
  expect(document.activeElement?.textContent).toBe('app.listing.leave.stay');
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.leave.stay' }));
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(bar()).toBe('/listings/set');
  expect(editBody(page).rows).toHaveLength(1);

  fireEvent.click(screen.getByText('overview'));
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.leave.go' }));
  expect(screen.getByText('elsewhere')).toBeDefined();
  expect(bar()).toBe('/overview');
  expect(editBody(page).rows).toHaveLength(0);
});

it('asks at the back button of the browser too, and goes forward again when the person stays', async () => {
  window.history.replaceState(null, '', '/overview');
  show(<BrowserRouter><Frame /></BrowserRouter>);
  fireEvent.click(screen.getByText('pictures'));
  type();
  act(() => { window.history.back(); });
  expect(await screen.findByRole('dialog')).toBeDefined();
  expect(window.location.pathname).toBe('/overview');
  expect(screen.getByText('at /listings/set/images')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.listing.leave.stay' }));
  await waitFor(() => expect(window.location.pathname + window.location.search).toBe('/listings/set/images?row=c1'));
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(editBody(page).rows).toHaveLength(1);
});

it('lets the browser ask when the whole page goes, only while there is text to lose', () => {
  show(<MemoryRouter initialEntries={['/listings/set']}><Frame /></MemoryRouter>);
  const leave = () => {
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    return event.defaultPrevented;
  };
  expect(leave()).toBe(false);
  type();
  expect(leave()).toBe(true);
  act(discard);
  expect(leave()).toBe(false);
});
