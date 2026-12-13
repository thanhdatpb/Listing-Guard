import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { ApiError, request } from '../../api/client';
import type { ReauditForm, ReauditResult, ReauditRisk, ReauditRun, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { ActionButton } from '../../ui/action';
import { field, fill, get } from '../shared';
import type { Envelope } from '../shared';

function Risks({ items, caption, t }: { items: readonly ReauditRisk[]; caption: string; t: Translate }) {
  return <div className="max-w-full overflow-x-auto rounded-md border border-border">
    <table className="w-full min-w-[34rem] text-left" aria-label={caption}>
      <thead><tr>
        <th scope="col" className="p-2">{t('app.reaud.col.line')}</th><th scope="col">{t('app.reaud.col.sku')}</th><th scope="col">{t('app.reaud.col.rule')}</th>
        <th scope="col">{t('app.reaud.col.mark')}</th><th scope="col">{t('app.reaud.col.level')}</th><th scope="col">{t('app.reaud.col.message')}</th>
      </tr></thead>
      <tbody>{items.map((risk, index) => <tr key={`${risk.line}-${risk.ruleId}-${index}`} className="border-t border-border align-top">
        <th scope="row" className="p-2 font-normal">{risk.line}</th><td>{risk.sku ?? '—'}</td><td>{risk.ruleId}</td><td>{risk.mark ?? '—'}</td><td>{risk.levelLabel}</td>
        <td><details><summary>{risk.message}</summary>
          {risk.field && <p className="m-0 text-ink-muted">{fill(t('app.reaud.field'), risk.field)}</p>}
          {risk.suggestion && <p className="m-0">{risk.suggestion}</p>}
        </details></td>
      </tr>)}</tbody>
    </table>
  </div>;
}

function Listings({ heading, items, t }: { heading: string; items: readonly { sku?: string | null; position: number }[]; t: Translate }) {
  if (items.length === 0) return null;
  return <div><h4 className="m-0">{heading}</h4>
    <ul className="m-0 flex list-none flex-wrap gap-2 p-0">{items.map((item, index) => <li key={index} className="rounded-md border border-border px-2 py-1">
      {item.sku ?? fill(t('app.reaud.changes.row'), item.position)}</li>)}</ul></div>;
}

function Outcome({ result, again, t }: { result: ReauditResult; again: () => void; t: Translate }) {
  const first = result.previousWhen == null;
  const weak = new Map<number, ReauditRisk[]>();
  for (const risk of result.weakMatches) weak.set(risk.line, [...(weak.get(risk.line) ?? []), risk]);
  return <div className="grid min-w-0 gap-3">
    <h2 className="m-0">{fill(t('app.reaud.result'), result.marketplace)}</h2>
    <p className="m-0 text-ink-muted">{t('app.reaud.result.note')}</p>
    {result.disclaimer && <p className="m-0" role="note">{result.disclaimer}</p>}
    {result.notes.map(note => <p key={note} className="m-0" role="status">{note}</p>)}
    {result.catalogVersionMissing && <p className="m-0" role="status">{t('app.reaud.catalog.missing')}</p>}
    {first && <p className="m-0" role="status">{t('app.reaud.first')}</p>}
    <dl className="m-0 grid gap-1">
      <div><dt className="inline font-semibold">{t('app.reaud.facts.account')}: </dt><dd className="inline m-0">{result.account || t('app.reaud.account.none')}</dd></div>
      <div><dt className="inline font-semibold">{t('app.reaud.facts.adapter')}: </dt><dd className="inline m-0">{result.adapter}</dd></div>
      <div><dt className="inline font-semibold">{t('app.reaud.facts.catalog')}: </dt><dd className="inline m-0">{result.catalogVersion ?? t('app.reaud.catalog.none')}</dd></div>
      <div><dt className="inline font-semibold">{t('app.reaud.facts.watchlist')}: </dt><dd className="inline m-0">{result.watchlistRevision == null ? t('app.reaud.watchlist.none') : fill(t('app.reaud.watchlist.revision'), result.watchlistRevision)}</dd></div>
      <div><dt className="inline font-semibold">{t('app.reaud.facts.previous')}: </dt><dd className="inline m-0">{first ? t('app.reaud.previous.none') : fill(t('app.reaud.previous.at'), result.previousWhen ?? '', result.previousCatalogVersion ?? t('app.reaud.catalog.none'))}</dd></div>
      <div><dt className="inline font-semibold">{t('app.reaud.facts.rows')}: </dt><dd className="inline m-0">{fill(t('app.reaud.rows.value'), result.rowsTotal, result.rowsChecked)}</dd></div>
    </dl>
    <p className="m-0" role="status">{fill(t('app.reaud.counts'), result.newRisks.length, result.knownRisks.length)}</p>
    <div className="flex flex-wrap items-center gap-2">
      <a className="primary" data-primary="true" href={result.csvHref} download="listing-guard-reaudit-fixes.csv">{t('app.reaud.csv')}</a>
      <ActionButton action={{ label: t('app.reaud.another'), run: again }} />
    </div>
    <section className="grid gap-2"><h3 className="m-0">{t('app.reaud.new.heading')}</h3><p className="m-0 text-ink-muted">{t('app.reaud.new.note')}</p>
      {result.newRisks.length === 0 ? <p className="m-0">{t('app.reaud.new.none')}</p> : <Risks items={result.newRisks} caption={t('app.reaud.new.heading')} t={t} />}</section>
    <details open={result.newRisks.length === 0 && result.knownRisks.length > 0}><summary><strong>{fill(t('app.reaud.known.summary'), result.knownRisks.length)}</strong></summary>
      <p className="m-0 text-ink-muted">{t('app.reaud.known.note')}</p>
      {result.knownRisks.length === 0 ? <p className="m-0">{t('app.reaud.known.none')}</p> : <Risks items={result.knownRisks} caption={t('app.reaud.known.heading')} t={t} />}
      {[...weak].map(([line, items]) => <details key={line}><summary>{fill(t('app.reaud.weak.line'), line, items.length)}</summary><Risks items={items} caption={t('app.reaud.weak.heading')} t={t} /></details>)}
    </details>
    {result.changes && <section className="grid gap-2"><h3 className="m-0">{t('app.reaud.changes.heading')}</h3><p className="m-0 text-ink-muted">{t('app.reaud.changes.note')}</p>
      <p className="m-0">{fill(t('app.reaud.changes.counts'), result.changes.edited.length, result.changes.added.length, result.changes.dropped.length, result.changes.unchanged)}
        {result.changes.unreadable > 0 && ` · ${fill(t('app.reaud.changes.unreadable'), result.changes.unreadable)}`}</p>
      <Listings heading={t('app.reaud.changes.edited')} items={result.changes.edited} t={t} />
      <Listings heading={t('app.reaud.changes.added')} items={result.changes.added} t={t} />
      <Listings heading={t('app.reaud.changes.dropped')} items={result.changes.dropped} t={t} /></section>}
    {result.skipped.length > 0 && <section className="grid gap-2"><h3 className="m-0">{t('app.reaud.skipped.heading')}</h3><p className="m-0 text-ink-muted">{t('app.reaud.skipped.note')}</p>
      <ul className="m-0 grid list-none gap-1 p-0">{result.skipped.map(item => <li key={item.line}>{fill(t('app.reaud.skipped.item'), item.line, item.sku ?? '—', item.reason)}</li>)}</ul></section>}
  </div>;
}

export default function Reaudit({ t, csrf }: { t: Translate; csrf: string }) {
  const [marketplace, setMarketplace] = useState('');
  const [account, setAccount] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [done, setDone] = useState<ReauditResult | null>(null);
  const [problem, setProblem] = useState('');
  const form = useQuery<ReauditForm>({ queryKey: ['check-reaudit'], queryFn: ({ signal }) => get<ReauditForm>('/check/reaudit', signal), retry: false });
  const run = useMutation({
    mutationFn: () => {
      const body = new FormData();
      body.set('marketplace', marketplace || form.data?.marketplace || 'ETSY');
      body.set('account', account);
      if (file) body.set('file', file);
      return request<Envelope<ReauditRun>>('/check/reaudit/run', { method: 'POST', body }, csrf).then(answer => answer.data);
    },
    onMutate: () => setProblem(''),
    onSuccess: answer => {
      if (answer.result) { setDone(answer.result); void form.refetch(); } else setProblem(answer.problem ?? t('app.reaud.error.other'));
    },
    onError: error => setProblem(error instanceof ApiError && error.status === 403 ? t('app.reaud.error.forbidden') : t('app.reaud.error.other')),
  });
  const data = form.data;
  if (form.error && !data) {
    return <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void form.refetch(); } }} />;
  }
  if (!data) return <Skeleton label={t('app.web.loading')} />;
  if (done) return <Outcome result={done} again={() => { setDone(null); setFile(null); }} t={t} />;
  return <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]" aria-busy={run.isPending}>
    <form className="grid min-w-0 content-start gap-3" onSubmit={event => { event.preventDefault(); if (file) run.mutate(); }}>
      <h2 className="m-0">{t('app.reaud.title')}</h2>
      <p className="m-0 text-ink-muted">{t('app.reaud.intro')}</p>
      {data.notice && <section className="grid gap-1 rounded-md border border-border p-3" role="status">
        <strong>{t('app.reaud.due.heading')}</strong><span>{fill(t('app.reaud.due.text'), data.notice.catalogVersion)}</span>
        <ul className="m-0 pl-4">{data.notice.stale.map((item, index) => <li key={index}>{item.marketplace} {item.account || t('app.reaud.account.none')}: {fill(t('app.reaud.due.last'), item.when, item.catalog ?? t('app.reaud.catalog.none'))}</li>)}</ul>
        {data.notice.more > 0 && <span>{fill(t('app.reaud.due.more'), data.notice.more)}</span>}
      </section>}
      <label className="grid gap-1">{t('app.check.field.marketplace')}
        <select className={field} value={marketplace || data.marketplace} onChange={event => setMarketplace(event.target.value)}>
          {data.marketplaces.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
      <label className="grid gap-1">{t('app.reaud.account.label')}
        <input className={field} list="reaudit-labels" value={account} maxLength={80} onChange={event => setAccount(event.target.value)} />
        <datalist id="reaudit-labels">{data.labels.map(label => <option key={label} value={label} />)}</datalist>
      </label>
      <p className="m-0 text-ink-muted">{t('app.reaud.account.hint')}</p>
      <label className="grid gap-1">{t('app.reaud.file')}
        <input type="file" accept=".csv,.tsv,.txt,text/csv,text/tab-separated-values,text/plain" className={field} onChange={event => setFile(event.target.files?.[0] ?? null)} />
      </label>
      <p className="m-0 text-ink-muted">{fill(t('app.reaud.file.hint'), data.maxRows, Math.max(1, Math.round(data.maxBytes / 1024)) + ' KB')}</p>
      {problem && <p className="m-0 text-danger" role="alert">{problem}</p>}
      <div><button type="submit" className="primary" data-primary="true" disabled={!file || run.isPending}>{run.isPending ? t('app.check.run.busy') : t('app.reaud.run')}</button></div>
    </form>
    <section className="grid min-w-0 content-start gap-2"><h3 className="m-0">{t('app.reaud.recent.heading')}</h3>
      {data.recent.length === 0 ? <p className="m-0 text-ink-muted">{t('app.reaud.recent.none')}</p>
        : <div className="max-w-full overflow-x-auto rounded-md border border-border"><table className="w-full min-w-[28rem] text-left" aria-label={t('app.reaud.recent.heading')}>
          <thead><tr><th scope="col" className="p-2">{t('app.reaud.recent.when')}</th><th scope="col">{t('app.check.field.marketplace')}</th><th scope="col">{t('app.reaud.account.column')}</th>
            <th scope="col">{t('app.reaud.recent.rows')}</th><th scope="col">{t('app.reaud.recent.risks')}</th><th scope="col">{t('app.reaud.recent.new')}</th></tr></thead>
          <tbody>{data.recent.map((run, index) => <tr key={index} className="border-t border-border"><th scope="row" className="p-2 font-normal">{run.when}</th><td>{run.marketplace}</td>
            <td>{run.account || t('app.reaud.account.none')}</td><td>{run.rows}</td><td>{run.findings}</td><td>{run.fresh}</td></tr>)}</tbody></table></div>}
    </section>
  </div>;
}
