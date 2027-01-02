import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import { axePath, bundle, serve, sound } from './design-check-fixtures';
import type { Own } from './design-check-fixtures';
import { adminPages, frame, trademarkData } from './fixtures';

/**
 * The menu "Quản trị" of an owner (ADR-126) at 1440 and 390 px, in both languages and themes: what waits and what the system checks, everybody with their projects
 * and the form that adds one with the keyboard alone, and the trademark data. Nothing overflows, the menu of a phone is one row, and axe finds nothing serious.
 * Every person, project and number is made up; the words are the ones of the server.
 */
type Words = Record<string, string>;

const cell = (text: string, extra: object = {}) => ({ text, href: null, number: false, chip: null, ...extra });
const choice = (value: string, label: string, hint: string | null = null) => ({ value, label, hint });
const input = (name: string, type: string, label: string, extra: object = {}) => ({ name, type, label, value: '', hint: null, max: 0, required: type === 'select', options: [], ...extra });
const block = (id: string, title: string, extra: object = {}) => ({ id, title, note: null, figures: [], tables: [], forms: [], items: [], links: [], ...extra });

function answers(words: Words) {
  const say = (key: string, ...values: (string | number)[]) =>
    values.reduce<string>((text, value, at) => text.replace(`{${at}}`, String(value)), words[key]);
  const tabs = (current: string) => adminPages.map(([group, , href, key]) => ({ label: say(key), href, current: href === current, group: group && say(group) }));
  const page = (href: string, title: string, intro: string, blocks: object[], links: object[] = []) =>
    ({ title: say(title), intro: say(intro), tabs: tabs(href), project: null, projects: [], links, blocks, refresh: 0 });

  const waits = (code: string, value: string, href: string, note: string) => ({ code, label: say('admin.waiting.' + code), value, href, severity: 'caution', note });
  const kinds = { failing: 'danger', on: 'success', off: 'neutral' } as const;
  // the longest sentence of each state, so that the narrow screen is tried with them
  const checks: [string, keyof typeof kinds, string][] = [['listing', 'failing', 'admin.check.listing.failing'], ['template', 'failing', 'admin.checks.waiting'],
    ['logos', 'failing', 'admin.check.logos.empty'], ['register', 'on', 'admin.check.register.day'], ['names', 'on', 'admin.check.names.on'],
    ['watchlist', 'on', 'admin.check.watchlist.on'], ['leftover', 'off', 'admin.check.leftover.off'], ['text', 'off', 'admin.check.text.off'],
    ['objects', 'off', 'admin.check.objects.off'], ['takedowns', 'on', 'admin.check.takedowns.on'], ['duplicates', 'on', 'admin.check.duplicates.titles'],
    ['design', 'on', 'admin.check.design.on'], ['keywords', 'on', 'admin.check.keywords.on'], ['uspto', 'off', 'admin.check.uspto.off'], ['ads', 'off', 'admin.check.ads.off']];
  const count = (state: string) => checks.filter(check => check[1] === state).length;
  const title = say('admin.checks.title');
  const home = page('/app/admin', 'admin.nav.home', 'admin.home.intro', [
    block('waiting', say('admin.waiting.title'), { figures: [waits('people', '2', '/app/admin/people?show=none', say('admin.waiting.people.note')),
      waits('data', say('admin.waiting.data.days', 63), '/app/admin/trademark-data', say('admin.waiting.data.days.note', '22/10/2026')),
      waits('accounts', '5', '/app/projects/accounts', say('admin.waiting.accounts.more', 'Kestrel Lane, Northwind Tees, A shop with a rather long name', 2))] }),
    block('checks', title, { note: say('admin.checks.summary', count('on'), count('off'), count('failing')), tables: [{ id: 'checks', caption: title, empty: null,
      columns: ['check', 'state', 'meaning'].map(name => ({ label: say('admin.checks.column.' + name), number: false })),
      rows: checks.map(([code, state, sentence]) => [cell(say('admin.check.' + code)), cell(say('admin.checks.state.' + state), { chip: kinds[state] }),
        cell(say(sentence, '22/10/2026'))]) }] })]);

  const state = (name: string) => cell(say('admin.people.state.' + name), { chip: name === 'open' ? 'neutral' : 'warning' });
  const member = say('app.role.member');
  const without = { id: 'a3', email: 'new.person@example.test' };
  const line = (person: string, general: string, project: object, role: string, how: string, listings: number) =>
    [cell(person), cell(general), project, cell(role), state(how), listings ? cell(String(listings), { number: true, href: '/app/listings?tab=ALL&project=p1&owner=a2&issue=all&account=' })
      : cell('0', { number: true })];
  const inProject = (name: string) => cell(name, { href: '/app/projects/members?project=p1' });
  const none = line(without.email, member, cell(say('admin.people.put'), { href: '/app/admin/people?show=none&person=' + without.id }), '—', 'none', 0);
  const everybody = [line('Huy · huy@example.test', say('app.role.owner'), cell(say('admin.people.every')), say('project.role.lead'), 'open', 0),
    line('Lan · lan@example.test', member, inProject('Project Global'), say('project.role.seller'), 'open', 1204),
    line('Lan · lan@example.test', member, inProject('Project with a rather long name'), say('project.role.reviewer'), 'locked', 0), none,
    line('a.person.with.a.very.long.address.of.an.account@a-long-domain.example.test', member, inProject('Project Global'), '—', 'left', 12)];
  const people = (show: string, person: string | null) => {
    const filter = (name: string, value: string, many: number) =>
      ({ label: say('admin.people.filter.' + name, many), href: '/app/admin/people' + (value && '?show=' + value), current: value === show, group: null });
    const roles = ['SELLER', 'REVIEWER', 'LEAD', 'DESIGNER'].map(role => choice(role, say('project.role.' + role.toLowerCase()), say(`project.role.${role.toLowerCase()}.hint`)));
    return page('/app/admin/people', 'admin.nav.people', 'admin.people.intro', [
      block('add', say('admin.people.add'), { forms: [{ id: 'person-add', action: 'people/add', title: null, submit: say('project.members.add.submit'), confirm: null, alt: null, altLabel: null,
        fields: [input('show', 'hidden', '', { value: show }),
          input('email', 'select', say('admin.people.add.person'), { value: person === without.id ? without.email : '', options: [choice('', say('admin.people.add.person.none')),
            choice(without.email, say('admin.people.add.person.without', without.email)), choice('lan@example.test', 'Lan · lan@example.test')] }),
          input('project', 'select', say('admin.people.add.project'), { hint: say('admin.people.add.project.hint'), options: [choice('', say('admin.people.add.project.none')),
            choice('p1', 'Project Global'), choice('p2', 'Project with a rather long name')] }),
          input('role', 'select', say('project.members.role'), { value: 'SELLER', options: roles })] }] }),
      block('people', say('admin.group.people'), { tables: [{ id: 'people', caption: say('admin.group.people'), empty: null,
        columns: ['person', 'general', 'project', 'role', 'state', 'listings'].map(name => ({ label: say('admin.people.column.' + name), number: name === 'listings' })),
        rows: show === 'none' ? [none] : show === 'locked' ? everybody.slice(1, 3) : everybody }],
      links: show ? [] : [{ label: say('workspace.page.next'), href: '/app/admin/people?page=1', current: false, group: null }] })],
    [filter('all', '', 4), filter('none', 'none', 1), filter('locked', 'locked', 1)]);
  };
  // the AI block of the overview (ADR-148), with long model names for the narrow screen
  const column = (name: string) => ({ label: say('admin.ai.column.' + name), number: !['provider', 'model', 'state', 'last'].includes(name) });
  const figure = (code: string, value: string) => ({ code, label: say(code.replace('ai-', 'admin.ai.')), value, href: null, severity: null, note: null });
  const number = (value: number) => cell(String(value), { number: true });
  const long = '@cf/meta/llama-3.3-70b-instruct-fp8-fast';
  const ai = page('/app/admin', 'admin.nav.home', 'admin.home.intro', [block('ai', say('admin.ai.title'), { note: say('admin.ai.summary'),
    figures: [figure('ai-requests', '118 / 600'), figure('ai-tokens', '93410 / 200000')],
    tables: [{ id: 'ai-routes', caption: say('admin.ai.routes'), empty: null, columns: ['provider', 'model', 'state'].map(column),
      rows: [[cell('groq'), cell('llama-3.3-70b-versatile'), cell(say('admin.ai.state.available'), { chip: 'success' })],
        [cell('cloudflare'), cell(long), cell(say('admin.ai.state.cooling'), { chip: 'warning' })],
        [cell('gemini'), cell('gemini-2.5-flash'), cell(say('admin.ai.state.blocked'), { chip: 'neutral' })]] },
    { id: 'ai-usage', caption: say('admin.ai.usage'), empty: say('admin.ai.usage.none'),
      columns: ['provider', 'model', 'ok', 'failed', 'timeouts', 'fallback', 'anomalies', 'median', 'last'].map(column),
      rows: [[cell('cloudflare'), cell(long), number(104), number(9), number(3), number(12), number(2), number(5816), cell('02/01/2027 17:40')]] }] })]);
  return { say, tabs, home, ai, people, without };
}

