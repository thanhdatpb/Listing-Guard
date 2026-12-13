import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { BulkFixRun, BulkFixRuns, ListingAnswer, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, get, post } from '../shared';
import { local } from './preview';
import '../files.css';
import '../listing/listing.css';

/** The newest bulk fixes of the projects a person sees: where a run is found again, to undo it while its time lasts. */
export function Runs({ t }: { t: Translate }) {
  const [params] = useSearchParams();
  const project = params.get('project');
  const view = useQuery({
    queryKey: ['bulk-fix', 'runs', project],
    queryFn: ({ signal }) => get<BulkFixRuns>('/bulk-fix/runs' + (project ? '?project=' + encodeURIComponent(project) : ''), signal),
    refetchOnWindowFocus: false,
    retry: false,
  });
  const back = <Link to="/listings">{t('app.bulkfix.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.bulkfix.runs.title')}</h1><section className="state"><p>{t('app.bulkfix.missing')}</p>{back}</section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  if (!view.data) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;
  return <div className="files listing">
    {back}
    <header className="listing-head"><h1>{t('app.bulkfix.runs.title')}</h1></header>
    {view.data.lines.length === 0
      ? <section className="state"><h2>{t('app.bulkfix.runs.empty')}</h2><p>{t('app.bulkfix.runs.empty.detail')}</p></section>
      : <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.bulkfix.runs.title')}>
        <table>
          <thead><tr>
            <th scope="col">{t('app.bulkfix.runs.at')}</th><th scope="col">{t('app.bulkfix.runs.who')}</th><th scope="col">{t('app.bulkfix.runs.project')}</th>
            <th scope="col">{t('app.bulkfix.runs.operation')}</th><th scope="col">{t('app.bulkfix.runs.rows')}</th><th scope="col">{t('app.bulkfix.runs.sets')}</th>
            <th scope="col">{t('app.bulkfix.runs.status')}</th>
          </tr></thead>
          <tbody>{view.data.lines.map(line => <tr key={line.id}>
            <th scope="row"><Link to={'/listings/bulk-fix/runs/' + line.id}>{line.at}</Link></th>
            <td>{line.who}</td><td>{line.project}</td><td>{line.operation}</td><td>{line.rows}</td><td>{line.sets}</td><td>{line.status}</td>
          </tr>)}</tbody>
        </table>
      </div>}
  </div>;
}

