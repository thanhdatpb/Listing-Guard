import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { lazy, Suspense, useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ListingActionResult, ListingIndex, ListingRemoval, Translate } from '../../api/client';
import { AlertStrip } from '../../ui/AlertStrip';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { ErrorState } from '../../ui/ErrorState';
import { IndexTable, type IndexRow } from '../../ui/IndexTable';
import { Skeleton } from '../../ui/Skeleton';
import { download } from '../export/parts';
import { remember } from '../listing/neighbours';
import { StatusPill, type ListingStatus } from '../../ui/StatusPill';
import { Toast } from '../../ui/Toast';
import { ActionButton } from '../../ui/action';
import { levelPill } from '../../ui/level';
import { Peek, TitleEdit } from './peek';
import './listings.css';

// the designs given to a seller (ADR-124): loaded only for whoever can get any
// without it the listings are still all there, so a part that cannot be loaded draws nothing
const DesignsGivenLine = lazy(() => import('../design-check/given').catch(() => ({ default: () => null })));

// the same listings by what is wrong with them (ADR-125): loaded when somebody looks at them that way; a part that cannot be loaded says so, for it is what they asked for
const ByCause = lazy(() => import('./causes').catch(() => ({ default: ({ t }: { t: Translate; causes: ListingIndex['causes'] }) =>
  <section><p role="alert">{t('app.web.failed')}</p></section> })));

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const emptyKeys: Record<string, string> = {
  ATTENTION: 'app.listings.empty.attention',
  DRAFT: 'app.listings.empty.draft',
  REVIEW: 'app.listings.empty.review',
  READY: 'app.listings.empty.ready',
  LIVE: 'app.listings.empty.live',
  ALL: 'app.listings.empty.all',
};

/** The way to the form of a new listing: a page of this app when the server says so, else the Console's. */
function Create({ href, primary, children }: { href: string; primary?: boolean; children: ReactNode }) {
  const props = primary ? { className: 'primary', 'data-primary': 'true' } : {};
  return href.startsWith('/app/') ? <Link to={href.replace(/^\/app/, '')} {...props}>{children}</Link> : <a href={href} {...props}>{children}</a>;
}

/** What the address carries: the project, the tab, the page, the filters and the way to look. A filter or a tab sends the page back to the first. */
const KEPT = ['project', 'tab', 'page', 'q', 'account', 'owner', 'issue', 'brand', 'store', 'group', 'view'] as const;

const fill = (text: string, ...values: (string | number)[]) => values.reduce<string>((result, value, index) => result.replace(`{${index}}`, String(value)), text);
const go = (href: string) => () => window.location.assign(href);
const button = 'btn';
const field = 'control';

type Envelope<T> = { data: T };
type Notice = { message: string; lines: readonly string[] };

const severity: Record<string, string> = { NOW: 'pill-danger', FEEDBACK: 'pill-warning', WATCH: 'pill-brand' };

function Issue({ row, t }: { row: ListingIndex['rows'][number]; t: Translate }) {
  return <span className="flex flex-wrap items-center gap-2">
    {row.issue && <span className={`pill ${severity[row.issue.severity] ?? severity.WATCH}`}>{row.issue.label}</span>}
    {row.issue && row.moreIssues > 0 && <span className="text-ink-muted">{fill(t('app.listings.more'), row.moreIssues)}</span>}
    {row.amazonError && <span className="pill pill-danger">{t('app.feed.filter')}</span>}
  </span>;
}

