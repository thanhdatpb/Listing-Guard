import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request, send } from '../../api/client';
import type { ExportChoice, ExportForm, ExportPaste, ExportPlan, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, post } from '../shared';
import type { Envelope } from '../shared';
import '../files.css';

type Choice = Partial<ExportChoice>;

/** Saves the answer of the server as the file it names. */
async function download(choice: Choice, csrf: string) {
  const response = await send('/export/file', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(choice),
  }, csrf);
  const name = /filename="([^"]+)"/.exec(response.headers.get('Content-Disposition') ?? '')?.[1] ?? 'export';
  const address = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = address;
  link.download = name;
  link.click();
  URL.revokeObjectURL(address);
  return name;
}

function Radios({ legend, name, options, value, onChange }: {
  legend: string; name: string; options: ExportPlan['media']; value: string; onChange: (code: string) => void;
}) {
  return <fieldset className="files-field">
    <legend>{legend}</legend>
    {options.map(option => <label className="files-check" key={option.code}>
      <input type="radio" name={name} value={option.code} checked={option.code === value} disabled={option.disabled} onChange={() => onChange(option.code)} />
      {option.label}
    </label>)}
  </fieldset>;
}

/** What the chosen listings would export, with the choices of the file; every change asks the server again. */
function Plan({ plan, escapeShown, busy, change, run, t }: {
  plan: ExportPlan; escapeShown: boolean; busy: boolean; change: (part: Choice) => void; run: () => void; t: Translate;
}) {
  return <>
    {plan.notices.map(notice => <p className="files-note" key={notice}>{notice}</p>)}
    {plan.problems.length > 0 && <div className="files-warn" role="alert">{plan.problems.map(problem => <p className="m-0" key={problem}>{problem}</p>)}</div>}
    <dl className="files-counts">{plan.counts.map(count => <div key={count.label}><dt>{count.label}</dt><dd>{count.value}</dd></div>)}</dl>

    {plan.groups.length > 0 && <section className="files-card">
      <h2>{t('app.export.groups')}</h2>
      <table className="files-cards" aria-label={t('app.export.groups')}>
        <thead><tr><th scope="col">{t('app.export.template')}</th><th scope="col">{t('app.export.source')}</th><th scope="col">{t('app.export.listings')}</th><th scope="col">{t('app.export.held')}</th><th scope="col">{t('app.export.values')}</th></tr></thead>
        <tbody>{plan.groups.map(group => <tr key={group.template}>
          <th scope="row">{group.template}</th>
          <td data-label={t('app.export.source')}>{group.source}</td>
          <td data-label={t('app.export.listings')}>{group.listings}</td>
          <td data-label={t('app.export.held')}>{group.held}</td>
          <td data-label={t('app.export.values')}>{group.values}</td>
        </tr>)}</tbody>
      </table>
    </section>}

    {plan.warnings.length > 0 && <section className="files-card">
      <h2>{t('app.export.warnings')}</h2>
      <p className="files-note">{t('app.export.warnings.detail')}</p>
      <table className="files-cards" aria-label={t('app.export.warnings')}>
        <thead><tr><th scope="col">{t('app.export.template')}</th><th scope="col">{t('app.export.column')}</th><th scope="col">{t('app.export.listings')}</th><th scope="col">{t('app.export.examples')}</th></tr></thead>
        <tbody>{plan.warnings.map((warning, index) => <tr key={index}>
          <th scope="row">{warning.template}</th>
          <td data-label={t('app.export.column')}>{warning.header}</td>
          <td data-label={t('app.export.listings')}>{warning.listings}</td>
          <td data-label={t('app.export.examples')}>{warning.examples}</td>
        </tr>)}</tbody>
      </table>
    </section>}

    {plan.held.length > 0 && <section className="files-card">
      <h2>{t('app.export.heldrows')}</h2>
      <table className="files-cards" aria-label={t('app.export.heldrows')}>
        <thead><tr><th scope="col">{t('app.export.listing')}</th><th scope="col">{t('app.export.status')}</th><th scope="col">{t('app.export.why')}</th></tr></thead>
        <tbody>{plan.held.map(row => <tr key={row.id}>
          <th scope="row"><a href={'/console/workspace/listings/' + row.id}>{row.sku}</a><span className="block font-normal">{row.title}</span></th>
          <td data-label={t('app.export.status')}>{row.status}</td>
          <td data-label={t('app.export.why')}>{row.why}{row.blocks.length > 0 && <span className="block text-ink-muted">{row.blocks.join(' · ')}</span>}</td>
        </tr>)}</tbody>
      </table>
    </section>}

    <section className="files-card">
      <h2>{t('app.export.options')}</h2>
      <div className="files-fields">
        <Radios legend={t('app.export.kind')} name="kind" options={plan.kinds} value={plan.kind} onChange={kind => change({ kind, templateId: undefined })} />
        <Radios legend={t('app.export.medium')} name="medium" options={plan.media} value={plan.medium} onChange={medium => change({ medium })} />
        {plan.versions.length > 0 && <label className="files-field">{t('app.export.version')}
          <select value={plan.templateId} onChange={event => change({ templateId: event.target.value || undefined })}>
            {plan.versions.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>}
        {plan.medium === 'TXT' && <label className="files-field">{t('app.export.encoding')}
          <select value={plan.encoding} onChange={event => change({ encoding: event.target.value })}>
            {plan.encodings.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>}
      </div>
      {plan.mediumNotes.map(note => <p className="files-note" key={note}>{note}</p>)}
      <label className="files-check"><input type="checkbox" checked={plan.withHeader} onChange={event => change({ withHeader: event.target.checked })} />{t('app.export.withheader')}</label>
      <label className="files-check"><input type="checkbox" checked={plan.checkValues} onChange={event => change({ checkValues: event.target.checked })} />{t('app.export.checkvalues')}</label>
      {escapeShown && <label className="files-check"><input type="checkbox" checked={plan.escape} onChange={event => change({ escape: event.target.checked })} />{t('app.export.escape')}</label>}
      <div className="files-actions">
        <button type="button" className="primary" data-primary="true" disabled={busy || !plan.canExport} onClick={run}>
          {fill(plan.medium === 'CLIPBOARD' ? t('app.export.go.paste') : t('app.export.go.file'), plan.exportable)}
        </button>
      </div>
    </section>
  </>;
}

/** "Xuất file" (ADR-059): choose the listings of one account, read what would go, then take the file or the text. */
export default function Export({ t, csrf }: { t: Translate; csrf: string }) {
  const [params, setParams] = useSearchParams();
  const client = useQueryClient();
  const account = params.get('account') ?? '';
  const wanted = params.get('status') ?? '';
  const form = useQuery({
    queryKey: ['export', account, wanted],
    queryFn: ({ signal }) => request<Envelope<ExportForm>>('/export?' + new URLSearchParams(
      Object.entries({ account, status: wanted }).filter(([, value]) => value)), { signal }).then(body => body.data),
    placeholderData: previous => previous,
    retry: false,
  });
  const [choice, setChoice] = useState<Choice>({});
  const [plan, setPlan] = useState<ExportPlan | null>(null);
  const [paste, setPaste] = useState<ExportPaste | null>(null);
  const [asking, setAsking] = useState(false);
  const [notice, setNotice] = useState('');
  const [problem, setProblem] = useState('');

  const words = (error: unknown) => (error instanceof ApiError && error.detail ? error.detail : t('app.web.failed'));
  const preview = useMutation({
    mutationFn: (next: Choice) => post<ExportPlan>('/export/preview', next, csrf),
    onSuccess: setPlan,
    onError: error => { setPlan(null); setProblem(words(error)); },
  });
  const look = (next: Choice) => {
    setProblem('');
    setNotice('');
    setPaste(null);
    setChoice(next);
    preview.mutate(next);
  };
  const take = useMutation({
    mutationFn: async (shown: ExportPlan) => {
      const sent: Choice = { ...choice, account: shown.account, medium: shown.medium, confirm: shown.exportable };
      if (shown.medium === 'CLIPBOARD') return { paste: await post<ExportPaste>('/export/paste', sent, csrf), name: '' };
      return { paste: null, name: await download(sent, csrf) };
    },
    onSuccess: result => {
      setPlan(null);
      setPaste(result.paste);
      setNotice(result.name && fill(t('app.export.done'), result.name));
      void client.invalidateQueries({ queryKey: ['export'] });
      void client.invalidateQueries({ queryKey: ['nav'] });
    },
    onError: error => {
      setProblem(words(error));
      // what was shown is no longer what would be exported: show it again
      if (error instanceof ApiError && error.code === 'export.changed') preview.mutate(choice);
    },
  });
  const busy = preview.isPending || take.isPending;

  /** A change of what is chosen forgets the preview made for the old choice. */
  const filter = (part: Choice) => {
    setChoice(current => ({ ...current, ...part }));
    setPlan(null);
    setPaste(null);
    setNotice('');
    setProblem('');
  };
  const address = (name: 'account' | 'status', value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(name, value);
    else next.delete(name);
    setParams(next);
  };

  const copy = async (value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setNotice(t('app.export.copied'));
    } catch {
      setNotice(t('app.export.copy.failed'));
    }
  };

  const title = <h1>{t('app.export.page')}</h1>;
  if (form.error instanceof ApiError && (form.error.status === 403 || form.error.status === 404)) {
    return <>{title}<section className="state"><p>{t('app.export.forbidden')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.export.listings.open')}</Link></section></>;
  }
  if (form.error && !form.data) {
    return <>{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void form.refetch(); } }} /></>;
  }
  const data = form.data;
  if (!data) return <>{title}<Skeleton label={t('app.web.loading')} /></>;
  if (data.accounts.length === 0) {
    return <>{title}<section className="state"><h2>{t('app.export.noaccounts')}</h2><p>{t('app.export.noaccounts.detail')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.export.listings.open')}</Link></section></>;
  }

  return <div className="files" aria-busy={busy}>
    {title}
    <form className="files-card" onSubmit={event => { event.preventDefault(); look({ ...choice, account, status: data.status }); }}>
      <div className="files-fields">
        <label className="files-field">{t('app.export.account')}
          <select value={account} required onChange={event => { filter({ templateId: undefined, medium: undefined }); address('account', event.target.value); }}>
            <option value="">{t('app.export.account.choose')}</option>
            {data.accounts.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.export.status')}
          <select value={data.status} onChange={event => { filter({}); address('status', event.target.value); }}>
            {data.statuses.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.export.owner')}
          <select value={choice.owner ?? ''} onChange={event => filter({ owner: event.target.value })}>
            {data.owners.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.export.search')}
          <input type="search" value={choice.query ?? ''} onChange={event => filter({ query: event.target.value })} />
        </label>
      </div>
      <p className="files-note">{fill(t('app.export.limit'), data.maxListings)}</p>
      <div className="files-actions">
        {/* the primary button is this one until there is a preview or a text to act on */}
        <button type="submit" className={plan || paste ? button : 'primary'} data-primary={!(plan || paste) || undefined} disabled={busy}>{t('app.export.preview')}</button>
      </div>
    </form>

    {problem && <p className="files-error" role="alert">{problem}</p>}
    {notice && <p className="files-note" role="status">{notice}</p>}
    {preview.isPending && !plan && <Skeleton label={t('app.web.loading')} />}
    {plan && <Plan plan={plan} escapeShown={data.escapeShown} busy={busy} change={part => look({ ...choice, ...part })} run={() => setAsking(true)} t={t} />}
    {asking && plan && <ConfirmDialog title={fill(t('app.export.confirm'), plan.exportable)} detail={t('app.export.confirm.detail')}
      confirm={t('app.export.confirm.yes')} cancel={t('app.listings.cancel')} onCancel={() => setAsking(false)}
      onConfirm={() => { setAsking(false); setProblem(''); take.mutate(plan); }} />}

    {paste && <section className="files-card">
      <h2>{t('app.export.paste')}</h2>
      {paste.notes.map(note => <p className="files-note" key={note}>{note}</p>)}
      <textarea rows={12} readOnly value={paste.text} aria-label={t('app.export.paste')} />
      <div className="files-actions"><button type="button" className="primary" data-primary="true" onClick={() => { void copy(paste.text); }}>{t('app.export.copy')}</button></div>
    </section>}

    {data.log.length > 0 && <section className="files-card">
      <h2>{t('app.export.log')}</h2>
      <table className="files-cards" aria-label={t('app.export.log')}>
        <thead><tr><th scope="col">{t('app.export.log.when')}</th><th scope="col">{t('app.export.log.format')}</th><th scope="col">{t('app.export.template')}</th><th scope="col">{t('app.export.listings')}</th><th scope="col">{t('app.export.held')}</th><th scope="col">{t('app.export.log.by')}</th></tr></thead>
        <tbody>{data.log.map((row, index) => <tr key={index}>
          <th scope="row">{row.when}</th>
          <td data-label={t('app.export.log.format')}>{row.format}</td>
          <td data-label={t('app.export.template')}>{row.template}</td>
          <td data-label={t('app.export.listings')}>{row.listings}</td>
          <td data-label={t('app.export.held')}>{row.blocked}</td>
          <td data-label={t('app.export.log.by')}>{row.by}</td>
        </tr>)}</tbody>
      </table>
    </section>}
  </div>;
}
