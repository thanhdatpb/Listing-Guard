import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { BulkFixForm, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, get, post } from '../shared';
import '../files.css';
import '../listing/listing.css';

type Started = { outcome: string; token?: string | null; notice?: string | null };

/**
 * "Sửa hàng loạt", step one: what to change and where to look (ADR-073 §6). It opens from a group of the queue (its address says which) or from the sets chosen on
 * the list (their ids come with the navigation). Nothing is written here or on the next page: the server makes the preview from this request and says what each cell
 * and each set would become.
 */
export default function BulkFixChoose({ t, csrf }: { t: Translate; csrf: string }) {
  const [params] = useSearchParams();
  const location = useLocation();
  const ids = ((location.state as { ids?: string[] } | null)?.ids ?? []);
  const group = params.has('project');
  const view = useQuery({
    queryKey: ['bulk-fix', 'form', params.toString(), ids.join(',')],
    queryFn: ({ signal }) => group ? get<BulkFixForm>('/bulk-fix?' + params, signal) : post<BulkFixForm>('/bulk-fix/selection', { listings: ids }, csrf),
    enabled: group || ids.length > 0,
    retry: false,
    refetchOnWindowFocus: false,
  });
  const back = <Link to="/listings">{t('app.bulkfix.back')}</Link>;
  const title = <h1>{t('app.bulkfix.title')}</h1>;
  if (!group && ids.length === 0) return <div className="files">{title}<section className="state"><p>{t('app.bulkfix.none')}</p>{back}</section></div>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files">{title}<section className="state"><p>{t('app.bulkfix.missing')}</p>{back}</section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  if (!view.data) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;
  return <Choose key={view.dataUpdatedAt} form={view.data} t={t} csrf={csrf} />;
}