export default function Listings({ t, csrf, designs }: { t: Translate; csrf: string; designs?: boolean }) {
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const query = useMemo(() => {
    const next = new URLSearchParams();
    for (const key of KEPT) if (params.has(key)) next.set(key, params.get(key) ?? '');
    return next.toString();
  }, [params]);
  const key = ['listings', query];
  // the rows whose new content waits for its check, and until when the list is asked again for them
  const waiting = useRef<{ ids: Set<string>; until: number }>({ ids: new Set(), until: 0 });
  const view = useQuery<ListingIndex>({
    queryKey: key,
    queryFn: ({ signal }) => request<Envelope<ListingIndex>>('/listings?' + query, { signal }).then(body => body.data),
    placeholderData: keepPreviousData,
    retry: false,
    refetchInterval: current => Date.now() < waiting.current.until
      && current.state.data?.rows.some(row => waiting.current.ids.has(row.id) && row.level.code === 'UNCHECKED') ? 4000 : false,
  });
  const [peeked, setPeeked] = useState<string | null>(params.get('peek'));
  const [editing, setEditing] = useState<string | null>(null);
  const [selected, setSelected] = useState<ReadonlySet<string>>(new Set());
  const arrived = (useLocation().state as { notice?: string } | null)?.notice;
  const [notice, setNotice] = useState<Notice | null>(arrived ? { message: arrived, lines: [] } : null);
  const [assigning, setAssigning] = useState(false);
  const [sending, setSending] = useState<string[] | null>(null);
  const [owner, setOwner] = useState('');
  const [removing, setRemoving] = useState<(ListingRemoval & { ids: string[] }) | null>(null);
  const [text, setText] = useState(params.get('q') ?? '');
  useEffect(() => setSelected(new Set()), [query]);

  const change = (changes: Record<string, string | null>) => setParams(current => {
    const next = new URLSearchParams(current);
    for (const [name, value] of Object.entries(changes)) {
      if (value === null) next.delete(name); else next.set(name, value);
    }
    if (!('page' in changes)) next.delete('page');
    return next;
  });
  // the search waits for a pause in the typing, so each letter is not a request
  useEffect(() => {
    const pending = setTimeout(() => {
      if (text !== (params.get('q') ?? '')) change({ q: text });
    }, 300);
    return () => clearTimeout(pending);
  }, [text]);

  const post = <T,>(path: string, body: unknown) => request<Envelope<T>>(path, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
  }, csrf).then(result => result.data);
  const refresh = () => { void client.invalidateQueries({ queryKey: ['listings'] }); void client.invalidateQueries({ queryKey: ['nav'] }); };
  const send = useMutation({
    mutationFn: (ids: string[]) => post<ListingActionResult>('/listings/send', { ids }),
    onMutate: async (ids: string[]) => {
      await client.cancelQueries({ queryKey: ['listings'] });
      const before = client.getQueryData<ListingIndex>(key);
      // the sets leave "draft" at once; the answer says which of them the gate held back, and the list is read again
      if (before) client.setQueryData<ListingIndex>(key, { ...before, rows: before.rows.map(row => ids.includes(row.id)
        ? { ...row, status: { code: 'IN_REVIEW', label: t('app.ui.inreview') } } : row) });
      return { before };
    },
    onError: (_error, _ids, context) => {
      if (context?.before) client.setQueryData(key, context.before);
      setNotice({ message: t('app.web.failed'), lines: [] });
    },
    onSuccess: result => setNotice({
      message: result.done > 0 ? fill(t('app.listings.sent'), result.done) : t('app.listings.sent.none'),
      lines: result.lines.map(line => `${line.sku}: ${line.text}`),
    }),
    onSettled: refresh,
  });
  const assign = useMutation({
    mutationFn: (ids: string[]) => post<ListingActionResult>('/listings/assign', { ids, owner: owner || null }),
    onSuccess: result => {
      setAssigning(false);
      setNotice({ message: fill(t('app.listings.assign.done'), result.done), lines: result.lines.map(line => `${line.sku}: ${line.text}`) });
    },
    onError: () => setNotice({ message: t('app.web.failed'), lines: [] }),
    onSettled: refresh,
  });

  const refused = (error: unknown) => setNotice({ message: error instanceof ApiError && error.detail ? error.detail : t('app.web.failed'), lines: [] });
  // the question first: the server says how many SKUs of which account, and nothing is written until the person confirms
  const askRemoval = useMutation({
    mutationFn: (ids: string[]) => post<ListingRemoval>('/listings/remove/preview', { ids }),
    onSuccess: (result, ids) => setRemoving({ ...result, ids }),
    onError: refused,
  });
  const remove = useMutation({
    mutationFn: ({ ids, skus }: { ids: string[]; skus: number }) => download('/listings/remove/file', { ids, confirm: skus }, csrf),
    onSuccess: name => {
      setSelected(new Set());
      setNotice({ message: fill(t('app.listings.remove.done'), name), lines: [] });
    },
    onError: refused,
    onSettled: refresh,
  });

  const wait = (ids: string[]) => { waiting.current = { ids: new Set([...waiting.current.ids, ...ids]), until: Date.now() + 120_000 }; };
  const recheck = useMutation({
    mutationFn: (ids: string[]) => post<ListingActionResult>('/listings/recheck', { ids }),
    onSuccess: (result, ids) => {
      wait(ids);
      setSelected(new Set());
      setNotice({ message: fill(t('app.listings.recheck.done'), result.done, result.rows), lines: result.lines.map(line => `${line.sku}: ${line.text}`) });
    },
    onError: () => setNotice({ message: t('app.web.failed'), lines: [] }),
    onSettled: refresh,
  });
  const retitled = (id: string, title: string) => {
    const before = client.getQueryData<ListingIndex>(key);
    if (before) client.setQueryData<ListingIndex>(key, { ...before, rows: before.rows.map(row => row.id === id
      ? { ...row, title, level: { code: 'UNCHECKED', label: t('app.level.unchecked') } } : row) });
    wait([id]);
    setEditing(null);
    refresh();
  };

  const data = view.data;
  // a list by cause has no listing of its own: the way from one listing to the next stays the one of the list that was left
  useEffect(() => { if (data && data.view !== 'cause') remember(data.rows.map(row => row.id)); }, [data]);
  const sheet = (format: string) => '/app-api/listings/export?' + new URLSearchParams({
    ...Object.fromEntries(new URLSearchParams(query)), tab: data?.tab ?? 'ALL', q: data?.filters.q ?? '', account: data?.filters.account ?? '',
    owner: data?.filters.owner ?? 'all', issue: data?.filters.issue ?? 'all', brand: data?.filters.brand ?? '', store: data?.filters.store ?? '', format,
  });
  const copy = async () => {
    try {
      const response = await fetch(sheet('tsv'), { credentials: 'same-origin' });
      if (!response.ok) throw new Error(String(response.status));
      const body = await response.text();
      await navigator.clipboard.writeText(body);
      setNotice({ message: fill(t('app.listings.copied'), Math.max(0, body.split('\n').filter(Boolean).length - 1)), lines: [] });
    } catch {
      setNotice({ message: t('app.listings.copy.failed'), lines: [] });
    }
  };

  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <><h1>{t('app.listings.title')}</h1><section className="state"><p>{t('app.listings.forbidden')}</p>
      <Link className="primary" data-primary="true" to="/">{t('app.web.home')}</Link></section></>;
  }
  if (view.error && !data) {
    return <><h1>{t('app.listings.title')}</h1><ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></>;
  }
  if (!data) return <><h1>{t('app.listings.title')}</h1><Skeleton label={t('app.web.loading')} /></>;

  const first = data.empty?.code === 'FIRST_TIME';
  const byCause = data.view === 'cause';
  const rows: IndexRow[] = data.rows.map(row => ({
    id: row.id,
    title: row.title || row.sku,
    subtitle: row.variants > 0 ? `${row.sku} · ${fill(t('app.listings.variants'), row.variants)}` : row.sku,
    attention: <Issue row={row} t={t} />,
    // a listing with nothing left to do is sent from here, after the same question as for several
    action: { label: row.action.label, run: row.action.code === 'SEND' && data.bulk.send ? () => setSending([row.id]) : go(row.action.href) },
    heading: editing === row.id ? <TitleEdit row={row} csrf={csrf} t={t} onClose={() => setEditing(null)} onSaved={title => retitled(row.id, title)} /> : undefined,
    extra: <span className="listing-row-tools">
      <button type="button" className="listing-link" aria-haspopup="dialog" aria-label={fill(t('app.listings.drawer.open'), row.title || row.sku)}
        onClick={() => setPeeked(row.id)}>{t('app.listings.drawer.peek')}</button>
      {editing !== row.id && <button type="button" className="listing-link" aria-label={fill(t('app.listings.title.edit'), row.title || row.sku)}
        onClick={() => setEditing(row.id)}>{t('app.listings.title.change')}</button>}
    </span>,
    cells: {
      level: <span className={levelPill[row.level.code]}>{row.level.label}</span>,
      account: <span>{row.account.name} · {row.account.marketplace}</span>,
      status: <StatusPill plain status={row.status.code as ListingStatus} t={t} />,
      updated: <span className="whitespace-nowrap">{row.updatedLabel}</span>,
    },
  }));
  const ids = [...selected];
  const bulk = [
    ...(data.bulk.recheck ? [{ label: t('app.listings.bulk.recheck'), run: () => recheck.mutate(ids) }] : []),
    ...(data.bulk.send ? [{ label: t('app.listings.bulk.send'), run: () => setSending(ids) }] : []),
    ...(data.bulk.export ? [{ label: t('app.listings.bulk.export'), run: go(data.links.export + '?' + ids.map(id => 'member=' + id).join('&')) }] : []),
    ...(data.bulk.export ? [{ label: t('app.listings.bulk.remove'), run: () => askRemoval.mutate(ids) }] : []),
    ...(data.bulk.copy ? [{ label: t('app.listings.bulk.clone'), run: () => navigate('/listings/clone?family=1&ids=' + ids.map(encodeURIComponent).join(',')) }] : []),
    ...(data.bulk.fix ? [{ label: t('app.listings.bulk.fix'), run: () => navigate('/listings/bulk-fix', { state: { ids } }) }] : []),
    ...(data.bulk.assign ? [{ label: t('app.listings.bulk.assign'), run: () => setAssigning(open => !open) }] : []),
  ];
  const select = (name: string, label: string, value: string, options: readonly { code: string; label: string }[]): ReactNode =>
    <label><span className="sr-only">{label}</span>
      <select className={field} value={value} onChange={event => change({ [name]: event.target.value })}>
        {options.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
      </select>
    </label>;
  const filters = <div className="table-tools">
    <div className="flex flex-wrap items-center gap-3">
      <label className="min-w-48 sm:w-80"><span className="sr-only">{t('app.listings.search')}</span>
        <input type="search" className={field + ' w-full'} placeholder={t('app.listings.search')} value={text} onChange={event => setText(event.target.value)} />
      </label>
      {select('account', t('app.listings.filter.account'), data.filters.account, data.filters.accounts)}
      {select('owner', t('app.listings.filter.owner'), data.filters.owner, data.filters.owners)}
      {select('issue', t('app.listings.filter.issue'), data.filters.issue, data.filters.issues)}
      {data.filters.brands.length > 1 && select('brand', t('app.listings.filter.brand'), data.filters.brand, data.filters.brands)}
      {data.filters.stores.length > 1 && select('store', t('app.listings.filter.store'), data.filters.store, data.filters.stores)}
      {!byCause && select('group', t('app.listings.group'), data.group, data.filters.groups)}
      {(byCause || data.tab === 'ATTENTION') && <span className="ms-auto text-ink-muted">{t('app.listings.sorted')}</span>}
    </div>
    {assigning && <div className="flex flex-wrap items-end gap-2 rounded-md border border-border p-3">
      {data.bulk.assignees.length === 0 ? <p>{t('app.listings.assign.pick')}</p> : <label className="grid gap-1">{t('app.listings.assign.who')}
        <select className={field} value={owner} onChange={event => setOwner(event.target.value)}>
          <option value="">{t('app.listings.assign.nobody')}</option>
          {data.bulk.assignees.map(person => <option key={person.code} value={person.code}>{person.label}</option>)}
        </select>
      </label>}
      {data.bulk.assignees.length > 0 && <ActionButton action={{ label: t('app.listings.assign.apply'), run: () => assign.mutate(ids) }} />}
      <ActionButton action={{ label: t('app.listings.cancel'), run: () => setAssigning(false) }} kind="text" />
    </div>}
  </div>;
  const empty = first
    ? <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4">
      <h2>{t('app.listings.empty.first')}</h2><p>{t('app.listings.empty.first.detail')}</p>
      {data.links.importFile && <a className="primary" data-primary="true" href={data.links.importFile}>{t('app.listings.import')}</a>}
      {data.links.create && <Create href={data.links.create}>{t('app.listings.empty.first.create')}</Create>}
    </section>
    : byCause && data.causes.length > 0
    ? <Suspense fallback={<div className="my-3"><Skeleton label={t('app.web.loading')} /></div>}><ByCause t={t} causes={data.causes} /></Suspense>
    : <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4">
      <p>{byCause ? t('app.listings.by.empty') : data.empty?.code === 'FILTERED' ? t('app.listings.empty.filtered') : t(emptyKeys[data.tab] ?? 'app.listings.empty.all')}</p>
      {byCause && <p>{t('app.listings.by.note')}</p>}
      {data.empty?.code === 'FILTERED' && <ActionButton kind="text" action={{ label: t('app.listings.filter.clear'),
        run: () => { setText(''); change({ q: null, account: '', owner: 'all', issue: 'all', brand: null, store: null }); } }} />}
    </section>;

  const [lead, ...more] = (data.strip?.text ?? '').split('. ');
  return <div className="page" aria-busy={view.isFetching}>
    <header className="page-head">
      <div><h1>{t('app.listings.title')}</h1><p>{data.header.subline}</p></div>
      {!first && <div className="page-actions">
        {data.links.importFile && <a className={button} href={data.links.importFile}>{t('app.listings.import')}</a>}
        {data.links.create && <Create href={data.links.create} primary>{t('app.listings.create')}</Create>}
      </div>}
    </header>
    {sending && <ConfirmDialog title={fill(t('app.listings.send.confirm'), sending.length)} detail={t('app.listings.send.confirm.detail')}
      confirm={t('app.listings.bulk.send')} cancel={t('app.listings.cancel')} onCancel={() => setSending(null)}
      onConfirm={() => { send.mutate(sending); setSending(null); setSelected(new Set()); }} />}
    {removing && <ConfirmDialog danger title={removing.title} detail={removing.detail} confirm={t('app.listings.remove.run')}
      cancel={t('app.listings.cancel')} onCancel={() => setRemoving(null)}
      onConfirm={() => { remove.mutate({ ids: removing.ids, skus: removing.skus }); setRemoving(null); }} />}
    {designs && <Suspense fallback={null}><DesignsGivenLine t={t} csrf={csrf} /></Suspense>}
    {data.strip && <AlertStrip title={more.length ? lead + '.' : lead} detail={more.join('. ')} action={{ label: data.strip.action.label, run: go(data.strip.action.href) }} />}
    {notice && <Toast message={notice.message} dismiss={{ label: t('app.web.close'), run: () => setNotice(null) }} />}
    {notice && notice.lines.length > 0 && <div><p>{fill(t('app.listings.problems'), notice.lines.length)}</p>
      <ul>{notice.lines.slice(0, 10).map(line => <li key={line}>{line}</li>)}</ul></div>}
    {!byCause && data.group !== '' && data.groups.length > 0 && <section className="panel panel-pad listing-groups">
      <div className="relative max-w-full overflow-x-auto" role="region" tabIndex={0} aria-label={t('app.listings.group.caption')}>
        <table className="data-table w-full">
          <caption className="text-left font-semibold">{t('app.listings.group.caption')}</caption>
          <thead><tr>
            <th scope="col">{t('app.listings.group.name')}</th><th scope="col">{t('app.listings.group.listings')}</th>
            <th scope="col">{t('app.level.fix')}</th><th scope="col">{t('app.level.watch')}</th><th scope="col">{t('app.level.unchecked')}</th>
          </tr></thead>
          <tbody>{data.groups.map(group => <tr key={group.filter + group.label}>
            <th scope="row">{group.filter === '' ? group.label
              : <button type="button" className="listing-link" onClick={() => change({ [data.group]: group.filter })}>{group.label}</button>}</th>
            <td>{group.listings}</td><td>{group.fix}</td><td>{group.watch}</td><td>{group.unchecked}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </section>}
    <IndexTable label={t('app.listings.title')} statuses={data.tabs.map(tab => ({ id: tab.code, label: tab.label, count: tab.count }))}
      status={data.tab} onStatus={tab => change({ tab })} filters={filters} end={data.views.length > 1 && <div role="group" aria-label={t('app.listings.by')} className="switch">
        {data.views.map(option => <button key={option.code} type="button" aria-pressed={option.code === data.view}
          onClick={() => change({ view: option.code === 'cause' ? 'cause' : null })}>{option.label}</button>)}
      </div>} columns={[
        { id: 'account', label: t('app.listings.col.account') }, { id: 'level', label: t('app.listings.col.level') }, { id: 'status', label: t('app.listings.col.status') },
        { id: 'updated', label: t('app.listings.col.updated') },
      ]} attentionAfter="level" thumbs footer={<>
        <span>{t('app.listings.hint')}</span>
        <button type="button" className="btn btn-small btn-quiet" onClick={() => { void copy(); }}>{t('app.listings.bulk.copy')}</button>
        <a className="btn btn-small btn-quiet" href={sheet('csv')} download>{t('app.listings.bulk.csv')}</a>
      </>}
      rows={rows} selected={selected} onToggle={id => setSelected(current => {
        const next = new Set(current);
        if (next.has(id)) next.delete(id); else next.add(id);
        return next;
      })} allSelected={rows.length > 0 && selected.size === rows.length}
      onToggleAll={() => setSelected(selected.size === rows.length ? new Set() : new Set(rows.map(row => row.id)))}
      bulkActions={bulk} page={{ index: data.page.number - 1, count: data.page.totalPages, onChange: index => change({ page: String(index + 1) }) }}
      loading={false} empty={empty} text={{
        select: t('app.listings.col.select'), selectAll: t('app.listings.col.select.all'), keys: t('app.listings.keys'),
        selected: count => fill(t('app.listings.bulk.selected'), count), attention: t('app.listings.col.issue'),
        actions: t('app.listings.col.next'), previous: t('app.listings.page.previous'), next: t('app.listings.page.next'), loading: t('app.web.loading'),
      }} />
    {peeked && data.rows.filter(row => row.id === peeked).map(row => <Peek key={row.id} row={row} t={t} csrf={csrf} checking={recheck.isPending}
      onRecheck={data.bulk.recheck ? () => { recheck.mutate([row.id]); setPeeked(null); } : undefined} onClose={() => setPeeked(null)} />)}
  </div>;
}
