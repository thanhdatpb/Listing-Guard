import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Eye, MessageSquare, TriangleAlert } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ListingActionResult, ListingIndex, Translate } from '../../api/client';
import { AlertStrip } from '../../ui/AlertStrip';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { ErrorState } from '../../ui/ErrorState';
import { IndexTable, type IndexRow } from '../../ui/IndexTable';
import { Skeleton } from '../../ui/Skeleton';
import { remember } from '../listing/neighbours';
import { StatusPill, type ListingStatus } from '../../ui/StatusPill';
import { Toast } from '../../ui/Toast';
import { ActionButton } from '../../ui/action';

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const emptyKeys: Record<string, string> = {
  ATTENTION: 'app.listings.empty.attention',
  DRAFT: 'app.listings.empty.draft',
  REVIEW: 'app.listings.empty.review',
  READY: 'app.listings.empty.ready',
  LIVE: 'app.listings.empty.live',
  ALL: 'app.listings.empty.all',
};

/** What the address carries: the project, the tab, the page and the filters. A filter or a tab sends the page back to the first. */
/** The way to the form of a new listing: a page of this app when the server says so, else the Console's. */
function Create({ href, primary, children }: { href: string; primary?: boolean; children: ReactNode }) {
  const props = primary ? { className: 'primary', 'data-primary': 'true' } : {};
  return href.startsWith('/app/') ? <Link to={href.replace(/^\/app/, '')} {...props}>{children}</Link> : <a href={href} {...props}>{children}</a>;
}

const KEPT = ['project', 'tab', 'page', 'q', 'account', 'owner', 'issue'] as const;

const fill = (text: string, ...values: (string | number)[]) => values.reduce<string>((result, value, index) => result.replace(`{${index}}`, String(value)), text);
const go = (href: string) => () => window.location.assign(href);
const button = 'rounded-md px-3 py-2 border border-border';
const field = 'min-h-9 min-w-0 rounded-md border border-border bg-surface-0 px-2 py-1';

type Envelope<T> = { data: T };
type Notice = { message: string; lines: readonly string[] };

const severity = {
  NOW: [TriangleAlert, 'bg-danger-subtle text-danger'],
  FEEDBACK: [MessageSquare, 'bg-warning-subtle text-warning'],
  WATCH: [Eye, 'bg-surface-0 text-ink'],
} as const;

function Issue({ row, t }: { row: ListingIndex['rows'][number]; t: Translate }) {
  if (!row.issue) return null;
  const [Icon, tone] = severity[row.issue.severity as keyof typeof severity] ?? severity.WATCH;
  return <span className="grid justify-items-start gap-1">
    <span className={`inline-flex items-center gap-2 rounded-full px-2 py-1 ${tone}`}><Icon aria-hidden="true" size={16} />{row.issue.label}</span>
    {row.moreIssues > 0 && <span className="text-ink-muted">{fill(t('app.listings.more'), row.moreIssues)}</span>}
  </span>;
}