/** "Sửa hàng loạt", step three: what the run did row by row, the export of what changed where its sets may go, and the undo of the whole run while its time lasts. */
export function Run({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const page = Math.max(0, Number(params.get('page') ?? 0) || 0);
  const location = useLocation();
  const client = useQueryClient();
  const [asking, setAsking] = useState(false);
  const [said, setSaid] = useState<string | null>((location.state as { notice?: string } | null)?.notice ?? null);
  const view = useQuery({
    queryKey: ['bulk-fix', 'run', id, page],
    queryFn: ({ signal }) => get<BulkFixRun>('/bulk-fix/runs/' + id + '?page=' + page, signal),
    refetchOnWindowFocus: false,
    retry: false,
    placeholderData: previous => previous,
  });
  const undo = useMutation({
    mutationFn: () => post<ListingAnswer>('/bulk-fix/runs/' + id + '/undo', {}, csrf),
    onSuccess: answer => {
      setAsking(false);
      setSaid(answer.notice ?? null);
      void client.invalidateQueries({ queryKey: ['bulk-fix'] });
    },
    onError: () => { setAsking(false); setSaid(t('app.bulkfix.failed')); },
  });
  const back = <Link to="/listings/bulk-fix/runs">{t('app.bulkfix.runs.title')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.bulkfix.run.title')}</h1><section className="state"><p>{t('app.bulkfix.missing')}</p>{back}</section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const run = view.data;
  if (!run) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;
  const toPage = (next: number) => setParams(next > 0 ? { page: String(next) } : {});

  return <div className="files listing" aria-busy={view.isFetching || undo.isPending}>
    {back}
    <header className="listing-head"><h1>{t('app.bulkfix.run.title')}</h1><p className="files-note">{run.operationText + ' · ' + run.projectName}</p></header>
    {said && <p role="status" className="files-note">{said}</p>}
    <p>{fill(t('app.bulkfix.run.by'), run.who, run.at)} <span className="listing-chip">{run.status}</span></p>
    {run.undone && <p className="files-note">{run.undone}</p>}
    <section className="files-card">
      <h2>{fill(t('app.bulkfix.run.result'), run.rows, run.sets)}</h2>
      <dl className="listing-tools">
        <div className="listing-tool"><dt>{t('app.bulkfix.run.clean')}</dt><dd>{run.clean}</dd></div>
        {run.incomplete > 0 && <div className="listing-tool"><dt>{t('app.bulkfix.run.incomplete')}</dt><dd>{run.incomplete}</dd></div>}
        <div className="listing-tool"><dt>{t('app.bulkfix.run.findings')}</dt><dd>{run.withFindings}</dd></div>
        <div className="listing-tool"><dt>{t('app.bulkfix.run.skipped')}</dt><dd>{run.skipped}</dd></div>
      </dl>
      {run.skippedReasons.length > 0 && <ul>{run.skippedReasons.map(reason => <li key={reason.reason}>{reason.reason + ': ' + reason.count}</li>)}</ul>}
      {run.exports.length > 0 && <div className="files-actions">{run.exports.map(link => <a key={link.href} className={button} href={link.href}>{link.label}</a>)}</div>}
      {run.exportNotes.length > 0 && <ul>{run.exportNotes.map(note => <li key={note} className="files-note">{note}</li>)}</ul>}
      {run.auditPending && <button type="button" className={button} onClick={() => { void view.refetch(); }}>{t('app.bulkfix.run.reload')}</button>}
      {run.undoable && <div className="files-actions">
        <button type="button" className={button} disabled={undo.isPending} onClick={() => setAsking(true)}>{t('app.bulkfix.run.undo')}</button>
        <span className="files-note">{fill(t('app.bulkfix.run.until'), run.undoUntil)}</span>
      </div>}
    </section>
    <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.bulkfix.run.title')}>
      <table>
        <thead><tr><th scope="col">{t('app.bulkfix.col.sku')}</th><th scope="col">{t('app.bulkfix.run.account')}</th><th scope="col">{t('app.bulkfix.run.outcome')}</th>
          <th scope="col">{t('app.bulkfix.col.check')}</th><th scope="col">{t('app.bulkfix.run.undone')}</th></tr></thead>
        <tbody>{run.lines.map(line => <tr key={line.sku + line.account}>
          <th scope="row">{line.href ? <Link to={local(line.href)}><span className="listing-sku">{line.sku}</span></Link> : <span className="listing-sku">{line.sku}</span>}</th>
          <td>{line.account}</td><td>{line.outcome}</td>
          <td><span className="listing-chip" data-severity={line.severity}>{line.detail}</span></td>
          <td>{line.undo ?? '—'}</td>
        </tr>)}</tbody>
      </table>
    </div>
    {run.pages > 1 && <nav className="files-actions" aria-label={t('app.bulkfix.pages')}>
      <button type="button" className={button} disabled={page === 0} onClick={() => toPage(page - 1)}>{t('app.bulkfix.prev')}</button>
      <span className="files-note">{run.shownText + ' · ' + fill(t('app.bulkfix.page'), run.page + 1, run.pages)}</span>
      <button type="button" className={button} disabled={page + 1 >= run.pages} onClick={() => toPage(page + 1)}>{t('app.bulkfix.next')}</button>
    </nav>}
    {asking && <ConfirmDialog title={t('app.bulkfix.run.undo')} detail={run.undoConfirm} confirm={fill(t('app.bulkfix.run.undo.confirm'), run.rows)} cancel={t('app.bulkfix.close')}
      onConfirm={() => undo.mutate()} onCancel={() => setAsking(false)} />}
  </div>;
}
