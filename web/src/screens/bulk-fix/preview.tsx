import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { BulkFixApplied, BulkFixImpact, BulkFixPreview, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, get, post } from '../shared';
import '../files.css';
import '../listing/listing.css';

/** An address of the Console's pages is the app's: the server says `/app/...`, the router wants what follows. */
export const local = (href: string) => href.replace(/^\/app/, '');

/** What the chosen rows would do: the figures, how the sets stand, what would happen to them and a sample of rows cell by cell. */
export function Impact({ impact, t }: { impact: BulkFixImpact; t: Translate }) {
  return <section className="files-card" aria-label={t('app.bulkfix.impact')}>
    <h2>{impact.headline}</h2>
    <dl className="listing-tools">{impact.figures.map(figure => <div key={figure.code} className="listing-tool" data-severity={figure.severity}>
      <dt>{figure.label}</dt><dd>{figure.value}</dd></div>)}</dl>
    {impact.statuses.length > 0 && <ul>{impact.statuses.map(line => <li key={line.label}>{line.label}: {fill(t('app.bulkfix.status'), line.sets, line.rows)}</li>)}</ul>}
    {impact.notes.map(note => <p key={note} className="files-note">{note}</p>)}
    {impact.sample.length > 0 && <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.bulkfix.sample')}>
      <table>
        <thead><tr><th scope="col">{t('app.bulkfix.col.sku')}</th><th scope="col">{t('app.bulkfix.col.changes')}</th><th scope="col">{t('app.bulkfix.col.check')}</th></tr></thead>
        <tbody>{impact.sample.map(row => <tr key={row.sku + row.account}>
          <th scope="row"><Link to={local(row.href)}><span className="listing-sku">{row.sku}</span></Link> <span className="files-note">{row.account}</span></th>
          <td>{row.cells.map(cell => <p key={cell.header}><strong>{cell.header}</strong>: <del>{cell.before || t('app.bulkfix.empty')}</del> <ins>{cell.after || t('app.bulkfix.empty')}</ins></p>)}</td>
          <td><span className="listing-chip" data-severity={row.severity}>{row.result}</span></td>
        </tr>)}</tbody>
      </table>
    </div>}
  </section>;
}

/**
 * "Sửa hàng loạt", step two: what the fix would do to each cell and each set, with the test of the new text. A preview at work shows how far it is; rows and whole
 * sets can be taken out; the figures above the button say how much the apply writes. The apply itself asks again.
 */
