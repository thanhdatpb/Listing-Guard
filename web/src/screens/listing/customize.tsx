import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { ListingCustomize, ListingCustomizeAnswer, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, get, post } from '../shared';
import '../files.css';
import './listing.css';

/**
 * "Tùy biến" of a set: what each member has in its Customize row, and "copy the row of this member to the whole set or to the members that were chosen". The
 * server says how many rows a copy writes and how many it replaces before anything is written; the person confirms it.
 */
export default function CustomizeScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const client = useQueryClient();
  const view = useQuery({
    queryKey: ['listing', 'customize', id],
    queryFn: ({ signal }) => get<ListingCustomize>('/listings/' + encodeURIComponent(id) + '/customize', signal),
    refetchOnWindowFocus: false,
    retry: false,
  });
  const [source, setSource] = useState('');
  const [to, setTo] = useState<'chosen' | 'all'>('chosen');
  const [targets, setTargets] = useState<string[]>([]);
  const [asked, setAsked] = useState<ListingCustomizeAnswer | null>(null);
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const copy = useMutation({
    mutationFn: (apply: boolean) => post<ListingCustomizeAnswer>('/listings/' + encodeURIComponent(id) + '/customize', { source, to, targets, apply }, csrf),
    onSuccess: async answer => {
      if (answer.outcome === 'CONFIRM') {
        setAsked(answer);
        setSaid(null);
        return;
      }
      setAsked(null);
      setSaid({ text: answer.notice, error: answer.outcome !== 'DONE' });
      if (answer.outcome === 'DONE') {
        await client.invalidateQueries({ queryKey: ['listing', 'customize', id] });
        void client.invalidateQueries({ queryKey: ['listing', id] });
      }
    },
    onError: () => setSaid({ text: t('app.listing.edit.failed'), error: true }),
  });

  const back = <Link to={'/listings/' + id}>{t('app.customize.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.customize.title')}</h1><section className="state"><p>{t('app.listing.missing')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.listing.back')}</Link></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const page = view.data;
  if (!page) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const toggle = (row: string) => setTargets(current => current.includes(row) ? current.filter(item => item !== row) : [...current, row]);
  const change = (action: () => void) => () => {
    setAsked(null);
    action();
  };
  const ready = page.canApply && source !== '' && (to === 'all' || targets.length > 0);

  return <div className="files listing" aria-busy={view.isFetching}>
    {back}
    <header className="listing-head">
      <h1>{t('app.customize.title')}</h1>
      <p className="files-note">{page.sku}</p>
    </header>

    {!page.hasTemplate ? <section className="files-card"><h2>{t('app.customize.empty.title')}</h2><p>{t('app.customize.empty.text')}</p></section> : <>
      <p>{fill(t('app.customize.intro'), page.customized, page.rows.length)}</p>
      {!page.canApply && <p className="files-note">{t('app.customize.readonly')}</p>}
      {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}
      <div className="files-card listing-grid">
        <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.customize.caption')}>
          <table>
            <thead><tr>
              {page.canApply && <th scope="col">{t('app.customize.col.source')}</th>}
              <th scope="col">{t('app.listing.col.row')}</th>
              <th scope="col">{t('app.customize.col.state')}</th>
              <th scope="col">{t('app.customize.col.cells')}</th>
              {page.canApply && <th scope="col">{t('app.customize.col.target')}</th>}
            </tr></thead>
            <tbody>{page.rows.map(row => <tr key={row.id}>
              {page.canApply && <td>{row.has && <input type="radio" name="source" checked={source === row.id} aria-label={fill(t('app.customize.source.aria'), row.sku)}
                onChange={change(() => setSource(row.id))} />}</td>}
              <th scope="row"><span className="listing-sku">{row.sku}</span>{row.parent && <> <span className="listing-chip">{t('app.listing.row.parent')}</span></>}</th>
              <td>{row.has ? t('app.customize.has') : t('app.customize.hasnot')}</td>
              <td>{row.cells.map(cell => <div key={cell.header}><b>{cell.header}:</b> {cell.value}</div>)}</td>
              {page.canApply && <td>{!row.parent && row.id !== source && <input type="checkbox" checked={to === 'all' || targets.includes(row.id)} disabled={to === 'all'}
                aria-label={fill(t('app.customize.target.aria'), row.sku)} onChange={change(() => toggle(row.id))} />}</td>}
            </tr>)}</tbody>
          </table>
        </div>
      </div>

      {page.canApply && <div className="listing-tools" role="group" aria-label={t('app.customize.apply')}>
        <label className="listing-check"><input type="radio" name="to" checked={to === 'chosen'} onChange={change(() => setTo('chosen'))} /> {t('app.customize.to.chosen')}</label>
        <label className="listing-check"><input type="radio" name="to" checked={to === 'all'} onChange={change(() => setTo('all'))} /> {t('app.customize.to.all')}</label>
        <button type="button" className={button} data-primary="true" disabled={!ready || copy.isPending} onClick={() => copy.mutate(false)}>{t('app.customize.copy')}</button>
      </div>}

      {asked && <section className="files-card listing-preview" role="alert" aria-label={t('app.customize.confirm.label')}>
        <h2>{fill(t('app.customize.confirm.title'), asked.sku, asked.targets)}</h2>
        <p>{fill(t('app.customize.confirm.text'), asked.replaced)}</p>
        <div className="files-actions">
          <button type="button" className={button} data-primary="true" disabled={copy.isPending} onClick={() => copy.mutate(true)}>
            {fill(t('app.customize.confirm.apply'), asked.targets)}</button>
          <button type="button" className={button} onClick={() => setAsked(null)}>{t('app.customize.confirm.cancel')}</button>
        </div>
      </section>}
      <p className="files-note">{t('app.customize.export.hint')}</p>
    </>}
  </div>;
}
