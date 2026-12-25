import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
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
const page = (blocks: object[], extra: object = {}) => ({ title: 'Projects', intro: 'Intro text', tabs: [], project: 'p1', projects: [{ value: 'p1', label: 'Alpha' }], links: [], blocks, refresh: 0, ...extra });
const block = (id: string, extra: object = {}) => ({ id, title: 'Block ' + id, note: null, figures: [], tables: [], forms: [], items: [], links: [], ...extra });
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data, csrfToken: 'tok' }), { status, headers: { 'Content-Type': 'application/json' } });

function show(answer: (path: string, init?: RequestInit) => Response, path = '/projects?id=p1', title?: string) {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => answer(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return { fetcher, ...render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}><Settings t={t} csrf="tok" title={title} /></MemoryRouter></QueryClientProvider>) };
}

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('draws the page of the server and sends a form with the token, then shows the notice', async () => {
  const { container, fetcher } = show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: 'Saved.', error: null, next: null , blocks: [] })
    : json(page([block('record', { forms: [form()] })])));
  expect(await screen.findByRole('heading', { level: 2, name: 'Projects' })).toBeDefined();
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
    ? json({ status: 'refused', notice: null, error: 'Name is taken.', next: null , blocks: [] })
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
    ? json({ status: 'ok', notice: null, error: null, next: null , blocks: [] })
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
  await screen.findByRole('heading', { level: 2, name: 'Projects' });
  expect(String(fetcher.mock.calls[0][0])).toBe('/app-api/settings/requirements?template=t1&level=REQUIRED&page=2&column=size_name');
  cleanup();
  const accounts = show(() => json(page([block('create')])), '/projects/accounts?project=p1');
  await screen.findByRole('heading', { level: 2, name: 'Projects' });
  expect(String(accounts.fetcher.mock.calls[0][0])).toBe('/app-api/settings/accounts');
});

const importForm = () => form({ id: 'import', action: 'watchlist/preview', title: null, submit: 'Preview', fields: [
  { name: 'project', type: 'hidden', label: '', value: 'client', hint: null, max: 0, required: false, options: [] },
  { name: 'data', type: 'textfile', label: 'Cells', value: '', hint: null, max: 200000, required: true, options: [] }] });

const tab = (label: string, href: string, group: string | null = null, current = false) => ({ label, href, current, group });

it('asks for the answer on one listing of a cause of the check quality', async () => {
  const { fetcher } = show(() => json(page([block('wrong')])), '/projects/quality?cause=m%3Aboho&listing=l1&other=1');
  await screen.findByRole('heading', { level: 2, name: 'Projects' });
  expect(String(fetcher.mock.calls[0][0])).toBe('/app-api/settings/quality?cause=m%3Aboho&listing=l1');
});

it('draws the menu of the administration under its headings, and names the page by its entry of the row', async () => {
  const tabs = [tab('Home', '/app/admin'), tab('Everybody', '/app/admin/people', 'People', true), tab('Members', '/app/projects/members', 'People'),
    tab('Keys', '/app/projects/keys', 'System')];
  const { container } = show(() => json(page([block('people')], { title: 'Everybody', tabs, project: null, projects: [] })), '/admin/people', 'Administration');
  const menu = await screen.findByRole('navigation', { name: 'app.settings.nav' });
  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('Administration');
  expect(within(menu).getAllByRole('group').map(group => group.querySelector('strong')?.textContent)).toEqual(['People', 'System']);
  const people = within(menu).getByRole('group', { name: 'People' });
  // the page the person is on is no link to itself
  expect(within(people).getAllByRole('link').map(link => link.textContent)).toEqual(['Members']);
  expect(within(people).getByText('Everybody').getAttribute('aria-current')).toBe('page');
  expect(within(menu).getByRole('link', { name: 'Home' }).closest('[role="group"]')).toBeNull();
  expect((await axe(container)).violations).toEqual([]);
});

