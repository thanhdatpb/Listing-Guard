import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { ApiError, request, send } from '../../api/client';
import type { QuickCheckListingApplied, QuickCheckListingContext, QuickCheckListingMapping, QuickCheckListingPreview, QuickCheckListingRow, QuickCheckListingScan, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Toast } from '../../ui/Toast';
import { ActionButton } from '../../ui/action';
import { button, field, fill, post } from '../shared';
import type { Envelope } from '../shared';

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const errorKeys: Record<string, string> = {
  empty: 'app.check.lerror.empty',
  size: 'app.check.error.size',
  columns: 'app.check.lerror.columns',
  'fix-not-safe': 'app.check.lerror.unsafe',
  mapping: 'app.check.lerror.mapping',
  'trademark-not-configured': 'app.check.error.nocatalog',
  expired: 'app.check.error.expired',
  quota: 'app.check.error.quota',
  plan: 'app.check.error.plan',
  reason: 'app.check.lerror.reason',
};
const MAX_FILE = 5 * 1024 * 1024;

type Shown = { row: number; fix: string; preview: QuickCheckListingPreview; applied: QuickCheckListingApplied | null };
type Record_ = Record<string, unknown>;

/** The word of a row's level, or of one finding's: a rule's severity or a trademark risk. */
function levelWord(level: string, t: Translate) {
  switch (level) {
    case 'READY': return t('app.check.level.ready');
    case 'WARNING': case 'warning': case 'medium': return t('app.check.level.warning');
    case 'BLOCKED': case 'error': case 'high': return t('app.check.level.blocked');
    // a finding that only informs is not "fine": it says it was only noted
    case 'info': case 'low': return t('app.hist.level.info');
    default: return t('app.check.level.unreadable');
  }
}

/** The fields whose value is not the same before and after the fix: that is all a person needs to read. */
function changes(before: Record_, after: Record_) {
  return [...new Set([...Object.keys(before), ...Object.keys(after)])]
    .filter(key => JSON.stringify(before[key]) !== JSON.stringify(after[key]))
    .map(key => ({ key, before: JSON.stringify(before[key] ?? ''), after: JSON.stringify(after[key] ?? '') }));
}

