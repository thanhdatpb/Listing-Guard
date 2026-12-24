import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import { FrameView } from './App';
import { request, translator } from './api/client';
import { Search } from './Search';
import type { Frame } from './api/client';

// the shell only has to choose the screen here: what a screen shows has its own tests
vi.mock('./screens/import', () => ({ default: () => <p>the import</p> }));
vi.mock('./screens/export/sets', () => ({ default: () => <p>the export of sets</p> }));
vi.mock('./screens/settings', () => ({ default: ({ title }: { title?: string }) => <><p>the settings</p><p>named {title}</p></> }));
vi.mock('./screens/overview/report', () => ({ default: () => <p>the report</p> }));

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('the role menu and project come from nav', async () => {
  const frame: Frame = {
    csrfToken: 'masked',
    nav: {
      home: '/app/listings', locale: 'vi', project: 'all', roleLabel: 'Người bán', clientDisplayName: 'Acme Studio', displayName: 'Minh Anh',
      screens: { LISTINGS: true },
      viewer: { email: 'seller@example.test', accountId: 'sample', clientRole: { code: 'MEMBER', label: 'Thành viên' }, projects: [] },
      groups: [{ item: { code: 'LISTINGS', label: 'Listing' }, counts: [2], under: [],
        tabs: [{ item: { code: 'LISTINGS', label: 'Listing' }, href: '/app/listings' }] },
      // a screen that has no React version yet leads to its page of the console
      { item: { code: 'REVIEW', label: 'Duyệt' }, counts: [], under: [],
        tabs: [{ item: { code: 'REVIEW', label: 'Duyệt' }, href: '/app/review' }] }],
    },
  };
  const words = {
    'app.web.skip': 'Đến nội dung', 'app.web.personal': 'Menu cá nhân', 'app.web.navigation': 'Điều hướng chính',
    'app.web.project': 'Project', 'app.web.all': 'Toàn bộ project', 'app.web.language': 'Ngôn ngữ',
    'app.web.logout': 'Đăng xuất', 'app.web.loading': 'Đang tải',
    'app.web.skip.actions': 'Đến thanh thao tác', 'app.web.search': 'Tìm nhanh', 'app.web.search.label': 'Tìm nhanh', 'app.web.close': 'Đóng',
  };
  const { container } = render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter basename="/app" initialEntries={['/app/review']}><FrameView frame={frame} t={translator(words)} /></MemoryRouter>
    </QueryClientProvider>,
  );
  expect((await screen.findByRole('navigation')).textContent).toContain('Listing2');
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

const entry = (code: string, href: string, under: string[] = []) =>
  ({ item: { code, label: code }, tabs: [{ item: { code, label: code }, href }], counts: [], under });

/** The row as the server gives it: one link an entry, and the addresses that belong to it without one. */
function shell(path: string, groups: ReturnType<typeof entry>[]) {
  const frame: Frame = {
    csrfToken: 'masked',
    nav: {
      home: '/app/overview', locale: 'vi', project: 'all', roleLabel: 'Lead', clientDisplayName: 'Acme Studio', displayName: 'Minh Anh', screens: {}, groups,
      viewer: { email: 'lead@example.test', accountId: 'sample', clientRole: { code: 'MEMBER', label: 'Member' }, projects: [] },
    },
  };
  render(<QueryClientProvider client={new QueryClient()}>
    <MemoryRouter basename="/app" initialEntries={['/app' + path]}><FrameView frame={frame} t={key => key} /></MemoryRouter>
  </QueryClientProvider>);
}
const current = () => screen.getAllByRole('link').filter(link => link.getAttribute('aria-current') === 'page').map(link => link.textContent);
const active = () => [...document.querySelectorAll('.nav-group.active')].map(group => group.textContent);

const lead = [entry('PROJECT_STATUS', '/app/overview'), entry('LISTINGS', '/app/listings?project=one', ['/app/import', '/app/export']),
  entry('SETTINGS', '/app/projects/members?project=one', ['/app/projects'])];

test.each([
  ['/import', 'the import', 'LISTINGS'],
  ['/export/sets', 'the export of sets', 'LISTINGS'],
  ['/projects/brands', 'the settings', 'SETTINGS'],
  ['/projects', 'the settings', 'SETTINGS'],
])('%s has no link in the row: it opens and its entry is the current one', async (path, text, code) => {
  shell(path, lead);
  expect(await screen.findByText(text)).toBeTruthy();
  expect(screen.queryByText('app.web.missing')).toBeNull();
  expect(active()).toEqual([code]);
  // the link of the entry leads to another page, so it is not said to be this one
  expect(current()).toEqual([]);
});

test('a page of the row says it is the current one', async () => {
  shell('/projects/members', lead);
  expect(await screen.findByText('the settings')).toBeTruthy();
  expect(active()).toEqual(['SETTINGS']);
  expect(current()).toEqual(['SETTINGS']);
});

const page = (code: string, href: string) => ({ item: { code, label: code }, href });
const owner = [entry('PROJECT_STATUS', '/app/overview', ['/app/listings', '/app/export']), { ...entry('ADMIN', '/app/admin'), tabs: [
  page('ADMIN_HOME', '/app/admin'), page('PEOPLE', '/app/admin/people'), page('PROJECT_MEMBERS', '/app/projects/members'), page('PROJECTS', '/app/projects'),
  page('TRADEMARK_DATA', '/app/admin/trademark-data')] }];

test.each(['/admin', '/admin/people', '/admin/trademark-data', '/projects', '/projects/members', '/projects/requirements'])(
  '%s is a page of the administration, which is one entry of the row and names the page', async path => {
    shell(path, owner);
    expect(await screen.findByText('the settings')).toBeTruthy();
    expect(screen.getByText('named ADMIN')).toBeTruthy();
    expect(active()).toEqual(['ADMIN']);
    // one link an entry: the menu beside the page leads to the others, and the personal menu holds none of them
    const row = screen.getByRole('navigation', { name: 'app.web.navigation' });
    expect(within(row).getAllByRole('link').map(link => [link.textContent, link.getAttribute('href')])).toEqual([
      ['PROJECT_STATUS', '/app/overview'], ['ADMIN', '/app/admin']]);
    expect(screen.getAllByRole('navigation')).toHaveLength(1);
  });

test('an address that belongs to no entry is not found', async () => {
  shell('/export/sets', [entry('LISTINGS', '/app/listings')]);
  expect(await screen.findByText('app.web.missing')).toBeTruthy();
  expect(screen.queryByText('the export of sets')).toBeNull();
  expect(active()).toEqual([]);
});

test('of two entries that hold an address the closer one is the current one', async () => {
  shell('/overview/report', [entry('PROJECT_STATUS', '/app/overview'), entry('REPORT', '/app/overview/report')]);
  expect(await screen.findByText('the report')).toBeTruthy();
  expect(active()).toEqual(['REPORT']);
  expect(current()).toEqual(['REPORT']);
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
  expect(assign).toHaveBeenCalledWith('/?next=%2Fapp%2Flistings%3Fproject%3Done%23main');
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
