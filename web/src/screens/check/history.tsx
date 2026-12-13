import { useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';
import type { CheckHistoryPage, CheckHistoryResult, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, get } from '../shared';

const FILTERS = ['period', 'status', 'marketplace', 'checker', 'sku'] as const;

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const levelKeys: Record<string, string> = {
  error: 'app.hist.level.error', warning: 'app.hist.level.warning', info: 'app.hist.level.info',
  high: 'app.hist.level.high', medium: 'app.hist.level.medium', low: 'app.hist.level.low',
};

function Stored({ pack, id, t }: { pack: string; id: string; t: Translate }) {
  const result = useQuery<CheckHistoryResult>({ queryKey: ['check-history-open', pack, id], queryFn: ({ signal }) => get<CheckHistoryResult>(`/check/history/${pack}/${id}`, signal), retry: false });
  const back = <Link className={button} to="/check/history">{t('app.hist.back')}</Link>;
  if (result.error) return <section className="state"><p>{t('app.hist.gone')}</p>{back}</section>;
  const data = result.data;
  if (!data) return <Skeleton label={t('app.web.loading')} />;
  return <div className="grid min-w-0 gap-3">
    <div className="flex flex-wrap items-center gap-2"><h2 className="m-0">{t('app.hist.result')}</h2>{back}</div>
    <p className="m-0 text-ink-muted">{fill(t('app.hist.result.meta'), data.pack, data.marketplace, data.status)}</p>
    {data.findings.length === 0 ? <p className="m-0">{t('app.hist.nofinding')}</p>
      : <ul className="m-0 grid list-none gap-2 p-0">{data.findings.map((finding, index) => <li key={index} className="grid gap-1 rounded-md border border-border p-3">
        <p className="m-0"><strong>{t(levelKeys[finding.level] ?? 'app.hist.level.info')}</strong> · {finding.field} · {finding.message}</p>
        {finding.value && <p className="m-0 text-ink-muted">{finding.value}</p>}
        {finding.mark && <p className="m-0 text-ink-muted">{fill(t('app.hist.mark'), finding.mark)}</p>}
        {finding.suggestion && <p className="m-0">{finding.suggestion}</p>}
      </li>)}</ul>}
  </div>;
}

export default function History({ t }: { t: Translate }) {
  const [params, setParams] = useSearchParams();
  const open = params.get('open');
  const query = params.toString();
  const page = useQuery<CheckHistoryPage>({ queryKey: ['check-history', query], queryFn: ({ signal }) => get<CheckHistoryPage>('/check/history' + (query ? '?' + query : ''), signal), retry: false, enabled: !open });
  if (open) {
    const [pack, id] = open.split('/');
    return <Stored pack={pack} id={id} t={t} />;
  }
  if (page.error && !page.data) {
    return <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void page.refetch(); } }} />;
  }
  const data = page.data;
  if (!data) return <Skeleton label={t('app.web.loading')} />;
  const filters = data.filters;
  const go = (changes: Record<string, string>) => {
    const next = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value); else next.delete(key);
    }
    setParams(next);
  };
  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const changes: Record<string, string> = { page: '' };
    for (const key of FILTERS) changes[key] = String(form.get(key) ?? '');
    go(changes);
  };
  return <div className="grid min-w-0 gap-3">
    <h2 className="m-0">{t('app.hist.title')}</h2>
    <p className="m-0 text-ink-muted">{t('app.hist.intro')}</p>
    <form className="flex flex-wrap items-end gap-2" role="search" aria-label={t('app.hist.filters')} onSubmit={submit}>
      <select className={field} name="period" defaultValue={filters.period} aria-label={t('app.hist.period')}>
        <option value="all">{t('app.hist.period.all')}</option><option value="7">{t('app.hist.period.week')}</option>
        <option value="30">{t('app.hist.period.month')}</option><option value="90">{t('app.hist.period.quarter')}</option>
      </select>
      <select className={field} name="status" defaultValue={filters.status} aria-label={t('app.hist.status')}>
        <option value="">{t('app.hist.status.any')}</option><option value="COMPLETE">{t('app.hist.status.complete')}</option>
        <option value="INCOMPLETE">{t('app.hist.status.incomplete')}</option><option value="FAILED">{t('app.hist.status.failed')}</option>
      </select>
      <select className={field} name="marketplace" defaultValue={filters.marketplace} aria-label={t('app.hist.marketplace')}>
        <option value="">{t('app.hist.marketplace.any')}</option><option value="ETSY">Etsy</option><option value="AMAZON">Amazon</option>
      </select>
      <select className={field} name="checker" defaultValue={filters.checker} aria-label={t('app.hist.checker')}>
        <option value="">{t('app.hist.checker.any')}</option>{data.checkers.map(who => <option key={who} value={who}>{who}</option>)}
      </select>
      <input className={field} type="search" name="sku" defaultValue={filters.sku} autoComplete="off" placeholder={t('app.hist.sku')} aria-label={t('app.hist.sku')} />
      <button type="submit" className={button}>{t('app.hist.filter')}</button>
      {filters.active && <Link className={button} to="/check/history">{t('app.hist.reset')}</Link>}
    </form>
    {data.rows.length === 0
      ? <section className="state"><p>{t(filters.active ? 'app.hist.empty.filtered' : 'app.hist.empty')}</p></section>
      : <div className="max-w-full overflow-x-auto rounded-md border border-border">
        <table className="w-full min-w-[40rem] text-left" aria-label={t('app.hist.caption')}>
          <thead><tr>
            <th scope="col" className="p-2">{t('app.hist.col.time')}</th><th scope="col">{t('app.hist.col.checker')}</th><th scope="col">{t('app.hist.col.marketplace')}</th>
            <th scope="col">{t('app.hist.col.sku')}</th><th scope="col">{t('app.hist.col.rows')}</th><th scope="col">{t('app.hist.col.errors')}</th>
            <th scope="col">{t('app.hist.col.trademarks')}</th><th scope="col">{t('app.hist.col.feedback')}</th><th scope="col"><span className="sr-only">{t('app.hist.col.open')}</span></th>
          </tr></thead>
          <tbody>{data.rows.map(row => <tr key={row.pack + row.id} className="border-t border-border align-top">
            <th scope="row" className="p-2 font-normal">{row.when}</th><td>{row.checker}</td><td>{row.marketplace}</td><td>{row.sku || '—'}</td>
            <td>{row.rows}</td><td>{row.errors}</td><td>{row.trademarks}</td>
            <td>{row.feedbackTotal === 0 ? '—' : row.feedbackGiven === 0 ? t('app.hist.nofeedback') : fill(t('app.hist.feedback'), row.feedbackGiven, row.feedbackTotal)}</td>
            <td><Link to={{ search: '?' + new URLSearchParams({ open: `${row.pack}/${row.id}` }) }} aria-label={fill(t('app.hist.open.aria'), row.when)}>{t('app.hist.open')}</Link></td>
          </tr>)}</tbody>
        </table>
      </div>}
    {data.rows.length > 0 && <div className="flex flex-wrap items-center gap-2">
      <p className="m-0 text-ink-muted">{fill(t('app.hist.shown'), data.first, data.last, data.total)}</p>
      {data.pages > 1 && <>
        <button type="button" className={button} disabled={data.page === 0} onClick={() => go({ page: String(data.page - 1) })}>{t('app.hist.previous')}</button>
        <span>{fill(t('app.hist.page'), data.page + 1, data.pages)}</span>
        <button type="button" className={button} disabled={data.page + 1 >= data.pages} onClick={() => go({ page: String(data.page + 1) })}>{t('app.hist.next')}</button>
      </>}
    </div>}
  </div>;
}