export default function ListingCheck({ t, csrf }: { t: Translate; csrf: string }) {
  const context = useQuery<QuickCheckListingContext>({
    queryKey: ['check-listing-context'],
    queryFn: ({ signal }) => request<Envelope<QuickCheckListingContext>>('/check/listings', { signal }).then(body => body.data),
    retry: false,
  });
  const [text, setText] = useState('');
  const [fileName, setFileName] = useState('');
  const [marketplace, setMarketplace] = useState('');
  const [productType, setProductType] = useState<string | null>(null);
  const [scan, setScan] = useState<QuickCheckListingScan | null>(null);
  const [rows, setRows] = useState<readonly QuickCheckListingRow[]>([]);
  const [open, setOpen] = useState<number | null>(null);
  const [shown, setShown] = useState<Shown | null>(null);
  const [problem, setProblem] = useState('');
  const [notice, setNotice] = useState('');
  const [aiState, setAiState] = useState<{ row: number; text: string } | null>(null);
  const [reporting, setReporting] = useState<number | null>(null);
  const [reason, setReason] = useState('');
  const [step, setStep] = useState<QuickCheckListingMapping | null>(null);
  const [choice, setChoice] = useState<Record<string, string> | null>(null);

  const ctx = context.data;
  const refused = (error: unknown) => setProblem(error instanceof ApiError ? error.code : 'other');
  const body = () => ({ data: text, marketplace: marketplace || ctx?.marketplace, productType: productType ?? ctx?.productType ?? '', ...(choice ? { mapping: choice } : {}) });
  /** What the person chose, as the form of the server wants it: {@code col.<i>} and {@code sep.<target>}. */
  const chosen = (from: QuickCheckListingMapping) => ({
    ...Object.fromEntries(from.columns.map(column => ['col.' + column.index, column.target])),
    ...Object.fromEntries(from.choices.map(item => ['sep.' + item.target, item.separator])),
  });
  const openStep = async (mapping?: Record<string, string>) => {
    const answer = await post<QuickCheckListingMapping>('/check/listings/mapping', { data: text, marketplace: marketplace || ctx?.marketplace, ...(mapping ? { mapping } : {}) }, csrf);
    setStep(answer);
    setChoice(current => current ?? chosen(answer));
  };
  const columnsRefused = (error: unknown) => {
    if (error instanceof ApiError && (error.code === 'columns' || error.code === 'mapping')) {
      setProblem(error.code === 'mapping' ? 'mapping' : '');
      openStep(error.code === 'mapping' ? choice ?? undefined : undefined).catch(refused);
    } else refused(error);
  };


  const run = useMutation({
    mutationFn: () => post<QuickCheckListingScan>('/check/listings/scan', body(), csrf),
    onMutate: () => { setProblem(''); setShown(null); setAiState(null); },
    onSuccess: answer => { setStep(null); setScan(answer); setRows(answer.rows); setOpen(answer.rows.find(row => row.findings.length > 0)?.index ?? null); },
    onError: columnsRefused,
  });
  const fixAll = useMutation({
    mutationFn: () => post<{ changed: number; rows: QuickCheckListingRow[] }>('/check/listings/fix-all-certain', body(), csrf),
    onMutate: () => { setProblem(''); setShown(null); setAiState(null); },
    onSuccess: answer => { setRows(answer.rows); setScan(current => current && { ...current, id: '' }); setNotice(fill(t('app.check.lfixall.done'), answer.changed)); },
    onError: refused,
  });
  const rewrite = useMutation({
    mutationFn: ({ id, row }: { id: string; row: number }) => post<QuickCheckListingRow["fixes"]>('/check/listings/rewrite', { id, row }, csrf),
    onMutate: ({ row }) => { setAiState({ row, text: t('app.ai.pending') }); setShown(null); },
    onSuccess: (fixes, { row }) => {
      setRows(current => current.map(item => item.index === row
        ? { ...item, fixes: [...item.fixes.filter(fix => fix.action !== 'REWRITE'), ...fixes] } : item));
      setAiState({ row, text: t('app.ai.done') });
    },
    onError: (error, { row }) => {
      const code = error instanceof ApiError ? error.code : '';
      const text = code === 'ai-limit' ? t('app.ai.limit')
        : code === 'ai-insufficient' ? t('app.ai.insufficient')
        : code === 'ai-disabled' ? t('app.ai.disabled') : t('app.ai.unavailable');
      setAiState({ row, text });
    },
  });
  const preview = useMutation({
    mutationFn: (pick: { row: number; fix: string }) => post<QuickCheckListingPreview>('/check/listings/preview-fix', { id: scan?.id, row: pick.row, fixCode: pick.fix }, csrf)
      .then(data => ({ ...pick, preview: data, applied: null }) as Shown),
    onMutate: () => setProblem(''),
    onSuccess: setShown,
    onError: refused,
  });
  const apply = useMutation({
    mutationFn: (pick: Shown) => post<QuickCheckListingApplied>('/check/listings/apply-fix', { id: scan?.id, row: pick.row, fixCode: pick.fix }, csrf)
      .then(data => ({ ...pick, applied: data })),
    onSuccess: setShown,
    onError: refused,
  });
  const report = useMutation({
    mutationFn: (position: number) => post<{ saved: boolean }>(`/check/listings/${scan?.id}/report`, { position, reason }, csrf),
    onSuccess: () => { setReporting(null); setReason(''); setNotice(t('app.check.report.done')); },
    onError: error => setNotice(t(errorKeys[error instanceof ApiError ? error.code : ''] ?? 'app.check.error.other')),
  });

  const readFile = async (file: File | undefined) => {
    if (!file) return;
    if (file.size > MAX_FILE) { setProblem('size'); return; }
    setProblem('');
    setFileName(file.name);
    setText(await file.text());
  };
  const useSample = async () => {
    try {
      const sample = await request<Envelope<{ data: string; marketplace: string; productType: string }>>('/check/listings/sample').then(answer => answer.data);
      setText(sample.data);
      setMarketplace(sample.marketplace);
      setProductType(sample.productType);
      setFileName('');
    } catch (error) { refused(error); }
  };
  const save = async (format: string, part: string) => {
    try {
      const response = await send(`/check/listings/export?${new URLSearchParams({ format, part })}`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ id: scan?.id }),
      }, csrf);
      const name = /filename="([^"]+)"/.exec(response.headers.get('Content-Disposition') ?? '')?.[1] ?? `listing-${part}.${format}`;
      const address = URL.createObjectURL(await response.blob());
      const link = document.createElement('a');
      link.href = address;
      link.download = name;
      link.click();
      URL.revokeObjectURL(address);
    } catch (error) { refused(error); }
  };

  if (context.error && !ctx) {
    return <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void context.refetch(); } }} />;
  }
  if (!ctx) return <Skeleton label={t('app.web.loading')} />;

  const stored = scan != null && scan.id !== '';
  const busy = run.isPending || fixAll.isPending || rewrite.isPending;
  const certain = rows.some(row => row.fixes.some(fix => fix.action !== 'REWRITE'));

  const openList = (title: string, findings: QuickCheckListingPreview['remaining']) => findings.length > 0 && <>
    <p className="m-0 font-semibold">{title}</p>
    <ul className="m-0 grid gap-1 pl-4">{findings.map((finding, index) =>
      <li key={index}>{levelWord(finding.level, t)} · {finding.field && `${finding.field} · `}{finding.message}{finding.evidence && ` (${finding.evidence})`}</li>)}</ul>
  </>;

  const detail = (row: QuickCheckListingRow) => <div className="grid gap-3 border-t border-border p-3">
    {row.findings.map((finding, index) => <div key={index} className="grid gap-1">
      <p className="m-0"><strong>{levelWord(finding.level, t)}</strong> · {finding.field && `${finding.field} · `}{finding.message}</p>
      {(finding.evidence || finding.explanation) && <details>
        <summary>{t(finding.explanation ? 'app.ai.explain' : 'app.ai.evidence')}</summary>
        {finding.evidence && <p className="m-0 text-ink-muted">{finding.evidence}</p>}
        {finding.explanation && <p className="m-0 text-ink-muted">{finding.explanation}
          {finding.explanationUrl && <> · <a href={finding.explanationUrl} target="_blank" rel="noreferrer noopener">{t('app.check.lmore')}</a></>}</p>}
      </details>}
      {stored && finding.position >= 0 && <span><ActionButton kind="text" action={{ label: t('app.check.report'), run: () => { setReporting(finding.position); setReason(''); } }} /></span>}
      {reporting === finding.position && <form className="flex flex-wrap items-end gap-2" onSubmit={event => { event.preventDefault(); report.mutate(finding.position); }}>
        <label className="grid min-w-48 flex-1 gap-1">{fill(t('app.check.report.reason'), finding.message)}
          <input className={field} value={reason} maxLength={200} required onChange={event => setReason(event.target.value)} />
        </label>
        <button type="submit" className={button} disabled={report.isPending || reason.trim() === ''}>{t('app.check.report.send')}</button>
      </form>}
    </div>)}
    {scan?.id && row.findings.length > 0 && (ctx.rewriteEnabled
      ? <span><button type="button" className={button} disabled={busy || preview.isPending || apply.isPending}
        onClick={() => rewrite.mutate({ id: scan.id, row: row.index })}>{t('app.ai.rewrite')}</button></span>
      : <p className="m-0 text-ink-muted">{t('app.ai.disabled')}</p>)}
    {aiState?.row === row.index && <p role="status" className="m-0">{aiState.text}</p>}
    {row.fixes.map(fix => <div key={fix.code} className="grid gap-1 rounded-md border border-border p-2">
      <p className="m-0">{fix.description}</p>
      <p className="m-0 text-ink-muted"><span>{fix.field}: </span><del>{fix.before}</del> <ins>{fix.after}</ins></p>
      {stored && <span><ActionButton action={{ label: t(fix.action === 'REWRITE' ? 'app.ai.recheck' : 'app.check.lfix.preview'), run: () => preview.mutate({ row: row.index, fix: fix.code }) }} /></span>}
      {shown && shown.row === row.index && shown.fix === fix.code && <div className="grid gap-2" role="group" aria-label={t('app.check.lfix.result')}>
        <p className="m-0">{levelWord(shown.preview.levelBefore, t)} → {levelWord((shown.applied ?? shown.preview).levelAfter, t)}</p>
        <ul className="m-0 grid gap-1 pl-4">{changes((shown.preview.before ?? {}) as Record_, (shown.applied?.after ?? shown.preview.after) as Record_).map(item =>
          <li key={item.key}>{item.key}: <del>{item.before}</del> <ins>{item.after}</ins></li>)}</ul>
        {openList(t('app.check.lfix.resolved'), shown.preview.resolved)}
        {openList(t('app.check.lfix.remaining'), shown.preview.remaining)}
        {shown.preview.newWords.length > 0 && <p className="m-0">{fill(t('app.check.lfix.newwords'), shown.preview.newWords.join(', '))}</p>}
        {shown.preview.verification === 'TRADEMARK_NOT_CHECKED' && <p className="m-0 text-danger">{t('app.check.lfix.nomarks')}</p>}
        {shown.preview.verification === 'VARIATIONS_NOT_CHECKED' && <p className="m-0 text-danger">{t('app.check.lfix.novariations')}</p>}
        <p className="m-0 text-ink-muted">{t('app.check.lfix.textonly')}</p>
        {shown.applied
          ? <p className="m-0 text-ink-muted" role="status">{t('app.check.lfix.applied')}</p>
          : <span><button type="button" className="primary" disabled={apply.isPending} onClick={() => apply.mutate(shown)}>{t('app.check.lfix.apply')}</button></span>}
      </div>}
    </div>)}
  </div>;

  return <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]" aria-busy={busy}>
    <form className="grid min-w-0 content-start gap-3" onSubmit={event => { event.preventDefault(); if (text.trim() !== '') run.mutate(); }}>
      <h2 className="m-0">{t('app.check.ltitle')}</h2>
      <p className="m-0 text-ink-muted">{fill(t('app.check.lhint'), ctx.maxRows)}</p>
      <label className="grid gap-1">{t('app.check.llabel')}
        <textarea className={`${field} min-h-48 font-mono`} value={text} spellCheck={false} onChange={event => { setText(event.target.value); setFileName(''); setStep(null); setChoice(null); }}
          onDragOver={event => event.preventDefault()} onDrop={event => { event.preventDefault(); void readFile(event.dataTransfer.files[0]); }} />
      </label>
      <label className="grid gap-1">{t('app.check.lfile')}
        <input type="file" accept=".csv,.tsv,.txt,text/csv,text/tab-separated-values,text/plain" className={field}
          onChange={event => { void readFile(event.target.files?.[0]); event.target.value = ''; }} />
      </label>
      {fileName && <p className="m-0 text-ink-muted">{fill(t('app.check.file.read'), fileName)}</p>}
      <span><ActionButton kind="text" action={{ label: t('app.check.lsample'), run: () => { void useSample(); } }} /></span>
      <label className="grid gap-1">{t('app.check.field.type')}
        <select className={field} value={productType ?? ctx.productType} onChange={event => setProductType(event.target.value)}>
          {ctx.productTypes.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
      <label className="grid gap-1">{t('app.check.field.marketplace')}
        <select className={field} value={marketplace || ctx.marketplace} onChange={event => setMarketplace(event.target.value)}>
          {ctx.marketplaces.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
      {step && <fieldset className="grid gap-2 rounded-md border border-border p-3"><legend>{t('app.check.map.title')}</legend>
        <p className="m-0 text-ink-muted">{fill(t('app.check.map.intro'), step.rows, step.columns.length)}</p>
        {step.problems.map(item => <p key={item} className="m-0 text-danger" role="alert">{item}</p>)}
        {step.columns.map(column => <label key={column.index} className="grid gap-1">
          <span>{column.letter} · {column.label}{column.samples.length > 0 && <span className="text-ink-muted"> ({column.samples.join(' · ')})</span>}</span>
          <select className={field} value={choice?.['col.' + column.index] ?? column.target} onChange={event => setChoice(current => ({ ...(current ?? {}), ['col.' + column.index]: event.target.value }))}>
            <option value="">{t('app.check.map.skip')}</option>
            {step.targets.map(target => <option key={target.key} value={target.key}>{target.label}</option>)}
          </select>
        </label>)}
        {step.choices.map(item => <label key={item.target} className="grid gap-1">{fill(t('app.check.map.separator'), item.label)}
          <select className={field} value={choice?.['sep.' + item.target] ?? item.separator} onChange={event => setChoice(current => ({ ...(current ?? {}), ['sep.' + item.target]: event.target.value }))}>
            {step.separators.map(separator => <option key={separator.key} value={separator.key}>{separator.label}</option>)}
          </select>
        </label>)}
      </fieldset>}
      {problem && <p className="m-0 text-danger" role="alert">{t(errorKeys[problem] ?? 'app.check.error.other')}</p>}
      <div><button type="submit" className="primary" data-primary="true" disabled={text.trim() === '' || busy}>
        {run.isPending ? t('app.check.run.busy') : t(step ? 'app.check.map.run' : 'app.check.lrun')}
      </button></div>
    </form>
    <div className="min-w-0 grid content-start gap-3">
      {notice && <Toast message={notice} dismiss={{ label: t('app.web.close'), run: () => setNotice('') }} />}
      {scan
        ? <>
          <p className="m-0" role="status">{fill(t('app.check.lcounts'), rows.filter(row => row.level === 'BLOCKED').length, rows.filter(row => row.level === 'WARNING').length,
            rows.filter(row => row.level === 'READY').length, rows.filter(row => row.level !== 'BLOCKED' && row.level !== 'WARNING' && row.level !== 'READY').length)}</p>
          {scan.estimate.findings > 0 && <p className="m-0 text-ink-muted">{fill(t('app.check.lestimate'), scan.estimate.findings, scan.estimate.minutes)}</p>}
          <div className="flex flex-wrap items-center gap-2">
            {certain && <ActionButton action={{ label: t('app.check.lfixall'), run: () => fixAll.mutate() }} />}
            {stored && <ActionButton action={{ label: t('app.check.lexport.clean'), run: () => { void save('csv', 'clean'); } }} />}
            {stored && <ActionButton action={{ label: t('app.check.lexport.held'), run: () => { void save('csv', 'held'); } }} />}
          </div>
          {!stored && <p className="m-0 text-ink-muted">{t('app.check.lfixall.note')}</p>}
          <ul className="m-0 grid list-none gap-2 p-0">{rows.map(row => <li key={row.index} className="rounded-md border border-border">
            <button type="button" className="flex w-full flex-wrap justify-between gap-2 p-3 text-left" aria-expanded={open === row.index}
              onClick={() => setOpen(open === row.index ? null : row.index)}>
              <span>{fill(t('app.check.lrow'), row.line)}</span>
              <span>{levelWord(row.level, t)}{row.findings.length > 0 && ` · ${fill(t('app.check.lfindings'), row.findings.length)}`}</span>
            </button>
            {open === row.index && detail(row)}
          </li>)}</ul>
        </>
        : <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4"><h2>{t('app.check.waiting')}</h2><p>{t('app.check.lwaiting.detail')}</p></section>}
      <details className="rounded-md border border-border p-3">
        <summary className="cursor-pointer font-semibold">{t('app.check.explain.title')}</summary>
        <div className="grid gap-2 pt-2">
          <h3 className="m-0">{t('app.check.explain.ok.heading')}</h3>
          <p className="m-0">{t('app.check.explain.ok.text')}</p>
          <p className="m-0">{t('app.check.explain.content')}</p>
          <h3 className="m-0">{t('app.check.explain.trademark.heading')}</h3>
          {ctx.disclaimerNote && <p className="m-0">{ctx.disclaimerNote}</p>}
          <p className="m-0">{ctx.disclaimerNote && <>{t('app.check.explain.original')} </>}{ctx.disclaimer}</p>
          <h3 className="m-0">{t('app.check.explain.readiness.heading')}</h3>
          <p className="m-0">{t('app.check.explain.readiness.text')}</p>
        </div>
      </details>
    </div>
  </div>;
}
