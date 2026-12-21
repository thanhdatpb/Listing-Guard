import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ReviewLine, ReviewOption, ReviewQueue, ReviewSaid, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, post } from '../shared';
import type { Envelope } from '../shared';
import { refusal } from './parts';
import '../files.css';
import './review.css';

/** The sets that wait for this person's decision, the oldest first. A clean set (nothing found, nothing written) can be approved with others at once. */
export default function Queue({ t, csrf, investigationOnly = false }: { t: Translate; csrf: string; investigationOnly?: boolean }) {
  const [params, setParams] = useSearchParams();
  const location = useLocation();
  const client = useQueryClient();
  const query = new URLSearchParams(['project', 'account', 'brand', 'seller', 'page']
    .flatMap(name => params.get(name) ? [[name, params.get(name) as string]] : []));
  const view = useQuery({
    queryKey: ['review', 'queue', query.toString()],
    queryFn: ({ signal }) => request<Envelope<ReviewQueue>>('/review' + (query.size ? '?' + query : ''), { signal }).then(body => body.data),
    placeholderData: previous => previous,
    retry: false,
  });
  // a decision on the last set leads back here with what it did
  const arrived = (location.state as { said?: string } | null)?.said;
  const [said, setSaid] = useState<{ message?: string; problem?: string } | null>(arrived ? { message: arrived } : null);
  const [picked, setPicked] = useState<ReviewLine[]>([]);
  const [asking, setAsking] = useState(false);
  const approve = useMutation({
    mutationFn: (lines: ReviewLine[]) => post<ReviewSaid>('/review/approve',
      { items: lines.map(line => ({ root: line.root, round: line.round, fingerprint: line.fingerprint })) }, csrf),
    onSuccess: result => {
      setSaid(result);
      setPicked([]);
      void client.invalidateQueries({ queryKey: ['review'] });
      void client.invalidateQueries({ queryKey: ['nav'] });
    },
    onError: error => setSaid({ problem: refusal(error, t) }),
  });
  const change = (part: Record<string, string>) => {
    const next = new URLSearchParams(params);
    if (!('page' in part)) next.delete('page');
    Object.entries(part).forEach(([name, value]) => (value ? next.set(name, value) : next.delete(name)));
    setPicked([]);
    setSaid(null);
    setParams(next);
  };

  const title = <h1>{t('app.review.title')}</h1>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="page">{title}<section className="state"><p>{t('app.review.none')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.review.listings')}</Link></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="page">{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const data = view.data;
  if (!data) return <div className="page">{title}<Skeleton label={t('app.web.loading')} /></div>;

  const filtered = !!(data.account || data.brand || data.seller);
  const picker = (name: 'account' | 'brand' | 'seller', label: string, any: string, options: ReviewOption[]) =>
    <label className="min-w-0"><span className="sr-only">{label}</span>
      <select className={field + ' w-full'} value={data[name]} onChange={event => change({ [name]: event.target.value })}>
        <option value="">{any}</option>
        {options.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
      </select>
    </label>;
  const has = (line: ReviewLine) => picked.some(chosen => chosen.root === line.root);
  const found = (line: ReviewLine) => [
    line.errors > 0 && <span key="errors" className="review-urgent">{fill(t('app.review.row.errors'), line.errors)}</span>,
    line.warnings > 0 && <span key="warnings" className="review-check">{fill(t('app.review.row.warnings'), line.warnings)}</span>,
    line.comments > 0 && <span key="comments">{fill(t('app.review.col.comments'), line.comments)}</span>,
  ].filter(part => !!part);

  return <div className="page review-queue" aria-busy={view.isFetching || approve.isPending}>
    <header className="page-head"><div>{title}<p>{t('app.review.intro')}</p></div></header>
    {said?.message && <p className="files-note" role="status">{said.message}</p>}
    {said?.problem && <p className="files-warn" role="alert">{said.problem}</p>}
    <section className="panel">
      <div className="review-filters">
        {picker('account', t('app.review.filter.account'), t('app.review.filter.account.any'), data.accounts)}
        {picker('brand', t('app.review.filter.brand'), t('app.review.filter.brand.any'), data.brands)}
        {picker('seller', t('app.review.filter.seller'), t('app.review.filter.seller.any'), data.sellers)}
      </div>
      {data.rows.length === 0
        ? <div className="panel-pad">
          <h2>{filtered ? t('app.review.empty.filtered') : t('app.review.empty')}</h2>
          <p className="files-note">{filtered ? t('app.review.empty.filtered.detail') : t('app.review.empty.detail')}</p>
          <p><Link className="primary" data-primary="true" to="/listings">{t('app.review.listings')}</Link></p>
        </div>
        : <>
          {!investigationOnly && picked.length > 0 && <div className="table-bulk flex flex-wrap items-center gap-2 bg-brand-subtle" role="toolbar"
            aria-label={t('app.review.bulk')} tabIndex={-1} data-actionbar>
            <button type="button" className="primary" data-primary="true" disabled={approve.isPending} onClick={() => setAsking(true)}>
              {fill(t('app.review.bulk.approve'), picked.length)}
            </button>
          </div>}
          <ul className="review-list" aria-label={t('app.review.title')}>
            {data.rows.map(line => <li key={line.root}>
              {!investigationOnly && <label className="files-check">
                <input type="checkbox" aria-label={fill(t('app.review.col.select'), line.sku)} disabled={!!line.why} checked={has(line)}
                  onChange={() => setPicked(current => has(line) ? current.filter(chosen => chosen.root !== line.root) : [...current, line])} />
              </label>}
              <span className="pill pill-brand">{t('app.ui.inreview')}</span>
              <div className="review-list-text">
                <p className="review-list-title" title={line.sentAt}>{[line.sku, line.title, fill(t('app.review.queue.sent'), line.sentBy || '—', line.age)].filter(Boolean).join(' · ')}</p>
                <p className="files-note">{[fill(t('app.review.queue.children'), line.children), fill(t('app.review.col.split'), line.fresh, line.changed),
                  line.account, line.brand, line.marketplace].filter(Boolean).join(' · ')}</p>
                {found(line).length > 0 && <p className="files-note review-found">{found(line)}</p>}
                {line.why && <p className="files-note">{line.why}</p>}
              </div>
              <Link className={button + ' review-list-open'} to={'/review/' + line.root}
                aria-label={t('app.review.queue.open') + ': ' + line.sku}>{t('app.review.queue.open')}</Link>
            </li>)}
          </ul>
          <div className="table-foot">
            {!investigationOnly && <span>{t('app.review.bulk.hint')}</span>}
            {data.pages > 1 && <div className="flex items-center gap-3">
              {data.page > 1 && <button type="button" className={button} onClick={() => change({ page: String(data.page - 1) })}>{t('app.listings.page.previous')}</button>}
              <span>{fill(t('app.export.page.of'), data.page, data.pages)}</span>
              {data.page < data.pages && <button type="button" className={button} onClick={() => change({ page: String(data.page + 1) })}>{t('app.listings.page.next')}</button>}
            </div>}
          </div>
        </>}
    </section>
    {!investigationOnly && asking && <ConfirmDialog title={t('app.review.bulk.title')} detail={fill(t('app.review.bulk.detail'), picked.length)}
      confirm={fill(t('app.review.bulk.approve'), picked.length)} cancel={t('app.review.cancel')} onCancel={() => setAsking(false)}
      onConfirm={() => { setAsking(false); approve.mutate(picked); }} />}
  </div>;
}
