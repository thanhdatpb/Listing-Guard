import { useQuery } from '@tanstack/react-query';
import { Fragment, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ExportChanges, ExportDiff, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill } from '../shared';
import type { Envelope } from '../shared';
import { ExportTabs } from './parts';
import '../files.css';

/** What each row of one set changed since its last file; asked for only when the set is opened. */
function Diff({ set, t }: { set: string; t: Translate }) {
  const diff = useQuery({
    queryKey: ['export-changes', 'diff', set],
    queryFn: ({ signal }) => request<Envelope<ExportDiff>>('/export/changes/' + set, { signal }).then(body => body.data),
    retry: false,
  });
  if (diff.error) return <p className="files-error" role="alert">{t('app.web.failed')}</p>;
  if (!diff.data) return <Skeleton label={t('app.web.loading')} />;
  return <>{diff.data.rows.map(row => <div key={row.id}>
    <p className="m-0"><strong>{row.sku}</strong> · {row.kind}</p>
    {row.fields.length > 0 && <table className="files-cards" aria-label={row.sku}>
      <thead><tr><th scope="col">{t('app.export.changes.field')}</th><th scope="col">{t('app.export.changes.before')}</th><th scope="col">{t('app.export.changes.after')}</th></tr></thead>
      <tbody>{row.fields.map(field => <tr key={field.header}>
        <th scope="row">{field.header}</th>
        <td data-label={t('app.export.changes.before')}>{field.before}</td>
        <td data-label={t('app.export.changes.after')}>{field.after}</td>
      </tr>)}</tbody>
    </table>}
  </div>)}</>;
}

/** The sets with children added, edited or stopped since their last export (ADR-069). */
export default function Changes({ t }: { t: Translate }) {
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const query = new URLSearchParams(['project', 'account', 'owner', 'page'].flatMap(name => {
    const value = params.get(name);
    return value ? [[name, value]] : [];
  }));
  const view = useQuery({
    queryKey: ['export-changes', query.toString()],
    queryFn: ({ signal }) => request<Envelope<ExportChanges>>('/export/changes?' + query, { signal }).then(body => body.data),
    placeholderData: previous => previous,
    retry: false,
  });
  const [selected, setSelected] = useState<ReadonlySet<string>>(new Set());
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set());
  const toggle = (current: ReadonlySet<string>, id: string) => {
    const next = new Set(current);
    if (!next.delete(id)) next.add(id);
    return next;
  };
  const change = (part: Record<string, string>) => {
    const next = new URLSearchParams(params);
    if (!('page' in part)) next.delete('page');
    Object.entries(part).forEach(([name, value]) => (value ? next.set(name, value) : next.delete(name)));
    setSelected(new Set());
    setParams(next);
  };

  const title = <><ExportTabs current="/export/changes" sets t={t} /><h1>{t('app.export.tab.changes')}</h1></>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files">{title}<section className="state"><p>{t('app.export.forbidden')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.export.listings.open')}</Link></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const data = view.data;
  if (!data) return <div className="files">{title}<Skeleton label={t('app.web.loading')} /></div>;
  const chosen = data.rows.filter(row => selected.has(row.id));
  const oneAccount = new Set(chosen.map(row => row.account)).size <= 1;
  const go = () => {
    const next = new URLSearchParams(chosen.map(row => ['member', row.id]));
    const project = params.get('project');
    if (project) next.set('project', project);
    void navigate('/export/sets?' + next);
  };

  return <div className="files" aria-busy={view.isFetching}>
    {title}
    <p className="files-note">{t('app.export.changes.intro')}</p>
    <div className="files-card"><div className="files-fields">
      <label className="files-field">{t('app.export.account')}
        <select value={data.account} onChange={event => change({ account: event.target.value })}>
          <option value="">{t('app.export.account.choose')}</option>
          {data.accounts.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
      <label className="files-field">{t('app.export.owner')}
        <select value={data.owner} onChange={event => change({ owner: event.target.value })}>
          {data.owners.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
    </div></div>

    {data.rows.length === 0 ? <section className="files-card"><h2>{t('app.export.changes.empty')}</h2><p className="files-note">{t('app.export.changes.empty.detail')}</p></section>
      : <section className="files-card">
        <div className="files-actions" data-actionbar tabIndex={-1}>
          <button type="button" className="primary" data-primary="true" disabled={chosen.length === 0 || !oneAccount} onClick={go}>
            {fill(t('app.export.changes.export'), chosen.length)}
          </button>
          {!oneAccount && <span className="files-note" role="status">{t('app.export.changes.oneaccount')}</span>}
        </div>
        <table className="files-cards" aria-label={t('app.export.tab.changes')}>
          <thead><tr><th scope="col">{t('app.export.changes.set')}</th><th scope="col">{t('app.export.account')}</th><th scope="col">{t('app.export.status')}</th><th scope="col">{t('app.export.changes.last')}</th><th scope="col">{t('app.export.changes.button')}</th></tr></thead>
          <tbody>{data.rows.map(row => <Fragment key={row.id}>
            <tr>
              <th scope="row">
                <span className="files-check">
                  {row.exportable && <input type="checkbox" aria-label={fill(t('app.export.changes.select'), row.sku)} checked={selected.has(row.id)} onChange={() => setSelected(toggle(selected, row.id))} />}
                  <a href={(row.single ? '/console/workspace/listings/' : '/console/workspace/families/') + row.id}>{row.sku}</a>
                </span>
                <span className="block font-normal">{row.title}</span>
              </th>
              <td data-label={t('app.export.account')}>{row.accountName}<span className="block text-ink-muted">{row.owner}</span></td>
              <td data-label={t('app.export.status')}>{row.status}
                {row.review && <span className="block text-ink-muted">{row.review}</span>}
                {row.reviewPending && <span className="block text-warning">{t('app.export.changes.review')}</span>}</td>
              <td data-label={t('app.export.changes.last')}>{row.lastExport || t('app.export.changes.never')}</td>
              <td data-label={t('app.export.changes.button')}>
                {fill(t('app.export.changes.counts'), row.added, row.changed, row.stopped)}
                <button type="button" className={button + ' block'} aria-expanded={open.has(row.id)}
                  aria-label={fill(open.has(row.id) ? t('app.export.changes.hide') : t('app.export.changes.show'), row.sku)}
                  onClick={() => setOpen(toggle(open, row.id))}>{open.has(row.id) ? '▴' : '▾'} {t('app.export.changes.button')}</button>
              </td>
            </tr>
            {open.has(row.id) && <tr><td colSpan={5}><Diff set={row.id} t={t} /></td></tr>}
          </Fragment>)}</tbody>
        </table>
        {data.pages > 1 && <div className="files-actions">
          {data.page > 1 && <button type="button" className={button} onClick={() => change({ page: String(data.page - 1) })}>{t('app.listings.page.previous')}</button>}
          <span>{fill(t('app.export.page.of'), data.page, data.pages)}</span>
          {data.page < data.pages && <button type="button" className={button} onClick={() => change({ page: String(data.page + 1) })}>{t('app.listings.page.next')}</button>}
        </div>}
      </section>}
  </div>;
}
