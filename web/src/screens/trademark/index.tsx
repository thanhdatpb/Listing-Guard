import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Diamond } from 'lucide-react';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { TrademarkData, TrademarkMark, TrademarkReportResult, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Tabs } from '../../ui/Tabs';
import { Toast } from '../../ui/Toast';
import { usePolling } from '../../ui/polling';
import { UsptoStatus } from '../../ui/UsptoCheck';
import { ActionButton } from '../../ui/action';
import { button, copySheet, field, fill, post } from '../shared';
import type { Envelope } from '../shared';
import './trademark.css';

type Notice = { message: string };

const tones: Record<string, string> = { NOW: 'fill-danger text-danger', WATCH: 'fill-warning text-warning' };

function MarkGroup({ mark, data, first, t, csrf, tell, refresh }: {
  mark: TrademarkMark; data: TrademarkData; first: boolean; t: Translate; csrf: string; tell: (message: string) => void; refresh: () => void;
}) {
  const [reporting, setReporting] = useState(false);
  const [assigning, setAssigning] = useState(false);
  const [reason, setReason] = useState('');
  const [owner, setOwner] = useState('');
  const sheet = (format: string) => data.links.sheet + '?' + new URLSearchParams({ format, project: data.project, tab: data.tab, mark: mark.id });
  const report = useMutation({
    mutationFn: () => post<TrademarkReportResult>(data.links.report.replace('/app-api', ''), { ids: mark.alertIds, reason }, csrf),
    onSuccess: result => {
      setReporting(false);
      setReason('');
      tell(fill(t('app.trademark.report.sent'), result.asked) + (result.refused > 0 ? ' ' + fill(t('app.trademark.report.partial'), result.refused) : ''));
      refresh();
    },
    onError: () => tell(t('app.trademark.report.failed')),
  });
  const assign = useMutation({
    mutationFn: () => post<{ done: number }>('/listings/assign', { ids: [...new Set(mark.list.map(row => row.rootId))], owner: owner || null }, csrf),
    onSuccess: result => {
      setAssigning(false);
      tell(fill(t('app.listings.assign.done'), result.done));
      refresh();
    },
    onError: () => tell(t('app.web.failed')),
  });
  const copy = async () => {
    try {
      tell(fill(t('app.trademark.copied'), await copySheet(sheet('tsv'))));
    } catch {
      tell(t('app.trademark.copy.failed'));
    }
  };
  const lead = data.can.lead;
  // the most urgent mark is shown whole; the others are one line, with the rest a click away
  const open = mark.listings === 1 ? mark.list[0]?.href : undefined;
  const summary = open ? [mark.list[0].sku, mark.list[0].place, mark.detail].filter(Boolean).join(' · ') : mark.detail;
  const fix = mark.fix && <a className={first ? 'primary' : button} data-primary={first || undefined} href={mark.fix.href}>{mark.fix.label}</a>;
  const filing = mark.uspto && <div className="mark-filing"><UsptoStatus t={t} csrf={csrf} filing={mark.uspto} path="/trademark/uspto-check" changed={refresh} /></div>;
  const flag = mark.canReport && <ActionButton kind="text" action={{ label: t('app.trademark.report'), run: () => setReporting(current => !current) }} />;
  const more = <div className="table-foot table-pages">
    {mark.fix && <a className="btn btn-small btn-quiet" href={mark.fix.impact}>{t('app.bulkfix.impact.link')}</a>}
    {lead && mark.assignees.length > 0 && <button type="button" className="btn btn-small btn-quiet" onClick={() => setAssigning(current => !current)}>
      {t('app.trademark.assign')}</button>}
    <button type="button" className="btn btn-small btn-quiet" onClick={() => { void copy(); }}>{t('app.trademark.copy')}</button>
    <a className="btn btn-small btn-quiet" href={sheet('csv')} download>{t('app.trademark.csv')}</a>
  </div>;
  const forms = <>
    {reporting && <form className="mark-form" onSubmit={event => { event.preventDefault(); report.mutate(); }}>
      <label className="grid min-w-48 flex-1 gap-1">{t('app.trademark.report.reason')}
        <input className={field} value={reason} maxLength={200} required onChange={event => setReason(event.target.value)} />
      </label>
      <button type="submit" className={button} disabled={report.isPending || reason.trim() === ''}>{t('app.trademark.report.send')}</button>
      <ActionButton kind="text" action={{ label: t('app.listings.cancel'), run: () => setReporting(false) }} />
    </form>}
    {assigning && <div className="mark-form">
      <label className="grid gap-1">{t('app.listings.assign.who')}
        <select className={field} value={owner} onChange={event => setOwner(event.target.value)}>
          <option value="">{t('app.listings.assign.nobody')}</option>
          {mark.assignees.map(person => <option key={person.code} value={person.code}>{person.label}</option>)}
        </select>
      </label>
      <ActionButton action={{ label: t('app.listings.assign.apply'), run: () => assign.mutate() }} />
      <ActionButton kind="text" action={{ label: t('app.listings.cancel'), run: () => setAssigning(false) }} />
    </div>}
  </>;
  const rows = <>
    <div className="relative max-w-full overflow-x-auto">
      <table className="data-table min-w-[32rem]" aria-label={mark.label}>
        <thead><tr>
          <th scope="col">{t('app.trademark.col.sku')}</th>
          <th scope="col">{t('app.trademark.col.place')}</th>
          <th scope="col">{t('app.trademark.col.status')}</th>
          <th scope="col">{t('app.trademark.col.hint')}</th>
          {lead && <th scope="col">{t('app.trademark.col.owner')}</th>}
        </tr></thead>
        <tbody>{mark.list.map(row => <tr key={row.alertId}>
          <th scope="row">
            <a className="font-mono" href={row.href}>{row.sku}</a>
            {row.title && <> <span className="text-ink-muted">{row.title}</span></>}
          </th>
          <td>{row.place}</td>
          <td>{row.status.label}
            {row.asked && <span className="block text-ink-muted">{t('app.trademark.asked')}</span>}
            {row.closedNote && <span className="block text-ink-muted">{row.closedNote}</span>}
          </td>
          <td>{row.hint}</td>
          {lead && <td>{row.owner ?? ''}</td>}
        </tr>)}</tbody>
      </table>
    </div>
    {mark.moreRows > 0 && <p className="mark-note">{fill(t('app.trademark.more.rows'), mark.moreRows)}</p>}
  </>;
  return <section aria-labelledby={`mark-${mark.id}`} className="panel min-w-0">
    <header className="mark-head">
      <Diamond aria-hidden="true" size={16} className={tones[data.tab] ?? 'text-ink-muted'} />
      <div className="mark-name">
        <h2 id={`mark-${mark.id}`}>{mark.title}</h2>
        <p>
          {first ? mark.detail : summary}
          {mark.detail && mark.usptoUrl && ' · '}
          {mark.usptoUrl && <a href={mark.usptoUrl} target="_blank" rel="noreferrer noopener">{t('app.trademark.uspto')}</a>}
        </p>
      </div>
      <div className="page-actions">
        {first ? <>{flag}{fix}</> : open && <a className={button} href={open}>{t('app.trademark.open')}</a>}
      </div>
    </header>
    {first ? <>{filing}{forms}{rows}{more}</> : <details className="mark-more">
      <summary>{t('app.trademark.details')}</summary>
      {(mark.fix || mark.canReport) && <div className="mark-form">{fix}{flag}</div>}
      {filing}{forms}{rows}{more}
    </details>}
  </section>;
}