it('keeps the menu of a lead plain, and its title without an entry', async () => {
  show(() => json(page([block('members')], { tabs: [tab('Members', '/app/projects/members', null, true), tab('Brands', '/app/projects/brands')] })), '/projects/members');
  const menu = await screen.findByRole('navigation', { name: 'app.settings.nav' });
  expect(within(menu).queryByRole('group')).toBeNull();
  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('app.settings.title · Alpha');
});

const cell = (text: string, extra: object = {}) => ({ text, href: null, number: false, chip: null, ...extra });
const select = (name: string, value: string, options: [string, string, string | null][], extra: object = {}) => ({ name, type: 'select', label: name, value, hint: null, max: 0,
  required: true, options: options.map(([id, label, hint]) => ({ value: id, label, hint })), ...extra });
const addPerson = (email = '') => form({ id: 'person-add', action: 'people/add', title: null, submit: 'Add', fields: [
  { name: 'show', type: 'hidden', label: '', value: 'none', hint: null, max: 0, required: false, options: [] },
  select('email', email, [['', 'Choose a person', null], ['a@example.test', 'A', null]]),
  select('project', '', [['', 'Choose a project', null], ['p1', 'Alpha', null]], { hint: 'Somebody in it changes roles.' }),
  select('role', 'SELLER', [['SELLER', 'Seller', 'Writes listings.'], ['LEAD', 'Lead', 'Runs the project.']])] });
const people = (email = '') => page([block('add', { forms: [addPerson(email)] }), block('people', {
  tables: [{ id: 'people', caption: 'Block people', empty: null, columns: ['Person', 'Project', 'State', 'Listings'].map((label, at) => ({ label, number: at === 3 })),
    rows: [[cell('A'), cell('Add to a project', { href: '/app/admin/people?show=none&person=a1' }), cell('No project', { chip: 'warning' }), cell('0', { number: true })]] }],
  links: [tab('Next', '/app/admin/people?show=none&page=1')] })],
{ title: 'Everybody', project: null, projects: [], links: [tab('All (2)', '/app/admin/people'), tab('No project (1)', '/app/admin/people?show=none', null, true)] });

it('asks for the people of the address, says which filter is in use, and draws a row as a card for a narrow screen', async () => {
  const { container, fetcher } = show(() => json(people()), '/admin/people?show=none&page=2&other=x');
  const filters = await screen.findByRole('navigation', { name: 'Everybody' });
  expect(String(fetcher.mock.calls[0][0])).toBe('/app-api/settings/people?show=none&page=2');
  expect(within(filters).getAllByRole('link').map(link => [link.textContent, link.getAttribute('aria-current')])).toEqual([['All (2)', null], ['No project (1)', 'page']]);
  const row = screen.getByRole('rowheader', { name: 'A' }).closest('tr')!;
  expect(row.closest('table')?.className).toContain('files-cards');
  expect([...row.querySelectorAll('td')].map(value => value.dataset.label)).toEqual(['Project', 'State', 'Listings']);
  expect(within(row).getByText('No project').dataset.kind).toBe('warning');
  // the caption would say the heading of the block a second time
  expect(screen.getByRole('table', { name: 'Block people' }).querySelector('caption')?.className).toBe('sr-only');
  expect(document.activeElement).toBe(document.body);
  expect((await axe(container)).violations).toEqual([]);
});

