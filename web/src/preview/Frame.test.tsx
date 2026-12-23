import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { Frame } from './Frame';
import { amazon, etsy } from './sample';
import type { Shown } from './protocol';

const page = { postMessage: vi.fn() };
const show = (over: Partial<Shown> = {}): Shown => ({ kind: 'listing-preview-show', preview: amazon, layout: 'CLOTHING', marks: true, focus: null, ...over });
const send = (data: unknown, origin = window.location.origin, source: unknown = page) => act(() => {
  window.dispatchEvent(new MessageEvent('message', { data, origin, source: source as Window }));
});

beforeEach(() => {
  vi.spyOn(window, 'parent', 'get').mockReturnValue(page as unknown as Window);
  vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener: () => {}, removeEventListener: () => {} }));
  vi.stubGlobal('IntersectionObserver', class { observe() {} disconnect() {} });
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); page.postMessage.mockClear(); });

it('says that it is there to its own origin only, and draws nothing before it is sent a listing', () => {
  const { container } = render(<Frame />);
  expect(page.postMessage.mock.calls).toEqual([[{ kind: 'listing-preview-ready' }, window.location.origin]]);
  expect(container.textContent).toBe('');
});

it('draws what the page around it sends, and takes no message from another origin or another window', () => {
  const { container } = render(<Frame />);
  send(show(), 'https://elsewhere.example');
  send(show(), window.location.origin, { postMessage() {} });
  send(show(), window.location.origin, null);
  for (const odd of ['text', null, { kind: 'other' }]) send(odd);
  expect(container.textContent).toBe('');
  send(show());
  expect(screen.getAllByRole('heading', { level: 1, name: 'Quiet Harbor jersey for game day' }).length).toBeGreaterThan(0);
  // a later message of a stranger changes nothing
  send(show({ preview: etsy }), 'https://elsewhere.example');
  expect(screen.queryByText('Slow morning mug')).toBeNull();
  send(show({ preview: etsy, layout: null }));
  expect(screen.getByRole('heading', { level: 1, name: 'Slow morning mug' })).toBeDefined();
});

it('listens to nobody when it is opened by itself', () => {
  vi.spyOn(window, 'parent', 'get').mockReturnValue(window);
  const { container } = render(<Frame />);
  send(show(), window.location.origin, window);
  expect(container.textContent).toBe('');
});

it('marks the places of the issues only when asked to, and scrolls to the one that was chosen, each time it is', () => {
  const scrolled = vi.fn();
  Element.prototype.scrollIntoView = scrolled;
  // the title is drawn twice, and the one of the other width has no box
  vi.spyOn(Element.prototype, 'getClientRects').mockImplementation(function (this: Element) {
    return (this.closest('.hidden') ? [{}] : []) as unknown as DOMRectList;
  });
  const { container } = render(<Frame />);
  send(show({ marks: false }));
  expect(container.querySelector('mark')).toBeNull();
  send(show({ focus: { issue: 1, turn: 1 } }));
  expect(scrolled).toHaveBeenCalledTimes(1);
  expect(scrolled.mock.contexts[0]).toBe(container.querySelector('.hidden mark'));
  expect(container.querySelectorAll('mark[data-focus]')).toHaveLength(2);
  // another layout is not another choice
  send(show({ layout: 'HOME_VERTICAL', focus: { issue: 1, turn: 1 } }));
  expect(scrolled).toHaveBeenCalledTimes(1);
  send(show({ focus: { issue: 1, turn: 2 } }));
  expect(scrolled).toHaveBeenCalledTimes(2);
  // an issue chosen while nothing is marked: the marks come with the message after the one that asks for it
  send(show({ marks: false, focus: { issue: 1, turn: 3 } }));
  expect(scrolled).toHaveBeenCalledTimes(2);
  send(show({ focus: { issue: 1, turn: 3 } }));
  expect(scrolled).toHaveBeenCalledTimes(3);
  // another listing of the set starts to count again
  send(show());
  send(show({ focus: { issue: 1, turn: 1 } }));
  expect(scrolled).toHaveBeenCalledTimes(4);
});

it('leads nowhere: no link is followed and no form is sent', () => {
  render(<Frame />);
  send(show());
  // fireEvent answers false when the default was prevented
  expect(fireEvent.click(screen.getByRole('link', { name: 'Secure transaction' }))).toBe(false);
  expect(fireEvent(screen.getByRole('link', { name: 'Secure transaction' }), new MouseEvent('auxclick', { bubbles: true, cancelable: true, button: 1 }))).toBe(false);
  const form = document.body.appendChild(document.createElement('form'));
  expect(fireEvent.submit(form)).toBe(false);
  form.remove();
  // a control of the page itself still works
  expect(fireEvent.click(screen.getByRole('button', { name: 'Picture 2' }))).toBe(true);
  expect(screen.getByRole('button', { name: 'Picture 2' }).getAttribute('aria-pressed')).toBe('true');
});