export default function Trademark({ t, csrf }: { t: Translate; csrf: string }) {
  const [params, setParams] = useSearchParams();
  const client = useQueryClient();
  const project = params.get('project') ?? '';
  const tab = params.get('tab') ?? '';
  const query = params.get('q') ?? '';
  const [draft, setDraft] = useState(query);
  const [recent, setRecent] = useState<Record<string, string[]>>({});
  const submitSearch = (value: string) => {
    const term = value.trim();
    setParams(current => {
      const next = new URLSearchParams(current);
      if (term) next.set('q', term);
      else next.delete('q');
      return next;
    });
    setDraft(term);
    if (term) setRecent(current => ({ ...current, [project]: [term, ...(current[project] ?? []).filter(entry => entry !== term)].slice(0, 5) }));
  };
  const uspto = usePolling();
  const view = useQuery<TrademarkData>({
    queryKey: ['trademark', project, tab, query],
    queryFn: ({ signal }) => request<Envelope<TrademarkData>>('/trademark?' + new URLSearchParams({ project, tab, ...(query ? { q: query } : {}) }), { signal }).then(body => body.data),
    retry: false,
    refetchInterval: current => uspto(current.queryHash, current.state.data?.marks.some(mark => mark.uspto?.pending)),
  });
  const [notice, setNotice] = useState<Notice | null>(null);
  const refresh = () => { void client.invalidateQueries({ queryKey: ['trademark'] }); void client.invalidateQueries({ queryKey: ['nav'] }); };
  const email = useMutation({
    mutationFn: (enabled: boolean) => post<{ enabled: boolean }>('/trademark/email', { enabled }, csrf),
    onSuccess: refresh,
    onError: () => setNotice({ message: t('app.web.failed') }),
  });
  const data = view.data;
  const title = <h1>{t('app.trademark.page')}</h1>;

  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <>{title}<section className="state"><p>{t('app.trademark.forbidden')}</p>
      <Link className="primary" data-primary="true" to="/">{t('app.web.home')}</Link></section></>;
  }
  if (view.error && !data) {
    return <>{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></>;
  }
  if (!data) return <>{title}<Skeleton label={t('app.web.loading')} /></>;

  const body = data.empty
    ? <section className="panel panel-pad justify-items-start">
      <h2>{query ? t('app.trademark.search.empty') : data.empty.title}</h2>{!query && <p>{data.empty.detail}</p>}
      {!query && data.empty.action && <a className="primary" data-primary="true" href={data.empty.action.code}>{data.empty.action.label}</a>}
    </section>
    : <div className="page">
      {data.marks.map((mark, index) => <MarkGroup key={mark.id} mark={mark} data={data} first={index === 0} t={t} csrf={csrf}
        tell={message => setNotice({ message })} refresh={refresh} />)}
      {data.moreMarks > 0 && <p className="m-0 text-ink-muted">{fill(t('app.trademark.more.marks'), data.moreMarks)}</p>}
    </div>;

  return <div className="page" aria-busy={view.isFetching}>
    <header className="page-head">
      <div>{title}<p title={data.header.subline}>{data.header.subline}</p></div>
      {data.can.toggleEmail && <label className="inline-flex min-h-9 items-center gap-2">
        <input type="checkbox" className="size-5 accent-brand" checked={data.header.emailDigest} disabled={email.isPending}
          onChange={event => email.mutate(event.target.checked)} />{t('app.trademark.email')}
      </label>}
    </header>
    <form className="mark-form" onSubmit={event => { event.preventDefault(); submitSearch(draft); }}>
      <label className="grid min-w-48 flex-1 gap-1">{t('app.trademark.search')}
        <input type="search" className={field} maxLength={120} value={draft} onChange={event => setDraft(event.target.value)} />
      </label>
      <button type="submit" className={button}>{t('app.trademark.search.submit')}</button>
      {query && <button type="button" className={button} onClick={() => submitSearch('')}>{t('app.trademark.search.clear')}</button>}
    </form>
    {!!recent[project]?.length && <div className="mark-form" aria-label={t('app.trademark.search.recent')}>
      <span>{t('app.trademark.search.recent')}</span>
      {recent[project].map(term => <button key={term} type="button" className={button} onClick={() => submitSearch(term)}>{term}</button>)}
    </div>}
    {notice && <Toast message={notice.message} dismiss={{ label: t('app.web.close'), run: () => setNotice(null) }} />}
    <Tabs label={t('app.trademark.tabs')} selected={data.tab} onSelect={next => setParams(current => {
      const changed = new URLSearchParams(current);
      changed.set('tab', next);
      return changed;
    })} items={data.tabs.map(item => ({ id: item.code, label: item.label, count: item.count, content: body }))} />
  </div>;
}
