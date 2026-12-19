import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { ExportPaste, ExportSetChoice, ExportSetPlan, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, post } from '../shared';
import { download, ExportTabs, Radios } from './parts';
import '../files.css';

type Choice = Partial<ExportSetChoice>;

/** The export of chosen sets (ADR-069): which rows, what would be held back, then the file or the text. */
export default function ExportSets({ t, csrf }: { t: Translate; csrf: string }) {
  const [params] = useSearchParams();
  const members = params.getAll('member');
  const client = useQueryClient();
  const [choice, setChoice] = useState<Choice>({});
  const [asking, setAsking] = useState(false);
  const [done, setDone] = useState<{ name: string; paste: ExportPaste | null } | null>(null);
  const [problem, setProblem] = useState('');
  const [notice, setNotice] = useState('');
  const words = (error: unknown) => (error instanceof ApiError && error.detail ? error.detail : t('app.web.failed'));

  const preview = useQuery({
    queryKey: ['export-sets', members, choice],
    queryFn: () => post<ExportSetPlan>('/export/sets/preview', { ...choice, members }, csrf),
    placeholderData: previous => previous,
    enabled: members.length > 0 && !done,
    retry: false,
    refetchOnWindowFocus: false,
  });
  const plan = preview.data;
  const take = useMutation({
    mutationFn: async (shown: ExportSetPlan) => {
      const sent: Choice = {
        ...choice, members: shown.members, scope: shown.scope, kind: shown.kind, medium: shown.medium, confirm: shown.exportable,
      };
      if (shown.medium === 'CLIPBOARD') return { paste: await post<ExportPaste>('/export/sets/paste', sent, csrf), name: '' };
      return { paste: null, name: await download('/export/sets/file', sent, csrf) };
    },
    onSuccess: result => {
      setDone(result);
      void client.invalidateQueries({ queryKey: ['export'] });
      void client.invalidateQueries({ queryKey: ['export-changes'] });
      void client.invalidateQueries({ queryKey: ['nav'] });
    },
    onError: error => {
      setProblem(words(error));
      if (error instanceof ApiError && error.code === 'export.changed') void preview.refetch();
    },
  });
  const busy = preview.isFetching || take.isPending;
  const change = (part: Choice) => {
    setProblem('');
    setChoice(current => ({ ...current, ...part }));
  };
  const copy = async (value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setNotice(t('app.export.copied'));
    } catch {
      setNotice(t('app.export.copy.failed'));
    }
  };

  const title = <><ExportTabs current="/export/sets" sets t={t} /><h1>{t('app.export.sets.page')}</h1></>;
  if (members.length === 0) {
    return <div className="files">{title}<section className="state"><p>{t('app.export.sets.none')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.export.listings.open')}</Link></section></div>;
  }
  if (preview.error && !plan) {
    const gone = preview.error instanceof ApiError && (preview.error.status === 403 || preview.error.status === 404);
    if (gone || (preview.error instanceof ApiError && preview.error.status === 422)) {
      return <div className="files">{title}<section className="state"><p role="alert">{gone ? t('app.export.forbidden') : words(preview.error)}</p>
        <Link className="primary" data-primary="true" to="/listings">{t('app.export.listings.open')}</Link></section></div>;
    }
    return <div className="files">{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void preview.refetch(); } }} /></div>;
  }
  if (done) {
    return <div className="files">
      {title}
      {done.name && <p className="files-note" role="status">{fill(t('app.export.done'), done.name)}</p>}
      {notice && <p className="files-note" role="status">{notice}</p>}
      {done.paste && <section className="files-card">
        <h2>{t('app.export.paste')}</h2>
        {done.paste.notes.map(note => <p className="files-note" key={note}>{note}</p>)}
        <textarea rows={12} readOnly value={done.paste.text} aria-label={t('app.export.paste')} />
        <div className="files-actions"><button type="button" className="primary" data-primary="true" onClick={() => { void copy(done.paste!.text); }}>{t('app.export.copy')}</button></div>
      </section>}
      <div className="files-actions"><Link className={done.paste ? button : 'primary'} data-primary={!done.paste || undefined} to="/listings">{t('app.export.listings.open')}</Link></div>
    </div>;
  }
  if (!plan) return <div className="files">{title}<Skeleton label={t('app.web.loading')} /></div>;
  const shownRows = plan.sets.reduce((sum, set) => sum + set.rows.length, 0);

  return <div className="files" aria-busy={busy}>
    {title}
    <p className="files-note">{fill(t('app.export.sets.account'), plan.account)}</p>
    {plan.notices.map(note => <p className="files-note" key={note}>{note}</p>)}
    {plan.problems.length > 0 && <div className="files-warn" role="alert">{plan.problems.map(text => <p className="m-0" key={text}>{text}</p>)}</div>}
    {problem && <p className="files-error" role="alert">{problem}</p>}

    <section className="files-card">
      <h2>{t('app.export.options')}</h2>
      <div className="files-fields">
        <fieldset className="files-field">
          <legend>{t('app.export.sets.scope')}</legend>
          {plan.scopes.map(scope => <label className="files-check" key={scope.code}>
            <input type="radio" name="scope" checked={scope.code === plan.scope} onChange={() => change({ scope: scope.code })} />
            {scope.label} ({scope.rows})
          </label>)}
        </fieldset>
        <Radios legend={t('app.export.kind')} name="kind" options={plan.kinds} value={plan.kind} onChange={kind => change({ kind })} />
        {plan.media.length > 0 && <Radios legend={t('app.export.medium')} name="medium" options={plan.media} value={plan.medium ?? ''} onChange={medium => change({ medium })} />}
        {plan.medium === 'TXT' && <label className="files-field">{t('app.export.encoding')}
          <select value={plan.encoding} onChange={event => change({ encoding: event.target.value })}>
            {plan.encodings.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>}
        {plan.operationColumn && <>
          <label className="files-field">{t('app.export.sets.update')}
            <input type="text" defaultValue={plan.updateValue} onBlur={event => change({ updateValue: event.target.value })} />
          </label>
          <label className="files-field">{t('app.export.sets.delete')}
            <input type="text" defaultValue={plan.deleteValue} onBlur={event => change({ deleteValue: event.target.value })} />
          </label>
        </>}
      </div>
      {plan.mediumNotes.map(note => <p className="files-note" key={note}>{note}</p>)}
      {plan.partialValue && plan.scope === 'CHANGED' && <label className="files-check">
        <input type="checkbox" checked={plan.changedCellsOnly} onChange={event => change({ changedCellsOnly: event.target.checked })} />
        {fill(t('app.export.sets.cells'), plan.partialValue)}
      </label>}
      <label className="files-check"><input type="checkbox" checked={plan.withParent} onChange={event => change({ withParent: event.target.checked })} />{t('app.export.sets.parent')}</label>
      <label className="files-check"><input type="checkbox" checked={plan.withStopped} onChange={event => change({ withStopped: event.target.checked })} />{t('app.export.sets.stopped')}</label>
      <label className="files-check"><input type="checkbox" checked={plan.withHeader} onChange={event => change({ withHeader: event.target.checked })} />{t('app.export.withheader')}</label>
      <label className="files-check"><input type="checkbox" checked={plan.checkValues} onChange={event => change({ checkValues: event.target.checked })} />{t('app.export.checkvalues')}</label>
      {plan.escapeShown && <label className="files-check"><input type="checkbox" checked={plan.escape} onChange={event => change({ escape: event.target.checked })} />{t('app.export.escape')}</label>}
      <dl className="files-counts">{plan.counts.map(count => <div key={count.label}><dt>{count.label}</dt><dd>{count.value}</dd></div>)}</dl>
      <div className="files-actions">
        <button type="button" className="primary" data-primary="true" disabled={busy || !plan.canExport} onClick={() => setAsking(true)}>
          {fill(plan.medium === 'CLIPBOARD' ? t('app.export.go.paste') : t('app.export.go.file'), plan.exportable)}
        </button>
      </div>
    </section>

    {plan.held.length > 0 && <section className="files-card">
      <h2>{t('app.export.heldrows')}</h2>
      {plan.heldTotal > plan.held.length && <p className="files-note">{fill(t('app.export.held.more'), plan.held.length, plan.heldTotal)}</p>}
      <table className="files-cards" aria-label={t('app.export.heldrows')}>
        <thead><tr><th scope="col">{t('app.export.listing')}</th><th scope="col">{t('app.export.why')}</th></tr></thead>
        <tbody>{plan.held.map(row => <tr key={row.id}>
          <th scope="row"><a href={row.set ? '/app/listings/' + row.set + '?row=' + row.id : '/app/listings/' + row.id}>{row.sku}</a><span className="block font-normal">{row.title}</span></th>
          <td data-label={t('app.export.why')}>{row.why}{row.blocks.length > 0 && <span className="block text-ink-muted">{row.blocks.join(' · ')}</span>}</td>
        </tr>)}</tbody>
      </table>
    </section>}

    <section className="files-card">
      <h2>{t('app.export.sets.rows')}</h2>
      {plan.rowTotal === 0 && <p className="files-note">{t('app.export.sets.empty')}</p>}
      {plan.rowTotal > shownRows && <p className="files-note">{fill(t('app.export.sets.more'), shownRows, plan.rowTotal)}</p>}
      {plan.sets.map(set => <table className="files-cards" aria-label={set.parentSku} key={set.id}>
        <caption className="text-left font-semibold">{set.parentSku}</caption>
        <thead><tr><th scope="col">{t('app.export.sets.sku')}</th><th scope="col">{t('app.export.sets.title')}</th><th scope="col">{t('app.export.sets.why')}</th></tr></thead>
        <tbody>{set.rows.map(row => <tr key={row.id}>
          <th scope="row" className={row.parent ? undefined : 'font-normal'}>{row.sku}</th>
          <td data-label={t('app.export.sets.title')}>{row.title}</td>
          <td data-label={t('app.export.sets.why')}>{row.why}</td>
        </tr>)}</tbody>
      </table>)}
    </section>

    {asking && <ConfirmDialog title={fill(t('app.export.confirm'), plan.exportable)} detail={t('app.export.confirm.detail')}
      confirm={t('app.export.confirm.yes')} cancel={t('app.listings.cancel')} onCancel={() => setAsking(false)}
      onConfirm={() => { setAsking(false); setProblem(''); take.mutate(plan); }} />}
  </div>;
}
