import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import { axePath, bundle, serve, sound } from './design-check-fixtures';
import type { Own } from './design-check-fixtures';
import { adminPages, frame } from './fixtures';

/**
 * "Chất lượng kiểm" (ADR-132) at 1440 and 390 px, in both languages and themes: the levels, the causes that hold listings back, one cause whose mark is ignored in a
 * project with the keyboard alone, and the reasons people wrote. Nothing overflows and axe finds nothing serious. Every person, project and listing is made up, with
 * long texts for the narrow screen; the words are the ones of the server.
 */
type Words = Record<string, string>;

const cell = (text: string, extra: object = {}) => ({ text, href: null, number: false, chip: null, ...extra });
const field = (name: string, type: string, label: string, extra: object = {}) => ({ name, type, label, value: '', hint: null, max: 0, required: false, options: [], ...extra });
const block = (id: string, title: string, extra: object = {}) => ({ id, title, note: null, figures: [], tables: [], forms: [], items: [], links: [], ...extra });

const mark = 'quorlfix';
const cause = '/app/projects/quality?cause=' + encodeURIComponent('m:' + mark);
const longProject = 'Project with a rather long name that does not fit on one line of a phone';
const longReason = 'We own this brand and printed it on every mug of the spring collection, so the finding is wrong for this project.';

function answers(words: Words) {
  const say = (key: string, ...values: (string | number)[]) =>
    values.reduce<string>((text, value, at) => text.replace(`{${at}}`, String(value)), words[key]);
  const column = (key: string, number = false) => ({ label: say(key), number });
  const tabs = adminPages.map(([group, , href, key]) => ({ label: say(key), href, current: href === '/app/projects/quality', group: group && say(group) }));
  const page = (blocks: object[], links: object[]) => ({ title: say('admin.nav.quality'), intro: say('admin.quality.intro'), tabs, project: null,
    projects: [{ value: '', label: say('admin.quality.all'), hint: null }, { value: 'p1', label: 'Project Global', hint: null }, { value: 'p2', label: longProject, hint: null }],
    links, blocks, refresh: 0 });
  const figure = (code: string, label: string, value: string, note: string, severity: string | null = null) => ({ code, label, value, href: null, severity, note });
  const link = (label: string, href: string) => ({ label, href, current: false, group: null });

  const home = page([block('quality', say('admin.quality.title'), {
    note: say('admin.quality.warning') + ' ' + say('admin.quality.unchecked', 12),
    figures: [figure('fix', say('workspace.audit.state.error'), '71%', say('admin.quality.listings', 1420), 'severe'),
      figure('watch', say('workspace.audit.state.warning'), '18%', say('admin.quality.listings', 360)),
      figure('ok', say('workspace.audit.state.clean'), '11%', say('admin.quality.listings', 220)),
      figure('p50', say('admin.quality.p50'), say('admin.quality.seconds', '0.10'), say('admin.quality.time.note')),
      figure('p95', say('admin.quality.p95'), say('admin.quality.seconds', '0.38'), say('admin.quality.time.note')),
      figure('wrong', say('admin.quality.wrong'), '40%', say('admin.quality.wrong.note', 8, 20))],
    tables: [{ id: 'quality-causes', caption: say('admin.quality.causes'), empty: say('admin.quality.causes.none'),
      columns: [column('admin.quality.causes.cause'), column('admin.quality.causes.listings', true), column('admin.quality.causes.share', true), column('admin.quality.causes.place')],
      rows: [[cell(say('admin.quality.cause.mark', mark), { href: cause }), cell('1240', { number: true }), cell('62%', { number: true }), cell(say('admin.quality.place.body'))],
        [cell(say('admin.quality.cause.watched', 'a watched mark with a very long name of several words'), { href: cause }), cell('300', { number: true }), cell('15%', { number: true }), cell(say('admin.quality.place.title'))],
        [cell(say('rules.name.famous_name'), { href: cause }), cell('7', { number: true }), cell('0%', { number: true }), cell(say('admin.quality.place.printed'))]] }] }),
  block('shared-0', say('admin.quality.shared', mark), { note: say('admin.quality.shared.note', '62%'), links: [link(say('admin.quality.shared.open'), cause)] })],
  [link(say('admin.quality.reasons'), '/app/projects/quality?view=reasons')]);

  const held = block('cause', say('admin.quality.cause.mark', mark), {
    note: say('admin.quality.cause.holds', 62) + ' ' + say('admin.quality.cause.more', 12),
    tables: [{ id: 'quality-held', caption: say('admin.quality.cause.mark', mark), empty: null,
      columns: [column('admin.quality.held.sku'), column('admin.quality.held.title'), column('admin.quality.held.account')],
      rows: [[cell('QF-MUG-11OZ-WHITE-SPRING-0001', { href: '/app/listings/l1' }), cell('Quorlfix mug with a long title about spring flowers, coffee and a gift for a teacher'), cell('Kestrel Lane')],
        [cell('QF-2', { href: '/app/listings/l2' }), cell('Quorlfix tote'), cell('Northwind Tees')]] }] });
  const form = { id: 'quality-allow-p1', action: 'quality/allow', title: null, submit: say('admin.quality.allow'), confirm: null, alt: null, altLabel: null,
    fields: [field('project', 'hidden', '', { value: 'p1' }), field('mark', 'hidden', '', { value: mark }),
      field('reason', 'text', say('rules.reason'), { hint: say('rules.reason.hint'), max: 500, required: true })] };
  const allow = (added: boolean) => block('allow', say('admin.quality.allow'), { note: say('admin.quality.allow.intro'), items: [
    added ? { id: 'allow-p1', title: say('admin.quality.allow.project', 'Project Global', 50), note: say('admin.quality.allow.since', 'Lan', '24/12/2026 09:15', longReason), forms: [] }
      : { id: 'allow-p1', title: say('admin.quality.allow.project', 'Project Global', 50), note: null, forms: [form] },
    { id: 'allow-p2', title: say('admin.quality.allow.project', longProject, 12), note: say('admin.quality.allow.since', 'Huy', '20/12/2026 18:02', longReason), forms: [] }] });
  const back = [link(say('admin.quality.back'), '/app/projects/quality')];

  const reasons = page([block('reasons', say('admin.quality.reasons'), { note: say('admin.quality.reasons.intro'),
    tables: [{ id: 'quality-reasons', caption: say('admin.quality.reasons'), empty: say('admin.quality.reasons.none'),
      columns: [column('admin.quality.reasons.time'), column('admin.quality.reasons.who'), column('admin.quality.held.sku'), column('admin.quality.causes.cause'),
        column('admin.quality.reasons.answer'), column('rules.reason')],
      rows: [[cell('24/12/2026 09:15'), cell('a.person.with.a.very.long.address@a-long-domain.example.test'), cell('QF-MUG-11OZ-WHITE-SPRING-0001', { href: '/app/listings/l1' }),
        cell(mark), cell(say('feedback.verdict.false-positive')), cell(longReason)]] }] })], back);

  return { say, home, reasons, causePage: (added: boolean) => page([held, allow(added)], back) };
}

