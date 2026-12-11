import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ExportMarked, ExportPosted, ExportPostedRow, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, post } from '../shared';
import type { Envelope } from '../shared';
import { ExportTabs } from './parts';
import '../files.css';

/** A person says which listings are on the marketplace: exported ones of Amazon, hand-posted ones of Etsy. */
export default function Posted({ t, csrf }: { t: Translate; csrf: string }) {
  const [params, setParams] = useSearchParams();
  const client = useQueryClient();
  const account = params.get('account') ?? '';
  const page = params.get('page') ?? '';
  const view = useQuery({
    queryKey: ['export', 'posted', account, page],
    queryFn: ({ signal }) => request<Envelope<ExportPosted>>('/export/posted?' + new URLSearchParams(
      Object.entries({ account, page }).filter(([, value]) => value)), { signal }).then(body => body.data),
    placeholderData: previous => previous,
    retry: false,
  });
  const [said, setSaid] = useState<{ done: boolean; text: string } | null>(null);
  const mark = useMutation({
    mutationFn: (row: ExportPostedRow) => post<ExportMarked>('/export/posted', { listing: row.id, action: row.action }, csrf)
      .then(result => ({ done: result.done, text: fill(t('app.export.posted.of'), row.sku, result.message) })),
    onSuccess: result => {
      setSaid(result);
      void client.invalidateQueries({ queryKey: ['export', 'posted'] });
      void client.invalidateQueries({ queryKey: ['nav'] });
    },
    onError: error => setSaid({ done: false, text: error instanceof ApiError && error.detail ? error.detail : t('app.web.failed') }),
  });
  const change = (part: Record<string, string>) => {
    const next = new URLSearchParams(params);
    if (!('page' in part)) next.delete('page');
    Object.entries(part).forEach(([name, value]) => (value ? next.set(name, value) : next.delete(name)));
    setSaid(null);
    setParams(next);
  };

  const data = view.data;
  const title = <><ExportTabs current="/export/posted" sets={data?.sets ?? false} t={t} /><h1>{t('app.export.tab.posted')}</h1></>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files">{title}<section className="state"><p>{t('app.export.forbidden')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.export.listings.open')}</Link></section></div>;
  }
  if (view.error && !data) {
    return <div className="files">{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  if (!data) return <div className="files">{title}<Skeleton label={t('app.web.loading')} /></div>;

  return <div className="files" aria-busy={view.isFetching || mark.isPending}>
    {title}
    <p className="files-note">{t('app.export.posted.intro')}</p>
    <div className="files-card"><div className="files-fields">
      <label className="files-field">{t('app.export.account')}
        <select value={account} onChange={event => change({ account: event.target.value })}>
          <option value="">{t('app.export.account.choose')}</option>
          {data.accounts.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
    </div></div>
    {said && <p className={said.done ? 'files-note' : 'files-error'} role={said.done ? 'status' : 'alert'}>{said.text}</p>}
    {!data.account ? <p className="files-note">{t('app.export.posted.choose')}</p>
      : data.rows.length === 0 ? <section className="files-card"><h2>{t('app.export.posted.empty')}</h2></section>
        : <section className="files-card">
          <table className="files-cards" aria-label={t('app.export.tab.posted')}>
            <thead><tr><th scope="col">{t('app.export.listing')}</th><th scope="col">{t('app.export.status')}</th><th scope="col">{t('app.export.posted.updated')}</th><th scope="col">{t('app.listings.col.action')}</th></tr></thead>
            <tbody>{data.rows.map(row => <tr key={row.id}>
              <th scope="row"><a href={'/console/workspace/listings/' + row.id}>{row.sku}</a><span className="block font-normal">{row.title}</span></th>
              <td data-label={t('app.export.status')}>{row.status}</td>
              <td data-label={t('app.export.posted.updated')}>{row.updated}</td>
              <td data-label={t('app.listings.col.action')}>{row.action && <button type="button" className={button} disabled={mark.isPending}
                aria-label={(row.action === 'POSTED' ? t('app.export.posted.posted') : t('app.export.posted.live')) + ' ' + row.sku}
                onClick={() => mark.mutate(row)}>{row.action === 'POSTED' ? t('app.export.posted.posted') : t('app.export.posted.live')}</button>}</td>
            </tr>)}</tbody>
          </table>
          {data.pages > 1 && <div className="files-actions">
            {data.page > 1 && <button type="button" className={button} onClick={() => change({ page: String(data.page - 1) })}>{t('app.listings.page.previous')}</button>}
            <span>{fill(t('app.export.page.of'), data.page, data.pages)}</span>
            {data.page < data.pages && <button type="button" className={button} onClick={() => change({ page: String(data.page + 1) })}>{t('app.listings.page.next')}</button>}
          </div>}
        </section>}
  </div>;
}