export default function Listings({ t, csrf }: { t: Translate; csrf: string }) {
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const query = useMemo(() => {
    const next = new URLSearchParams();
    for (const key of KEPT) if (params.has(key)) next.set(key, params.get(key) ?? '');
    return next.toString();
  }, [params]);
  const key = ['listings', query];
  const view = useQuery<ListingIndex>({
    queryKey: key,
    queryFn: ({ signal }) => request<Envelope<ListingIndex>>('/listings?' + query, { signal }).then(body => body.data),
    placeholderData: keepPreviousData,
    retry: false,
  });
  const [selected, setSelected] = useState<ReadonlySet<string>>(new Set());
  const arrived = (useLocation().state as { notice?: string } | null)?.notice;
  const [notice, setNotice] = useState<Notice | null>(arrived ? { message: arrived, lines: [] } : null);
  const [assigning, setAssigning] = useState(false);
  const [sending, setSending] = useState<string[] | null>(null);
  const [owner, setOwner] = useState('');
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

  const data = view.data;
  useEffect(() => { if (data) remember(data.rows.map(row => row.id)); }, [data]);
  const sheet = (format: string) => '/app-api/listings/export?' + new URLSearchParams({
    ...Object.fromEntries(new URLSearchParams(query)), tab: data?.tab ?? 'ALL', q: data?.filters.q ?? '', account: data?.filters.account ?? '',
    owner: data?.filters.owner ?? 'all', issue: data?.filters.issue ?? 'all', format,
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
      <a className="primary" data-primary="true" href="/console">{t('app.web.back')}</a></section></>;
  }
  if (view.error && !data) {
    return <><h1>{t('app.listings.title')}</h1><ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></>;
  }
  if (!data) return <><h1>{t('app.listings.title')}</h1><Skeleton label={t('app.web.loading')} /></>;

  const first = data.empty?.code === 'FIRST_TIME';
  const rows: IndexRow[] = data.rows.map(row => ({
    id: row.id,
    title: row.title || row.sku,
    subtitle: row.variants > 0 ? `${row.sku} · ${fill(t('app.listings.variants'), row.variants)}` : row.sku,
    attention: <Issue row={row} t={t} />,
    action: { label: row.action.label, run: go(row.action.href) },
    cells: {
      account: <span>{row.account.name}<span className="block text-ink-muted">{row.account.marketplace}</span></span>,
      status: <StatusPill status={row.status.code as ListingStatus} t={t} />,
      updated: <span className="whitespace-nowrap">{row.updatedLabel}</span>,
    },
  }));
  const ids = [...selected];
  const bulk = [
    ...(data.bulk.send ? [{ label: t('app.listings.bulk.send'), run: () => setSending(ids) }] : []),
    ...(data.bulk.export ? [{ label: t('app.listings.bulk.export'), run: go(data.links.export + '?' + ids.map(id => 'member=' + id).join('&')) }] : []),
    ...(data.bulk.copy ? [{ label: t('app.listings.bulk.clone'), run: () => navigate('/listings/clone?family=1&ids=' + ids.map(encodeURIComponent).join(',')) }] : []),
    ...(data.bulk.fix ? [{ label: t('app.listings.bulk.fix'), run: () => navigate('/listings/bulk-fix', { state: { ids } }) }] : []),
    ...(data.bulk.assign ? [{ label: t('app.listings.bulk.assign'), run: () => setAssigning(open => !open) }] : []),
  ];
  const select = (name: string, label: string, value: string, options: readonly { code: string; label: string }[]): ReactNode =>
    <label className="grid gap-1 text-ink-muted">{label}
      <select className={field} value={value} onChange={event => change({ [name]: event.target.value })}>
        {options.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
      </select>
    </label>;
  const filters = <div className="grid gap-3">
    <div className="flex flex-wrap items-end gap-3">
      <label className="grid min-w-48 flex-1 gap-1 text-ink-muted">{t('app.listings.search')}
        <input type="search" className={field} value={text} onChange={event => setText(event.target.value)} />
      </label>
      {select('account', t('app.listings.filter.account'), data.filters.account, data.filters.accounts)}
      {select('owner', t('app.listings.filter.owner'), data.filters.owner, data.filters.owners)}
      {select('issue', t('app.listings.filter.issue'), data.filters.issue, data.filters.issues)}
    </div>
    <div className="flex flex-wrap items-center gap-2">
      <button type="button" className={button} onClick={() => { void copy(); }}>{t('app.listings.bulk.copy')}</button>
      <a className={button} href={sheet('csv')} download>{t('app.listings.bulk.csv')}</a>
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
    : <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4">
      <p>{data.empty?.code === 'FILTERED' ? t('app.listings.empty.filtered') : t(emptyKeys[data.tab] ?? 'app.listings.empty.all')}</p>
      {data.empty?.code === 'FILTERED' && <ActionButton kind="text" action={{ label: t('app.listings.filter.clear'),
        run: () => { setText(''); change({ q: null, account: '', owner: 'all', issue: 'all' }); } }} />}
    </section>;

  return <div className="grid min-w-0 gap-4" aria-busy={view.isFetching}>
    <header className="flex flex-wrap items-start justify-between gap-3">
      <div><h1>{t('app.listings.title')}</h1><p className="m-0 text-ink-muted">{data.header.subline}</p></div>
      {!first && <div className="flex flex-wrap gap-2">
        {data.links.importFile && <a className={button} href={data.links.importFile}>{t('app.listings.import')}</a>}
        {data.links.create && <Create href={data.links.create} primary>{t('app.listings.create')}</Create>}
      </div>}
    </header>
    {sending && <ConfirmDialog title={fill(t('app.listings.send.confirm'), sending.length)} detail={t('app.listings.send.confirm.detail')}
      confirm={t('app.listings.bulk.send')} cancel={t('app.listings.cancel')} onCancel={() => setSending(null)}
      onConfirm={() => { send.mutate(sending); setSending(null); setSelected(new Set()); }} />}
    {data.strip && <AlertStrip title={data.strip.text} detail="" action={{ label: data.strip.action.label, run: go(data.strip.action.href) }} />}
    {notice && <Toast message={notice.message} dismiss={{ label: t('app.web.close'), run: () => setNotice(null) }} />}
    {notice && notice.lines.length > 0 && <div><p>{fill(t('app.listings.problems'), notice.lines.length)}</p>
      <ul>{notice.lines.slice(0, 10).map(line => <li key={line}>{line}</li>)}</ul></div>}
    <IndexTable label={t('app.listings.title')} statuses={data.tabs.map(tab => ({ id: tab.code, label: tab.label, count: tab.count }))}
      status={data.tab} onStatus={tab => change({ tab })} filters={filters} columns={[
        { id: 'account', label: t('app.listings.col.account') }, { id: 'status', label: t('app.listings.col.status') },
        { id: 'updated', label: t('app.listings.col.updated') },
      ]} thumbs note={data.tab === 'ATTENTION' ? t('app.listings.sorted') : undefined}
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
        actions: t('app.listings.col.action'), previous: t('app.listings.page.previous'), next: t('app.listings.page.next'), loading: t('app.web.loading'),
      }} />
  </div>;
}