async function open(page: Page, path: string, locale: 'vi' | 'en', size: { width: number; height: number }, baseURL: string, sent: unknown[]) {
  const made = answers(await bundle(locale));
  let added = false;
  const own: Own = (asked, method, body, url) => {
    if (method === 'POST') {
      sent.push([asked, (body() as { values: Record<string, string> }).values]);
      added = true;
      return { status: 'ok', notice: made.say('rules.allow.added'), error: null, next: null, blocks: [] };
    }
    if (asked !== '/settings/quality') return undefined;
    if (url.searchParams.get('view') === 'reasons') return made.reasons;
    return url.searchParams.get('cause') ? made.causePage(added) : made.home;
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

    test(`the check quality in ${locale} at ${width}: the mark of a cause is ignored in a project with the keyboard alone`, async ({ page, baseURL }) => {
      const sent: unknown[] = [];
      const { say } = await open(page, '/app/projects/quality', locale, size, baseURL!, sent);
      const main = page.getByRole('main');
      await expect(main.getByText(say('admin.quality.warning'), { exact: false })).toBeVisible();
      await expect(main.getByText('71%')).toBeVisible();
      await expect(main.getByRole('rowheader')).toHaveCount(3);
      await expect(main.getByRole('link', { name: say('admin.quality.shared.open'), exact: true })).toHaveAttribute('href', cause);
      await sound(page, 'quality', width, locale);

      await main.getByRole('link', { name: say('admin.quality.cause.mark', mark), exact: true }).focus();
      await page.keyboard.press('Enter');
      await expect(main.getByRole('rowheader')).toHaveCount(2);
      const reason = main.getByRole('textbox', { name: say('rules.reason') });
      await reason.focus();
      await page.keyboard.type('Our own brand');
      await page.keyboard.press('Enter');
      await expect(main.getByRole('status').first()).toHaveText(say('rules.allow.added'));
      expect(sent).toEqual([['/settings/quality/allow', { project: 'p1', mark, reason: 'Our own brand' }]]);
      await expect(main.getByRole('textbox', { name: say('rules.reason') })).toHaveCount(0);
      await sound(page, 'quality-cause', width, locale);
    });

    test(`the written reasons in ${locale} at ${width}`, async ({ page, baseURL }) => {
      const { say } = await open(page, '/app/projects/quality?view=reasons', locale, size, baseURL!, []);
      const main = page.getByRole('main');
      await expect(main.getByText(longReason, { exact: true })).toBeVisible();
      await expect(main.getByRole('link', { name: say('admin.quality.back'), exact: true })).toHaveAttribute('href', '/app/projects/quality');
      await sound(page, 'quality-reasons', width, locale);
    });
  }
}
