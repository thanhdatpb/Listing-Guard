import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { ListingAnswer, ListingHistory, ListingHistoryChange, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, get, post } from '../shared';
import '../files.css';
import './listing.css';

/**
 * "Lịch sử" of a listing or of a set. A listing that stands alone keeps its versions: two of them are compared column by column and one is put back as a new
 * version, never over the current one. A set keeps its saves: one is opened to read what it wrote to each child. Every word of a version or of a save comes
 * from the server; the cells are the person's own.
 */
export default function HistoryScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const from = params.get('from');
  const to = params.get('to');
  const save = params.get('save');
  const navigate = useNavigate();
  const client = useQueryClient();
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const view = useQuery({
    queryKey: ['listing', 'history', id, from, to, save],
    queryFn: ({ signal }) => {
      const query = new URLSearchParams();
      if (from) query.set('from', from);
      if (to) query.set('to', to);
      if (save) query.set('save', save);
      const text = query.toString();
      return get<ListingHistory>('/listings/' + encodeURIComponent(id) + '/history' + (text ? '?' + text : ''), signal);
    },
    refetchOnWindowFocus: false,
    retry: false,
  });
  const restore = useMutation({
    mutationFn: (body: { version: number; expected: number }) => post<ListingAnswer>('/listings/' + encodeURIComponent(id) + '/restore', body, csrf),
    onSuccess: async answer => {
      if (answer.outcome === 'DONE') {
        await client.invalidateQueries({ queryKey: ['listing'] });
        navigate('/listings/' + id, { state: { notice: answer.notice } });
        return;
      }
      setSaid({ text: answer.notice, error: true });
      // somebody saved meanwhile: what the person sees is the history as it is now
      if (answer.outcome === 'CONFLICT') void client.invalidateQueries({ queryKey: ['listing', 'history', id] });
    },
    onError: () => setSaid({ text: t('app.listing.edit.failed'), error: true }),
  });

  const back = <Link to={'/listings/' + id}>{t('app.history.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.history.title')}</h1><section className="state"><p>{t('app.listing.missing')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.listing.back')}</Link></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const page = view.data;
  if (!page) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const changes = (rows: ListingHistoryChange[]) => <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.history.col.field')}>
    <table>
      <thead><tr>
        <th scope="col">{t('app.history.col.field')}</th><th scope="col">{t('app.history.col.meaning')}</th>
        <th scope="col">{t('app.history.col.before')}</th><th scope="col">{t('app.history.col.after')}</th>
      </tr></thead>
      <tbody>{rows.map(row => <tr key={row.header}>
        <th scope="row"><code>{row.header}</code></th>
        <td>{row.target}</td>
        <td>{row.before ?? <span className="files-note">{t('app.history.empty.value')}</span>}</td>
        <td>{row.after ?? <span className="files-note">{t('app.history.empty.value')}</span>}</td>
      </tr>)}</tbody>
    </table>
  </div>;

  const compare = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    setParams({ from: String(data.get('from')), to: String(data.get('to')) });
  };

  const heading = <header className="listing-head">
    <h1>{fill(t('app.history.heading'), page.sku)}</h1>
    <p className="files-note">{fill(t(page.kind === 'SINGLE' ? 'app.history.sub' : 'app.history.sub.set'), page.keep)}</p>
  </header>;

  if (page.kind === 'SINGLE') {
    return <div className="files listing" aria-busy={view.isFetching}>
      {back}
      {heading}
      {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}
      {page.versions.length === 0 ? <section className="files-card"><h2>{t('app.history.empty.title')}</h2><p>{t('app.history.empty.text')}</p></section> : <>
        <form className="listing-tools" onSubmit={compare} aria-label={t('app.history.compare')}>
          <label>{t('app.history.from')} <select className={field} name="from" defaultValue={page.from}>
            {page.versions.map(version => <option key={version.version} value={version.version}>{version.version}</option>)}</select></label>
          <label>{t('app.history.to')} <select className={field} name="to" defaultValue={page.to}>
            {page.versions.map(version => <option key={version.version} value={version.version}>{version.version}</option>)}</select></label>
          <button type="submit" className={button}>{t('app.history.compare')}</button>
        </form>
        {page.unknown && <p role="alert" className="files-error">{t('app.history.unknown')}</p>}
        {page.compare && <section className="files-card listing-grid" aria-label={fill(t('app.history.changes'), page.from, page.to)}>
          <h2>{fill(t('app.history.changes'), page.from, page.to)}</h2>
          {page.changes.length === 0 ? <p className="files-note">{t('app.history.nochange')}</p> : changes(page.changes)}
        </section>}
        <section className="files-card listing-grid">
          <h2>{t('app.history.versions')}</h2>
          {page.canRestore && <p className="files-note">{t('app.history.restore.hint')}</p>}
          <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.history.versions')}>
            <table>
              <thead><tr>
                <th scope="col">{t('app.history.col.version')}</th><th scope="col">{t('app.history.col.kind')}</th><th scope="col">{t('app.history.col.status')}</th>
                <th scope="col">{t('app.history.col.by')}</th><th scope="col">{t('app.history.col.when')}</th>
                <th scope="col"><span className="sr-only">{t('app.history.col.action')}</span></th>
              </tr></thead>
              <tbody>{page.versions.map(version => <tr key={version.version}>
                <th scope="row">{version.version}{version.current && <> <span className="listing-chip">{t('app.history.current')}</span></>}</th>
                <td>{version.kind}{version.run && <> <Link className="listing-chip" to={'/listings/bulk-fix/runs/' + version.run}>{t('app.history.bulkrun')}</Link></>}</td><td>{version.status}</td><td>{version.by}</td><td>{version.when}</td>
                <td>{version.restorable && <button type="button" className={button} disabled={restore.isPending}
                  aria-label={fill(t('app.history.restore.aria'), version.version)}
                  onClick={() => restore.mutate({ version: version.version, expected: page.current })}>{t('app.history.restore')}</button>}</td>
              </tr>)}</tbody>
            </table>
          </div>
        </section>
      </>}
    </div>;
  }

  const open = page.saves.find(row => row.id === page.open);
  return <div className="files listing" aria-busy={view.isFetching}>
    {back}
    {heading}
    {page.saves.length === 0 ? <section className="files-card"><h2>{t('app.history.set.empty.title')}</h2><p>{t('app.history.set.empty.text')}</p></section> : <>
      <section className="files-card listing-grid">
        <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.history.saves')}>
          <table>
            <caption className="sr-only">{t('app.history.saves')}</caption>
            <thead><tr>
              <th scope="col">{t('app.history.col.when')}</th><th scope="col">{t('app.history.col.kind')}</th><th scope="col">{t('app.history.col.status')}</th>
              <th scope="col">{t('app.history.col.by')}</th><th scope="col">{t('app.history.col.written')}</th>
              <th scope="col"><span className="sr-only">{t('app.history.col.action')}</span></th>
            </tr></thead>
            <tbody>{page.saves.map(row => <tr key={row.id} aria-current={row.id === page.open ? 'true' : undefined}>
              <th scope="row">{row.when}</th><td>{row.kind}</td><td>{row.detail}</td><td>{row.by}</td>
              <td>{fill(t('app.history.counts'), row.changed, row.unchanged)}</td>
              <td>{row.id !== page.open && <button type="button" className={button} onClick={() => setParams({ save: row.id })}>{t('app.history.open')}</button>}</td>
            </tr>)}</tbody>
          </table>
        </div>
      </section>
      {open && <section className="files-card listing-grid" aria-label={fill(t('app.history.set.detail'), open.when)}>
        <h2>{fill(t('app.history.set.detail'), open.when)}</h2>
        {page.children.length === 0 ? <p className="files-note">{t('app.history.set.gone')}</p> : page.children.map(child => <div key={child.id}>
          <h3><span className="listing-sku">{child.sku}</span> {child.kind}{child.status && <> · {child.status}</>}</h3>
          {child.gone ? <p className="files-note">{t('app.history.set.gone.child')}</p>
            : child.changes.length > 0 && changes(child.changes)}
        </div>)}
      </section>}
    </>}
  </div>;
}
