import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { SettingsBlock, SettingsDone, SettingsForm, SettingsPage, SettingsTab, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { field, post } from '../shared';
import type { Envelope } from '../shared';
import { Address, Figures, Table } from '../overview/parts';
import { SettingsFormView } from './forms';
import '../files.css';
import '../overview/overview.css';
import './settings.css';

/** The address of the server for the page the person is on: a page of the whole company (what waits, everybody, the trademark data), the projects (or one), the people of a project, its brands, Nice classes, SKU patterns, rule profile, accounts, the requirements of a template, the background audit, the watchlist, the API keys or the quality of the check. */
function endpoint(pathname: string, params: URLSearchParams): string {
  const keep = (names: string[]) => {
    const asked = new URLSearchParams();
    names.forEach(name => { const value = params.get(name); if (value !== null) asked.set(name, value); });
    return asked.size ? '?' + asked : '';
  };
  if (pathname === '/admin') return '/settings/admin';
  if (pathname === '/admin/people') return '/settings/people' + keep(['show', 'page', 'person']);
  if (pathname === '/admin/trademark-data') return '/settings/trademark-data';
  if (pathname === '/projects/members') return '/settings/members' + keep(['project', 'from', 'to']);
  if (pathname === '/projects/brands') return '/settings/brands' + keep(['project']);
  if (pathname === '/projects/nice-classes') return '/settings/nice-classes' + keep(['project']);
  if (pathname === '/projects/sku-patterns') return '/settings/sku-patterns' + keep(['project', 'parent', 'child', 'brand']);
  if (pathname === '/projects/rules') return '/settings/rules' + keep(['project', 'market', 'review', 'rule']);
  if (pathname === '/projects/accounts') return '/settings/accounts';
  if (pathname === '/projects/audit') return '/settings/audit' + keep(['project']);
  if (pathname === '/projects/keys') return '/settings/keys';
  if (pathname === '/projects/hints') return '/settings/hints' + keep(['scope', 'code', 'project']);
  if (pathname === '/projects/watchlist') return '/settings/watchlist' + keep(['project', 'edit', 'q', 'class', 'status', 'page']);
  if (pathname === '/projects/requirements') return '/settings/requirements' + keep(['template', 'level', 'page', 'column']);
  if (pathname === '/projects/quality') return '/settings/quality' + keep(['project', 'cause', 'view', 'listing']);
  const id = params.get('id');
  return id ? '/settings/projects/' + encodeURIComponent(id) : '/settings/projects';
}

/** The pages of the menu under their headings, in the order of the server. A menu without headings is one part. */
function parts(tabs: SettingsTab[]) {
  const made: { name: string | null; tabs: SettingsTab[] }[] = [];
  tabs.forEach(tab => {
    const last = made.at(-1);
    if (last && last.name === tab.group) last.tabs.push(tab);
    else made.push({ name: tab.group, tabs: [tab] });
  });
  return made;
}

function Links({ links, name }: { links: SettingsTab[]; name: string }) {
  return links.length > 0 && <nav className="settings-tabs" aria-label={name}>
    {links.map(link => <span key={link.href} className="files-tab"><Address href={link.href} current={link.current}>{link.label}</Address></span>)}
  </nav>;
}

function Block({ block, busy, cards, send, t }: { block: SettingsBlock; busy: boolean; cards: boolean; send: (form: SettingsForm, values: Record<string, string>) => void; t: Translate }) {
  const heading = 'settings-' + block.id;
  return <section className="files-card" aria-labelledby={heading}>
    <h2 id={heading}>{block.title}</h2>
    {block.note && <p className="files-note">{block.note}</p>}
    {block.figures.length > 0 && <Figures figures={block.figures} t={t} />}
    {block.tables.map(table => <Table key={table.id} table={table} cards={cards} under={block.title} />)}
    {block.items.length > 0 && <ul className="settings-items">
      {block.items.map(item => <li key={item.id}>
        <h3>{item.title}</h3>
        {item.note && <p className="files-note">{item.note}</p>}
        <div className="settings-actions">
          {item.forms.map(form => <SettingsFormView key={form.id + JSON.stringify(form.fields)} form={form} busy={busy} send={send} t={t} />)}
        </div>
      </li>)}
    </ul>}
    {block.forms.map(form => <SettingsFormView key={form.id + JSON.stringify(form.fields)} form={form} busy={busy} send={send} t={t} />)}
    <Links links={block.links} name={block.title} />
  </section>;
}

/**
 * The pages of "Cài đặt" and of "Quản trị" (ADR-126): the page, its forms and every sentence are the server's; this draws them and sends what a form says.
 *
 * @param title the entry of the row the page belongs to, which names it
 */
export default function Settings({ t, csrf, title }: { t: Translate; csrf: string; title?: string }) {
  const { pathname } = useLocation();
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const address = endpoint(pathname, params);
  const [said, setSaid] = useState<{ text: string; failed: boolean } | null>(null);
  /** What the last action shows beside the page: the preview of an import. */
  const [shown, setShown] = useState<SettingsBlock[]>([]);

  const page = useQuery({
    queryKey: ['settings', address],
    queryFn: ({ signal }) => request<Envelope<SettingsPage>>(address, { signal }).then(body => body.data),
    placeholderData: previous => previous,
    retry: false,
    // a run of the background audit works on: the page reads itself again until none does
    refetchInterval: query => (query.state.data?.refresh ? query.state.data.refresh * 1000 : false),
  });
  const act = useMutation({
    mutationFn: ({ form, values }: { form: SettingsForm; values: Record<string, string> }) => post<SettingsDone>('/settings/' + form.action, { values }, csrf),
    onSuccess: done => {
      setShown(done.blocks);
      setSaid(done.status === 'ok' ? { text: done.notice ?? '', failed: false } : { text: done.error ?? '', failed: true });
      void client.invalidateQueries({ queryKey: ['settings'] });
      if (done.status === 'ok' && done.next?.startsWith('/app')) navigate(done.next.slice('/app'.length));
    },
    onError: () => setSaid({ text: t('app.web.failed'), failed: true }),
  });
  const send = (form: SettingsForm, values: Record<string, string>) => { setSaid(null); setShown([]); act.mutate({ form, values }); };
  // on a narrow screen the menu is one row that scrolls: the page the person is on is brought into it. The column of a wide screen must not scroll the page
  const menuRef = useRef<HTMLElement>(null);
  const currentTab = page.data?.tabs.find(tab => tab.current)?.href;
  useEffect(() => {
    const row = menuRef.current;
    if (row && row.scrollWidth > row.clientWidth) row.querySelector('[aria-current="page"]')?.scrollIntoView?.({ block: 'nearest', inline: 'center' });
  }, [currentTab]);
  // the link beside a person without a project starts the form with them: the project is what is left to choose
  const person = pathname === '/admin/people' ? params.get('person') : null;
  const ready = !!page.data && !page.isPlaceholderData;
  useEffect(() => { if (person && ready) document.getElementById('person-add-project')?.focus(); }, [person, ready]);

  const name = title ?? t('app.settings.title');
  const heading = <h1>{name}</h1>;
  if (page.error instanceof ApiError && (page.error.status === 403 || page.error.status === 404)) {
    return <div className="files">{heading}<section className="state"><p>{t('app.settings.none')}</p></section></div>;
  }
  if (!page.data) {
    return <div className="files">{heading}{page.error
      ? <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
        retry={{ label: t('app.web.retry'), run: () => { void page.refetch(); } }} />
      : <Skeleton label={t('app.web.loading')} />}</div>;
  }
  const data = page.data;
  // the settings of one project name it; those of the whole client do not
  const project = data.projects.find(choice => choice.value === data.project)?.label;
  const menu = data.tabs.length > 1;
  // the pages of the whole company and the quality of the check are tables of words, read on a phone too
  const cards = pathname.startsWith('/admin') || pathname === '/projects/quality';

  return <div className="files settings" aria-busy={page.isFetching || act.isPending}>
    <header className="page-head">
      <div><h1>{project ? name + ' · ' + project : name}</h1></div>
      {data.projects.length > 0 && <div className="page-actions"><label>{t('app.settings.picker')}{' '}
        <select className={field} value={data.project ?? ''} onChange={event => { setSaid(null); setParams({ project: event.target.value }); }}>
          {data.projects.map(choice => <option key={choice.value} value={choice.value}>{choice.label}</option>)}
        </select>
      </label></div>}
    </header>
    <div className={menu ? 'settings-layout' : undefined}>
      {menu && <nav className="side-menu" ref={menuRef} aria-label={t('app.settings.nav')}>
        {parts(data.tabs).map((part, at) => <div key={at} role={part.name ? 'group' : undefined} aria-labelledby={part.name ? 'side-menu-' + at : undefined}>
          {part.name && <strong id={'side-menu-' + at}>{part.name}</strong>}
          {part.tabs.map(tab => <span key={tab.href} aria-current={tab.current ? 'page' : undefined}>
            {tab.current ? tab.label : <Address href={tab.href}>{tab.label}</Address>}
          </span>)}
        </div>)}
      </nav>}
      <div className="page">
        <div className="page-head"><div><h2>{data.title}</h2>{data.intro && <p title={data.intro}>{data.intro}</p>}</div></div>
        <Links links={data.links} name={data.title} />
        <div role="status">{said && !said.failed && <p className="files-note">{said.text}</p>}</div>
        {said?.failed && <p className="files-error" role="alert">{said.text}</p>}
        {shown.map(block => <Block key={block.id} block={block} busy={act.isPending} cards={cards} send={send} t={t} />)}
        {data.blocks.map(block => <Block key={block.id} block={block} busy={act.isPending} cards={cards} send={send} t={t} />)}
      </div>
    </div>
  </div>;
}