function Choose({ form, t, csrf }: { form: BulkFixForm; t: Translate; csrf: string }) {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const defaults = form.defaults;
  const [operation, setOperation] = useState(defaults.operation);
  const [find, setFind] = useState(defaults.find);
  const [replacement, setReplacement] = useState(defaults.replacement);
  const [wholeWord, setWholeWord] = useState(defaults.wholeWord);
  const [ignoreCase, setIgnoreCase] = useState(defaults.ignoreCase);
  const [where, setWhere] = useState(defaults.where);
  const [columns, setColumns] = useState<string[]>(defaults.columns);
  const [fillColumn, setFillColumn] = useState(defaults.column);
  const [value, setValue] = useState(defaults.value);
  const [busy, setBusy] = useState<Started | null>(null);
  const grouped = form.kind !== '';
  const start = useMutation({
    mutationFn: () => post<Started>('/bulk-fix/preview', {
      project: form.project, kind: form.kind, key: form.key, scope: form.scope, account: form.account, listings: form.listings,
      operation, find, replacement, wholeWord, ignoreCase, where: grouped ? where : 'columns', columns, fillColumn, value,
    }, csrf),
    onSuccess: started => {
      if (started.outcome === 'STARTED' && started.token) navigate('/listings/bulk-fix/preview/' + started.token);
      else setBusy(started);
    },
  });
  const cancel = useMutation({
    mutationFn: (token: string) => post<unknown>('/bulk-fix/preview/' + token + '/cancel', {}, csrf),
    onSuccess: () => setBusy(null),
  });
  const narrow = (account: string) => {
    const next = new URLSearchParams(params);
    next.set('account', account);
    return '/listings/bulk-fix?' + next;
  };
  const phrase = operation === 'REPLACE' || operation === 'DELETE';
  const pick = (column: string, on: boolean) => setColumns(current => on ? [...current, column] : current.filter(item => item !== column));

  return <div className="files listing" aria-busy={start.isPending}>
    <Link to="/listings">{t('app.bulkfix.back')}</Link>
    <header className="listing-head">
      <h1>{t('app.bulkfix.title')}</h1>
      <p className="files-note">{[form.projectName, form.groupTitle].filter(Boolean).join(' · ')}</p>
    </header>
    {form.problem && <p role="alert" className="files-error">{form.problem}</p>}
    {busy?.notice && <div role="alert" className="files-error">
      <p>{busy.notice}</p>
      {busy.outcome === 'BUSY' && busy.token && <div className="files-actions">
        <Link className={button} to={'/listings/bulk-fix/preview/' + busy.token}>{t('app.bulkfix.busy.open')}</Link>
        <button type="button" className={button} onClick={() => cancel.mutate(busy.token ?? '')}>{t('app.bulkfix.cancel')}</button>
      </div>}
    </div>}

    {form.accounts.length > 0 && (form.tooMany || form.account !== '') && <section className="files-card" aria-label={t('app.bulkfix.accounts')}>
      {form.tooMany && <p role="alert" className="files-error">{fill(t('app.bulkfix.toomany'), form.count, form.limit)}</p>}
      <ul className="files-actions">{form.accounts.map(account => <li key={account.value}>
        <Link className={button} aria-current={account.value === form.account ? 'true' : undefined} to={narrow(account.value)}>{fill(t('app.bulkfix.account'), account.label, account.count)}</Link>
      </li>)}</ul>
    </section>}

    {!form.tooMany && form.count > 0 && <form className="files-card listing-tools" onSubmit={event => { event.preventDefault(); start.mutate(); }}>
      <p><strong>{fill(t('app.bulkfix.listings'), form.count)}</strong></p>
      <fieldset className="listing-tool">
        <legend>{t('app.bulkfix.operation')}</legend>
        <label className="listing-check"><input type="radio" name="operation" checked={operation === 'REPLACE'} onChange={() => setOperation('REPLACE')} /> {t('app.bulkfix.op.replace')}</label>
        <label className="listing-check"><input type="radio" name="operation" checked={operation === 'DELETE'} onChange={() => setOperation('DELETE')} /> {t('app.bulkfix.op.delete')}</label>
        {form.fillColumns.length > 0 && <label className="listing-check"><input type="radio" name="operation" checked={operation === 'FILL'} onChange={() => setOperation('FILL')} /> {t('app.bulkfix.op.fill')}</label>}
        {form.suggestion && <label className="listing-check"><input type="radio" name="operation" checked={operation === 'SUGGESTION'} onChange={() => setOperation('SUGGESTION')} /> {t('app.bulkfix.op.suggestion')}</label>}
      </fieldset>

      {phrase && <fieldset className="listing-tool">
        <legend>{t('app.bulkfix.phrase')}</legend>
        <label>{t('app.bulkfix.find')}<input className={field} type="text" maxLength={300} autoComplete="off" value={find} onChange={event => setFind(event.target.value)} /></label>
        {operation === 'REPLACE' && <label>{t('app.bulkfix.replacement')}<input className={field} type="text" maxLength={2000} autoComplete="off" value={replacement} onChange={event => setReplacement(event.target.value)} /></label>}
        <label className="listing-check"><input type="checkbox" checked={wholeWord} onChange={event => setWholeWord(event.target.checked)} /> {t('app.bulkfix.wholeword')}</label>
        <label className="listing-check"><input type="checkbox" checked={ignoreCase} onChange={event => setIgnoreCase(event.target.checked)} /> {t('app.bulkfix.ignorecase')}</label>
        <fieldset className="listing-tool">
          <legend>{t('app.bulkfix.where')}</legend>
          {grouped && <label className="listing-check"><input type="radio" name="where" checked={where !== 'columns'} onChange={() => setWhere('cells')} /> {t('app.bulkfix.where.cells')}</label>}
          <label className="listing-check"><input type="radio" name="where" checked={where === 'columns' || !grouped} onChange={() => setWhere('columns')} /> {t('app.bulkfix.where.columns')}</label>
          <details open={!grouped || where === 'columns'}>
            <summary>{fill(t('app.bulkfix.where.pick'), form.columns.length)}</summary>
            <ul>{form.columns.map(column => <li key={column}><label className="listing-check">
              <input type="checkbox" checked={columns.includes(column)} onChange={event => pick(column, event.target.checked)} /> {column}</label></li>)}</ul>
          </details>
        </fieldset>
      </fieldset>}

      {operation === 'FILL' && <fieldset className="listing-tool">
        <legend>{t('app.bulkfix.fill')}</legend>
        <label>{t('app.bulkfix.fill.column')}
          <select className={field} value={fillColumn} onChange={event => setFillColumn(event.target.value)}>
            {form.fillColumns.map(column => <option key={column} value={column}>{column}</option>)}</select></label>
        <label>{t('app.bulkfix.fill.value')}
          <input className={field} type="text" maxLength={2000} autoComplete="off" list="bulk-fix-values" value={value} onChange={event => setValue(event.target.value)} /></label>
        <datalist id="bulk-fix-values">{(form.values[fillColumn] ?? []).map(item => <option key={item} value={item} />)}</datalist>
        <p className="files-note">{t('app.bulkfix.fill.hint')}</p>
      </fieldset>}

      {operation === 'SUGGESTION' && <p className="files-note">{t('app.bulkfix.suggestion.hint')}</p>}

      <div className="files-actions">
        <button type="submit" className={button} data-primary="true" disabled={start.isPending}>{fill(t('app.bulkfix.preview'), form.count)}</button>
        <Link className={button} to="/listings">{t('app.bulkfix.back')}</Link>
      </div>
    </form>}
  </div>;
}
