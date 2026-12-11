import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import { FrameView } from './App';
import { request, translator } from './api/client';
import { Search } from './Search';
import type { Frame } from './api/client';

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('the role menu, project and fallback link come from nav', async () => {
  const frame: Frame = {
    csrfToken: 'masked',
    nav: {
      home: '/app/listings', locale: 'vi', project: 'all', roleLabel: 'Người bán', clientDisplayName: 'Acme Studio', displayName: 'Minh Anh',
      screens: { LISTINGS: true },
      viewer: { email: 'seller@example.test', accountId: 'sample', clientRole: { code: 'MEMBER', label: 'Thành viên' }, projects: [] },
      groups: [{ item: { code: 'LISTINGS', label: 'Listing' }, counts: [2],
        tabs: [{ item: { code: 'LISTINGS', label: 'Listing' }, href: '/app/listings', classicHref: '/console/workspace' }] },
      // a screen that has no React version yet leads to its page of the console
      { item: { code: 'REVIEW', label: 'Duyệt' }, counts: [],
        tabs: [{ item: { code: 'REVIEW', label: 'Duyệt' }, href: '/app/review', classicHref: '/console/workspace/review' }] }],
    },
  };
  const words = {
    'app.web.skip': 'Đến nội dung', 'app.web.personal': 'Menu cá nhân', 'app.web.navigation': 'Điều hướng chính',
    'app.web.project': 'Project', 'app.web.all': 'Toàn bộ project', 'app.web.language': 'Ngôn ngữ',
    'app.web.logout': 'Đăng xuất', 'app.web.loading': 'Đang tải', 'app.web.wait': 'Màn này đang được chuẩn bị.',
    'app.web.back': 'Về bản cũ', 'app.web.skip.actions': 'Đến thanh thao tác', 'app.web.search': 'Tìm nhanh', 'app.web.search.label': 'Tìm nhanh', 'app.web.close': 'Đóng',
  };
  const { container } = render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter basename="/app" initialEntries={['/app/review']}><FrameView frame={frame} t={translator(words)} /></MemoryRouter>
    </QueryClientProvider>,
  );
  expect((await screen.findByRole('link', { name: 'Về bản cũ' })).getAttribute('href')).toBe('/console/workspace/review');
  expect(screen.getByRole('navigation').textContent).toContain('Listing2');
  // the button is the initial of the name the person goes by, not of the e-mail
  expect(screen.getByText('M', { selector: 'summary' }).getAttribute('aria-label')).toBe('Menu cá nhân');
  expect(screen.getByText('Minh Anh')).toBeTruthy();
  expect(screen.getByRole('combobox', { name: 'Project' })).toBeTruthy();
  // light or dark follows the system: the only choices are the project and, in the personal menu, the language
  expect([...container.querySelectorAll('select')].map(select => select.closest('label')?.textContent?.startsWith('Ngôn ngữ') ? 'language' : select.getAttribute('aria-label')))
    .toEqual(['Project', 'language']);
  expect(screen.getByRole('option', { name: 'Acme Studio · Toàn bộ project' })).toBeTruthy();
  expect((await axe(container, { rules: { "color-contrast": { enabled: false } } })).violations).toEqual([]);
});

test('a missing message displays its key and logs a warning', () => {
  const warning = vi.spyOn(console, 'warn').mockImplementation(() => {});
  expect(translator({})('app.missing')).toBe('app.missing');
  expect(warning).toHaveBeenCalledWith('Missing app message: app.missing');
});

test('401 sends the current address to the login page', async () => {
  const assign = vi.fn();
  vi.stubGlobal('window', { location: { pathname: '/app/listings', search: '?project=one', hash: '#main', assign } });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 401 })));
  await expect(request('/nav')).rejects.toMatchObject({ status: 401 });
  expect(assign).toHaveBeenCalledWith('/login?next=%2Fapp%2Flistings%3Fproject%3Done%23main');
});

test('unsafe methods carry the masked CSRF token in the agreed header', async () => {
  const fetch = vi.fn().mockResolvedValue(new Response(null, { status: 204 }));
  vi.stubGlobal('fetch', fetch);
  await request('/example', { method: 'PATCH' }, 'masked');
  expect(fetch.mock.calls[0][1].headers.get('X-XSRF-TOKEN')).toBe('masked');
  await expect(request('/example', { method: 'POST' })).rejects.toThrow('Missing app CSRF token');
  expect(fetch).toHaveBeenCalledTimes(1);
});

test('quick search offers the pages of the menu and the listings of the server; arrows choose and Enter opens', async () => {
  const fetched = vi.fn(async () => new Response(JSON.stringify({ data: { hits: [{ href: '/console/workspace/listings/1', sku: 'REV-1', title: 'Mug', note: 'Mug' }] } })));
  vi.stubGlobal('fetch', fetched);
  HTMLDialogElement.prototype.showModal = function showModal() { this.setAttribute('open', ''); };
  HTMLDialogElement.prototype.close = function close() { this.removeAttribute('open'); this.dispatchEvent(new Event('close')); };
  const assign = vi.fn();
  vi.spyOn(window, 'location', 'get').mockReturnValue({ ...window.location, assign });
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter>
    <Search project="all" pages={[{ href: '/app/review', label: 'Review' }]} t={key => key} />
  </MemoryRouter></QueryClientProvider>);
  fireEvent.keyDown(document, { key: 'k', ctrlKey: true });
  const input = screen.getByRole('combobox');
  expect(screen.getByRole('option', { name: 'Review' })).toBeTruthy();
  fireEvent.change(input, { target: { value: 'rev' } });
  expect(await screen.findByRole('option', { name: 'REV-1 Mug' })).toBeTruthy();
  expect(fetched).toHaveBeenCalledWith('/app-api/search?q=rev&project=all', expect.anything());
  fireEvent.keyDown(input, { key: 'ArrowDown' });
  expect(screen.getByRole('option', { name: 'REV-1 Mug' }).getAttribute('aria-selected')).toBe('true');
  fireEvent.keyDown(input, { key: 'Enter' });
  expect(assign).toHaveBeenCalledWith('/console/workspace/listings/1');
});
