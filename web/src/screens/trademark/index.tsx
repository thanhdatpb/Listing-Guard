import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CircleDot, Radio } from 'lucide-react';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { TrademarkData, TrademarkMark, TrademarkReportResult, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Tabs } from '../../ui/Tabs';
import { Toast } from '../../ui/Toast';
import { ActionButton } from '../../ui/action';
import { button, copySheet, field, fill, post } from '../shared';
import type { Envelope } from '../shared';

type Notice = { message: string };

/** The status of a row is a word and an icon; a listing that is selling says so first, as it is the one that may harm. */
function Status({ row }: { row: TrademarkMark['list'][number] }) {
  const Icon = row.live ? Radio : CircleDot;
  return <span className={`inline-flex items-center gap-2 ${row.live ? 'font-semibold text-danger' : ''}`}><Icon aria-hidden="true" size={16} />{row.status.label}</span>;
}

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
  return <section aria-labelledby={`mark-${mark.id}`} className="grid min-w-0 gap-3 rounded-lg border border-border p-4">
    <header className="grid gap-1">
      <h2 id={`mark-${mark.id}`} className="m-0">{mark.title}</h2>
      <p className="m-0 text-ink-muted">
        {mark.detail}
        {mark.detail && mark.usptoUrl && ' · '}
        {mark.usptoUrl && <a href={mark.usptoUrl} target="_blank" rel="noreferrer noopener">{t('app.trademark.uspto')}</a>}
      </p>
    </header>
    <div className="flex flex-wrap items-center gap-2">
      {mark.fix && <a className={first ? 'primary' : button} data-primary={first || undefined} href={mark.fix.href}>{mark.fix.label}</a>}
      {mark.fix && <a className={button} href={mark.fix.impact}>{t('app.bulkfix.impact.link')}</a>}
      {mark.canReport && <ActionButton kind="text" action={{ label: t('app.trademark.report'), run: () => setReporting(open => !open) }} />}
      {lead && mark.assignees.length > 0 && <ActionButton action={{ label: t('app.trademark.assign'), run: () => setAssigning(open => !open) }} />}
      <ActionButton action={{ label: t('app.trademark.copy'), run: () => { void copy(); } }} />
      <a className={button} href={sheet('csv')} download>{t('app.trademark.csv')}</a>
    </div>
    {reporting && <form className="flex flex-wrap items-end gap-2 rounded-md border border-border p-3" onSubmit={event => { event.preventDefault(); report.mutate(); }}>
      <label className="grid min-w-48 flex-1 gap-1">{t('app.trademark.report.reason')}
        <input className={field} value={reason} maxLength={200} required onChange={event => setReason(event.target.value)} />
      </label>
      <button type="submit" className={button} disabled={report.isPending || reason.trim() === ''}>{t('app.trademark.report.send')}</button>
      <ActionButton kind="text" action={{ label: t('app.listings.cancel'), run: () => setReporting(false) }} />
    </form>}
    {assigning && <div className="flex flex-wrap items-end gap-2 rounded-md border border-border p-3">
      <label className="grid gap-1">{t('app.listings.assign.who')}
        <select className={field} value={owner} onChange={event => setOwner(event.target.value)}>
          <option value="">{t('app.listings.assign.nobody')}</option>
          {mark.assignees.map(person => <option key={person.code} value={person.code}>{person.label}</option>)}
        </select>
      </label>
      <ActionButton action={{ label: t('app.listings.assign.apply'), run: () => assign.mutate() }} />
      <ActionButton kind="text" action={{ label: t('app.listings.cancel'), run: () => setAssigning(false) }} />
    </div>}
    <div className="max-w-full overflow-x-auto rounded-md border border-border">
      <table className="w-full min-w-[32rem] text-left" aria-label={mark.label}>
        <thead><tr>
          <th scope="col" className="p-2">{t('app.trademark.col.sku')}</th>
          <th scope="col">{t('app.trademark.col.place')}</th>
          <th scope="col">{t('app.trademark.col.status')}</th>
          <th scope="col">{t('app.trademark.col.hint')}</th>
          {lead && <th scope="col">{t('app.trademark.col.owner')}</th>}
        </tr></thead>
        <tbody>{mark.list.map(row => <tr key={row.alertId} className="border-t border-border align-top">
          <th scope="row" className="p-2 font-normal">
            <a href={row.href}>{row.sku}</a>
            {row.title && <span className="block text-ink-muted">{row.title}</span>}
          </th>
          <td className="pr-2">{row.place}</td>
          <td className="pr-2"><Status row={row} />
            {row.asked && <span className="block text-ink-muted">{t('app.trademark.asked')}</span>}
            {row.closedNote && <span className="block text-ink-muted">{row.closedNote}</span>}
          </td>
          <td className="pr-2">{row.hint}</td>
          {lead && <td className="pr-2">{row.owner ?? ''}</td>}
        </tr>)}</tbody>
      </table>
    </div>
    {mark.moreRows > 0 && <p className="m-0 text-ink-muted">{fill(t('app.trademark.more.rows'), mark.moreRows)}</p>}
  </section>;
}

export default function Trademark({ t, csrf }: { t: Translate; csrf: string }) {
  const [params, setParams] = useSearchParams();
  const client = useQueryClient();
  const project = params.get('project') ?? '';
  const tab = params.get('tab') ?? '';
  const view = useQuery<TrademarkData>({
    queryKey: ['trademark', project, tab],
    queryFn: ({ signal }) => request<Envelope<TrademarkData>>('/trademark?' + new URLSearchParams({ project, tab }), { signal }).then(body => body.data),
    retry: false,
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
    ? <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4">
      <h2>{data.empty.title}</h2><p>{data.empty.detail}</p>
      {data.empty.action && <a className="primary" data-primary="true" href={data.empty.action.code}>{data.empty.action.label}</a>}
    </section>
    : <div className="grid min-w-0 gap-4">
      {data.marks.map((mark, index) => <MarkGroup key={mark.id} mark={mark} data={data} first={index === 0} t={t} csrf={csrf}
        tell={message => setNotice({ message })} refresh={refresh} />)}
      {data.moreMarks > 0 && <p className="m-0 text-ink-muted">{fill(t('app.trademark.more.marks'), data.moreMarks)}</p>}
    </div>;

  return <div className="grid min-w-0 gap-4" aria-busy={view.isFetching}>
    <header className="flex flex-wrap items-start justify-between gap-3">
      <div>{title}<p className="m-0 text-ink-muted">{data.header.subline}</p></div>
      {data.can.toggleEmail && <label className="inline-flex min-h-9 items-center gap-2">
        <input type="checkbox" className="size-5 accent-brand" checked={data.header.emailDigest} disabled={email.isPending}
          onChange={event => email.mutate(event.target.checked)} />{t('app.trademark.email')}
      </label>}
    </header>
    {notice && <Toast message={notice.message} dismiss={{ label: t('app.web.close'), run: () => setNotice(null) }} />}
    <Tabs label={t('app.trademark.tabs')} selected={data.tab} onSelect={next => setParams(current => {
      const changed = new URLSearchParams(current);
      changed.set('tab', next);
      return changed;
    })} items={data.tabs.map(item => ({ id: item.code, label: item.label, count: item.count, content: body }))} />
  </div>;
}