export default function BulkFixPreviewScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const { token = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const page = Math.max(0, Number(params.get('page') ?? 0) || 0);
  const navigate = useNavigate();
  const client = useQueryClient();
  const [asking, setAsking] = useState(false);
  const [said, setSaid] = useState<string | null>(null);
  const key = ['bulk-fix', 'preview', token, page];
  const view = useQuery({
    queryKey: key,
    queryFn: ({ signal }) => get<BulkFixPreview>('/bulk-fix/preview/' + token + '?page=' + page, signal),
    refetchOnWindowFocus: false,
    retry: false,
    refetchInterval: query => query.state.data?.state === 'RUNNING' ? 1000 : false,
    placeholderData: previous => previous,
  });
  const refresh = () => client.invalidateQueries({ queryKey: ['bulk-fix', 'preview', token] });
  const select = useMutation({
    mutationFn: (body: { shown?: string[]; keep?: string[]; set?: string; include?: boolean }) => post<unknown>('/bulk-fix/preview/' + token + '/select', body, csrf),
    onSuccess: refresh,
  });
  const cancel = useMutation({
    mutationFn: () => post<unknown>('/bulk-fix/preview/' + token + '/cancel', {}, csrf),
    onSuccess: () => navigate('/listings', { state: { notice: t('app.bulkfix.cancelled') } }),
  });
  const apply = useMutation({
    mutationFn: () => post<BulkFixApplied>('/bulk-fix/preview/' + token + '/apply', {}, csrf),
    onSuccess: done => {
      setAsking(false);
      if (done.outcome === 'DONE' && done.run) navigate('/listings/bulk-fix/runs/' + done.run, { state: { notice: done.notice } });
      else setSaid(done.notice ?? t('app.bulkfix.failed'));
    },
    onError: () => { setAsking(false); setSaid(t('app.bulkfix.failed')); },
  });

  const title = <h1>{t('app.bulkfix.title')}</h1>;
  const back = <Link to="/listings">{t('app.bulkfix.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files">{title}<section className="state"><p>{t('app.bulkfix.missing')}</p>{back}</section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const data = view.data;
  if (!data) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;
  if (data.state === 'GONE') return <div className="files">{title}<section className="state"><h2>{t('app.bulkfix.gone.title')}</h2><p>{t('app.bulkfix.gone')}</p>{back}</section></div>;
  if (data.state === 'RUNNING' && data.progress) {
    return <div className="files" aria-busy="true">{title}
      <section className="files-card" role="status" aria-live="polite"><p>{data.progress.text}</p>
        <progress value={data.progress.done} max={data.progress.total} aria-label={t('app.bulkfix.progress')} /></section>
      <div className="files-actions"><button type="button" className={button} disabled={cancel.isPending} onClick={() => cancel.mutate()}>{t('app.bulkfix.cancel')}</button></div>
    </div>;
  }
  if (data.state === 'FAILED') return <div className="files">{title}<p role="alert" className="files-error">{data.failed}</p>{back}</div>;
  if (data.applied) {
    return <div className="files">{title}<section className="state"><p>{t('app.bulkfix.applied')}</p>
      <Link className={button} to={'/listings/bulk-fix/runs/' + data.applied}>{t('app.bulkfix.openrun')}</Link></section></div>;
  }
  const toPage = (next: number) => setParams(next > 0 ? { page: String(next) } : {});

  return <div className="files listing" aria-busy={view.isFetching || select.isPending}>
    {back}
    <header className="listing-head"><h1>{t('app.bulkfix.title')}</h1><p className="files-note">{data.operationText}</p></header>
    {said && <p role="alert" className="files-error">{said}</p>}
    <p className="files-note">{data.shownText}</p>
    {data.sets.map(set => <section key={set.unit} className="files-card listing-grid" aria-label={set.family}>
      <header className="listing-tools">
        <h2><span className="listing-sku">{set.family}</span> <span className="files-note">{set.account + ' · ' + set.status}</span></h2>
        {set.selectable && <button type="button" className={button} disabled={select.isPending} onClick={() => select.mutate({ set: set.unit, include: !set.chosen })}>
          {set.chosen ? t('app.bulkfix.set.exclude') : t('app.bulkfix.set.include')}</button>}
      </header>
      <div className="files-scroll" tabIndex={0} role="region" aria-label={fill(t('app.bulkfix.rows'), set.family)}>
        <table>
          <thead><tr><th scope="col">{t('app.bulkfix.col.keep')}</th><th scope="col">{t('app.bulkfix.col.sku')}</th><th scope="col">{t('app.bulkfix.col.changes')}</th><th scope="col">{t('app.bulkfix.col.check')}</th></tr></thead>
          <tbody>{set.rows.map(row => <tr key={row.id}>
            <td>{row.selectable && <input type="checkbox" checked={row.chosen} disabled={select.isPending} aria-label={fill(t('app.bulkfix.row.keep'), row.sku)}
              onChange={event => select.mutate({ shown: [row.id], keep: event.target.checked ? [row.id] : [] })} />}</td>
            <th scope="row"><Link to={local(row.href)}><span className="listing-sku">{row.sku}</span></Link>{row.parent && <span className="files-note"> {t('app.bulkfix.parent')}</span>}</th>
            <td>{row.cells.map(cell => <p key={cell.header}><strong>{cell.header}</strong>:{' '}
              <span className="sr-only">{t('app.bulkfix.before')}</span><del>{cell.before || t('app.bulkfix.empty')}</del>{' '}
              <span className="sr-only">{t('app.bulkfix.after')}</span><ins>{cell.after || t('app.bulkfix.empty')}</ins></p>)}</td>
            <td>
              <span className="listing-chip" data-severity={row.severity}>{row.result}</span>
              {row.reason && <p className="files-note">{row.reason}</p>}
              {row.fresh.length > 0 && <><p><strong>{t('app.bulkfix.row.new')}</strong></p>
                <ul>{row.fresh.map(line => <li key={line.level + line.message}><span className="listing-chip" data-severity={line.severity}>{line.level}</span> {line.message}</li>)}</ul></>}
            </td>
          </tr>)}</tbody>
        </table>
      </div>
    </section>)}
    {data.pages > 1 && <nav className="files-actions" aria-label={t('app.bulkfix.pages')}>
      <button type="button" className={button} disabled={page === 0} onClick={() => toPage(page - 1)}>{t('app.bulkfix.prev')}</button>
      <span className="files-note">{fill(t('app.bulkfix.page'), data.page + 1, data.pages)}</span>
      <button type="button" className={button} disabled={page + 1 >= data.pages} onClick={() => toPage(page + 1)}>{t('app.bulkfix.next')}</button>
    </nav>}
    {data.impact && <Impact impact={data.impact} t={t} />}
    {data.apply && <div className="files-actions">
      <button type="button" className={button} data-primary="true" disabled={data.apply.rows === 0 || apply.isPending} onClick={() => setAsking(true)}>{data.apply.label}</button>
      <Link className={button} to="/listings">{t('app.bulkfix.back')}</Link>
    </div>}
    {asking && data.apply && <ConfirmDialog title={data.apply.label} detail={data.apply.confirm} confirm={data.apply.label} cancel={t('app.bulkfix.close')}
      onConfirm={() => apply.mutate()} onCancel={() => setAsking(false)} />}
  </div>;
}