async function open(page: Page, path: string, locale: 'vi' | 'en', size: { width: number; height: number }, baseURL: string, sent: unknown[], ai = false) {
  const made = answers(await bundle(locale));
  const own: Own = (asked, method, body, url) => {
    if (method === 'POST') {
      const { values } = body() as { values: Record<string, string> };
      sent.push([asked, values]);
      return { status: 'ok', notice: made.say('admin.people.added', values.email, made.say('project.role.' + values.role.toLowerCase()), 'Project Global'), error: null,
        next: '/app/admin/people?show=' + values.show, blocks: [] };
    }
    if (asked === '/settings/admin') return ai ? made.ai : made.home;
    if (asked === '/settings/people') return made.people(url.searchParams.get('show') ?? '', url.searchParams.get('person'));
    if (asked === '/settings/trademark-data') return { ...trademarkData(locale), tabs: made.tabs('/app/admin/trademark-data') };
    return undefined;
  };
  await page.addInitScript({ path: axePath });
  await page.setViewportSize(size);
  await serve(page, 'lead', locale, baseURL, [], own);
  await page.route('**/app-api/nav*', route => route.fulfill({ json: frame('owner', locale) }));
  await page.goto(path);
  await expect(page.getByRole('main').getByRole('heading', { level: 1 })).toHaveText(made.say('app.nav.admin'));
  return made;
}