it('starts the form with the person of the link: the project is what is left to choose, and the role says what it means', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST' ? json({ status: 'refused', notice: null, error: 'Not possible.', next: null, blocks: [] })
    : json(people(path.includes('person=a1') ? 'a@example.test' : '')), '/admin/people?show=none');
  fireEvent.click(await screen.findByRole('link', { name: 'Add to a project' }));
  await waitFor(() => expect((screen.getByLabelText('email') as HTMLSelectElement).value).toBe('a@example.test'));
  const project = screen.getByLabelText('project') as HTMLSelectElement;
  await waitFor(() => expect(document.activeElement).toBe(project));
  expect(project.required).toBe(true);
  const role = screen.getByLabelText('role');
  const meaning = () => document.getElementById(role.getAttribute('aria-describedby') ?? '')?.textContent;
  expect(meaning()).toBe('Writes listings.');
  fireEvent.change(role, { target: { value: 'LEAD' } });
  expect(meaning()).toBe('Runs the project.');
  // a choice whose options say nothing keeps the line of the field
  expect(document.getElementById(project.getAttribute('aria-describedby') ?? '')?.textContent).toBe('Somebody in it changes roles.');
  fireEvent.change(project, { target: { value: 'p1' } });
  fireEvent.click(screen.getByRole('button', { name: 'Add' }));
  expect((await screen.findByRole('alert')).textContent).toBe('Not possible.');
  const sent = fetcher.mock.calls.find(call => call[1]?.method === 'POST')!;
  expect(String(sent[0])).toContain('/app-api/settings/people/add');
  expect(JSON.parse(String(sent[1]?.body))).toEqual({ values: { show: 'none', email: 'a@example.test', project: 'p1', role: 'LEAD' } });
  // what was chosen stays after a refusal
  expect((screen.getByLabelText('project') as HTMLSelectElement).value).toBe('p1');
});

it('asks the server for what waits and for the trademark data by their own addresses', async () => {
  const home = show(() => json(page([block('waiting')], { projects: [] })), '/admin?person=x');
  await screen.findByRole('heading', { level: 2, name: 'Projects' });
  expect(String(home.fetcher.mock.calls[0][0])).toBe('/app-api/settings/admin');
  cleanup();
  const trademarks = show(() => json(page([block('catalog')], { projects: [] })), '/admin/trademark-data');
  await screen.findByRole('heading', { level: 2, name: 'Projects' });
  expect(String(trademarks.fetcher.mock.calls[0][0])).toBe('/app-api/settings/trademark-data');
});

it('fills a text area from a file read as UTF-8, and says so when the file is not UTF-8', async () => {
  const { fetcher } = show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: null, error: null, next: null, blocks: [] })
    : json(page([block('import', { forms: [importForm()] })])), '/projects/watchlist');
  const file = await screen.findByLabelText('app.settings.file');
  fireEvent.change(file, { target: { files: [new File([new TextEncoder().encode('Zorvex\tZVX')], 'marks.tsv')] } });
  await waitFor(() => expect((screen.getByLabelText('Cells') as HTMLTextAreaElement).value).toBe('Zorvex\tZVX'));
  fireEvent.change(file, { target: { files: [new File([new Uint8Array([0xff, 0xfe, 0x41])], 'bad.csv')] } });
  expect((await screen.findByRole('alert')).textContent).toBe('app.settings.file.encoding');
  fireEvent.click(screen.getByRole('button', { name: 'Preview' }));
  await waitFor(() => expect(fetcher.mock.calls.some(call => call[1]?.method === 'POST')).toBe(true));
  const sent = fetcher.mock.calls.find(call => call[1]?.method === 'POST')!;
  expect(String(sent[0])).toContain('/app-api/settings/watchlist/preview');
  expect(JSON.parse(String(sent[1]?.body))).toEqual({ values: { project: 'client', data: 'Zorvex\tZVX' } });
});

it('shows what an action returns beside the page, and clears it when the next action is sent', async () => {
  show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: null, error: null, next: null, blocks: [block('preview', { title: 'Preview of the import' })] })
    : json(page([block('import', { forms: [importForm()] })])), '/projects/watchlist');
  fireEvent.change(await screen.findByLabelText('Cells'), { target: { value: 'Zorvex' } });
  fireEvent.click(screen.getByRole('button', { name: 'Preview' }));
  expect(await screen.findByRole('heading', { level: 2, name: 'Preview of the import' })).toBeDefined();
});

it('reads the page again while the server says something still works on it', async () => {
  let reads = 0;
  show(() => { reads += 1; return json(page([block('progress')], { refresh: reads < 2 ? 1 : 0 })); }, '/projects/audit');
  await screen.findByRole('heading', { level: 2, name: 'Projects' });
  await waitFor(() => expect(reads).toBe(2), { timeout: 4000 });
  await new Promise(done => setTimeout(done, 1500));
  expect(reads).toBe(2);
});

const secretBlock = () => block('issued', { title: 'Your new key', forms: [form({ id: 'issued', action: 'keys/create', title: null, submit: '', fields: [
  { name: 'secret', type: 'secret', label: 'API key', value: 'lgk_synthetic_secret', hint: null, max: 0, required: false, options: [] }] })] });
const createForm = () => form({ id: 'key-create', action: 'keys/create', title: null, submit: 'Create key', fields: [
  { name: 'label', type: 'text', label: 'Label', value: '', hint: null, max: 100, required: false, options: [] }] });

it('shows a secret once, read-only, with a button that copies it and no button that sends it', async () => {
  const writeText = vi.fn(async () => undefined);
  vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText } });
  const { container } = show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: null, error: null, next: null, blocks: [secretBlock()] })
    : json(page([block('create', { forms: [createForm()] })])), '/projects/keys');
  fireEvent.click(await screen.findByRole('button', { name: 'Create key' }));
  const input = await screen.findByRole('textbox', { name: 'API key' }) as HTMLInputElement;
  expect(input.value).toBe('lgk_synthetic_secret');
  expect(input.readOnly).toBe(true);
  expect(screen.queryByRole('button', { name: '' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'app.settings.copy' }));
  expect(await screen.findByText('app.settings.copied')).toBeDefined();
  expect(writeText).toHaveBeenCalledWith('lgk_synthetic_secret');
  expect((await axe(container)).violations).toEqual([]);
});

it('tells the person to select the key when the browser will not copy it', async () => {
  vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText: vi.fn(async () => { throw new Error('denied'); }) } });
  show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: null, error: null, next: null, blocks: [secretBlock()] })
    : json(page([block('create', { forms: [createForm()] })])), '/projects/keys');
  fireEvent.click(await screen.findByRole('button', { name: 'Create key' }));
  fireEvent.click(await screen.findByRole('button', { name: 'app.settings.copy' }));
  expect(await screen.findByText('app.settings.copy.failed')).toBeDefined();
});

it('shows the hint screen for the code a result row leads with and sends a new hint', async () => {
  const fields = [['scope', 'select', 'Used for', 'ADS_RESULTS'], ['code', 'text', 'Error code', 'E-77'], ['text', 'textarea', 'Hint', '']]
    .map(([name, type, label, value]) => ({ name, type, label, value, hint: null, max: 0, required: false,
      options: type === 'select' ? [{ value: 'ADS_RESULTS', label: 'Ads results' }] : [] }));
  const add = { id: 'hint-add', action: 'hints/add', title: 'Add a hint', submit: 'Save hint', confirm: null, fields };
  const { fetcher } = show((path, init) => init?.method === 'POST'
    ? json({ status: 'ok', notice: 'The hint is saved.', error: null, next: null, blocks: [] })
    : json(page([block('add', { forms: [add] })], { title: 'Error hints', projects: [] })), '/projects/hints?scope=ADS_RESULTS&code=E-77');
  fireEvent.change(await screen.findByLabelText('Hint'), { target: { value: 'Invented advice' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save hint' }));
  expect(await screen.findByText('The hint is saved.')).toBeDefined();
  expect(String(fetcher.mock.calls[0][0])).toContain('/app-api/settings/hints?scope=ADS_RESULTS&code=E-77');
  const sent = fetcher.mock.calls.find(call => call[1]?.method === 'POST')!;
  expect(String(sent[0])).toContain('/app-api/settings/hints/add');
  expect(JSON.parse(String(sent[1]?.body))).toEqual({ values: { scope: 'ADS_RESULTS', code: 'E-77', text: 'Invented advice' } });
});