for (const locale of ['vi', 'en'] as const) {
  for (const size of [{ width: 1440, height: 980 }, { width: 390, height: 844 }]) {
    const { width } = size;

    test(`the administration in ${locale} at ${width}: one entry of the row, a menu with headings, what waits and what is checked`, async ({ page, baseURL }) => {
      const { say } = await open(page, '/app/admin', locale, size, baseURL!, []);
      const main = page.getByRole('main');
      const row = page.getByRole('navigation', { name: say('app.web.navigation') });
      await expect(row.getByRole('link', { name: say('app.nav.admin') })).toHaveAttribute('aria-current', 'page');
      await expect(row.getByRole('link')).toHaveCount(4);
      await expect(row.getByRole('link', { name: say('app.nav.admin') })).toBeInViewport({ ratio: 0.9 });

      const menu = main.getByRole('navigation', { name: say('app.settings.nav') });
      await expect(menu.getByRole('group')).toHaveCount(4);
      await expect(menu.getByRole('group', { name: say('admin.group.people') }).getByRole('link')).toHaveText([say('admin.nav.people'), say('nav.project.members')]);
      const boxes = await menu.evaluate(element => [...element.querySelectorAll('a, [aria-current="page"], strong')].map(item => item.getBoundingClientRect()).map(box => [box.top + box.height / 2, box.left]));
      if (width === 390) {
        expect(new Set(boxes.map(([middle]) => Math.round(middle))).size, 'one row on a phone').toBe(1);
      } else {
        expect(boxes.every(([middle], at) => at === 0 || middle > boxes[at - 1][0]), 'one column beside the page').toBe(true);
        expect(await page.evaluate(() => window.scrollY), 'the menu does not scroll the page').toBe(0);
      }

      await expect(main.getByRole('link', { name: '2', exact: true })).toHaveAttribute('href', '/app/admin/people?show=none');
      await expect(main.getByRole('rowheader')).toHaveCount(15);
      const broken = main.getByRole('row', { name: new RegExp('^' + say('admin.check.logos') + ' ') });
      await expect(broken).toContainText(say('admin.checks.state.failing'));
      await expect(broken).toContainText(say('admin.check.logos.empty'));
      await sound(page, 'admin-home', width, locale);
    });

    test(`everybody of the company in ${locale} at ${width}: a person is put in a project with the keyboard alone`, async ({ page, baseURL }) => {
      const sent: unknown[] = [];
      const { say, without } = await open(page, '/app/admin/people', locale, size, baseURL!, sent);
      const main = page.getByRole('main');
      await expect(main.getByRole('rowheader')).toHaveCount(5);
      await sound(page, 'admin-people', width, locale);

      const filters = main.getByRole('navigation', { name: say('admin.nav.people'), exact: true });
      await filters.getByRole('link', { name: say('admin.people.filter.none', 1) }).focus();
      await page.keyboard.press('Enter');
      await expect(main.getByRole('rowheader')).toHaveCount(1);
      await expect(filters.locator('[aria-current="page"]')).toHaveText(say('admin.people.filter.none', 1));

      await main.getByRole('link', { name: say('admin.people.put'), exact: true }).focus();
      await page.keyboard.press('Enter');
      const project = main.getByRole('combobox', { name: say('admin.people.add.project'), exact: true });
      await expect(project).toBeFocused();
      await expect(main.getByRole('combobox', { name: say('admin.people.add.person'), exact: true })).toHaveValue(without.email);
      await page.keyboard.type('Project G');
      await page.keyboard.press('Tab');
      const role = main.getByRole('combobox', { name: say('project.members.role'), exact: true });
      await expect(role).toBeFocused();
      await expect(role).toHaveAccessibleDescription(say('project.role.seller.hint'));
      await page.keyboard.press('ArrowDown');
      await expect(role).toHaveAccessibleDescription(say('project.role.reviewer.hint'));
      await sound(page, 'admin-people-add', width, locale);
      await page.keyboard.press('Tab');
      await page.keyboard.press('Enter');
      await expect(main.getByRole('status').first()).toHaveText(say('admin.people.added', without.email, say('project.role.reviewer'), 'Project Global'));
      expect(sent).toEqual([['/settings/people/add', { show: 'none', email: without.email, project: 'p1', role: 'REVIEWER' }]]);
      await expect(page).toHaveURL(url => url.pathname + url.search === '/app/admin/people?show=none');
    });

    test(`the AI routes and use in ${locale} at ${width}: long model names do not widen the page`, async ({ page, baseURL }) => {
      const { say } = await open(page, '/app/admin', locale, size, baseURL!, [], true);
      const main = page.getByRole('main');
      await expect(main.getByRole('table', { name: say('admin.ai.routes') }).getByRole('rowheader')).toHaveCount(3);
      await expect(main.getByRole('table', { name: say('admin.ai.usage') }).getByRole('rowheader')).toHaveCount(1);
      await sound(page, 'admin-ai', width, locale);
    });

    test(`the trademark data in ${locale} at ${width}`, async ({ page, baseURL }) => {
      const { say } = await open(page, '/app/admin/trademark-data', locale, size, baseURL!, []);
      const menu = page.getByRole('main').getByRole('navigation', { name: say('app.settings.nav') });
      await expect(menu.locator('[aria-current="page"]')).toHaveText(say('admin.nav.trademark'));
      await expect(menu.locator('[aria-current="page"]')).toBeInViewport();
      await sound(page, 'admin-data', width, locale);
    });
  }
}
