import { useMutation, useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ImportChoice, ImportDone, ImportMapping, ImportPlan, ImportSheet, ImportStage, ImportStart, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, post } from '../shared';
import type { Envelope } from '../shared';
import '../files.css';
import './import.css';

type Choice = Partial<ImportChoice>;
type Step =
  | { name: 'file' }
  | { name: 'sheet'; sheet: ImportSheet }
  | { name: 'columns'; sheet: ImportSheet; mapping: ImportMapping }
  | { name: 'preview'; sheet: ImportSheet; mapping: ImportMapping; plan: ImportPlan }
  | { name: 'done'; done: ImportDone };

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const stepKeys = {
  file: 'app.import.step.file', sheet: 'app.import.step.sheet', columns: 'app.import.step.columns', preview: 'app.import.step.preview',
} as const;
const order = ['file', 'sheet', 'columns', 'preview'] as const;

function Steps({ current, template, t }: { current: string; template: boolean; t: Translate }) {
  return <ol className="files-steps" aria-label={t('app.import.steps')}>
    {order.map((name, index) => <li key={name} aria-current={name === current ? 'step' : undefined}
      data-complete={index < order.indexOf(current as typeof order[number]) || undefined}>
      {template && name === 'preview' ? t('app.import.step.save') : t(stepKeys[name])}
    </li>)}
  </ol>;
}

/** The rows of a file that cannot be written, or that are written with a warning. */
function Issues({ title, rows, more, tone, t }: { title: string; rows: ImportPlan['issues']; more: number; tone: 'error' | 'warning'; t: Translate }) {
  if (rows.length === 0) return null;
  return <section className={'files-card import-issues import-issues-' + tone}>
    <h2>{title}</h2>
    <table className="files-cards" aria-label={title}>
      <thead><tr><th scope="col">{t('app.import.line')}</th><th scope="col">{t('app.import.sku')}</th><th scope="col">{t('app.import.problem')}</th></tr></thead>
      <tbody>{rows.map((row, index) => <tr key={index}>
        <td data-label={t('app.import.line')}>{row.line}</td>
        <td data-label={t('app.import.sku')}>{row.sku}</td>
        <td data-label={t('app.import.problem')}>{row.text}</td>
      </tr>)}</tbody>
    </table>
    {more > 0 && <p className="files-note">{fill(t('app.import.more'), more)}</p>}
  </section>;
}

/** The wizard of an import (ADR-059): the server keeps only the file, every step sends the choices again and says what they mean. */
export default function Import({ t, csrf }: { t: Translate; csrf: string }) {
  const [params, setParams] = useSearchParams();
  const project = params.get('project') ?? '';
  const mode = params.get('mode') === 'template' ? 'template' : 'import';
  const template = mode === 'template';
  const start = useQuery({
    queryKey: ['import', mode, project],
    queryFn: ({ signal }) => request<Envelope<ImportStart>>('/import?' + new URLSearchParams({ mode, project }), { signal }).then(body => body.data),
    retry: false,
  });
  const [step, setStep] = useState<Step>({ name: 'file' });
  const [choice, setChoice] = useState<Choice>({});
  const [file, setFile] = useState<File | null>(null);
  const [text, setText] = useState('');
  const [problem, setProblem] = useState('');
  const heading = useRef<HTMLHeadingElement>(null);
  const shown = useRef<Step['name']>('file');

  // a new step is announced by moving to the title of the screen, not on the first visit
  useEffect(() => {
    if (shown.current !== step.name) heading.current?.focus();
    shown.current = step.name;
  }, [step.name]);

  const failed = (error: unknown) => {
    if (error instanceof ApiError && error.code === 'stage.expired') setStep({ name: 'file' });
    setProblem(error instanceof ApiError && error.detail ? error.detail : t('app.web.failed'));
  };
  const go = (next: Step) => {
    setProblem('');
    setStep(next);
  };

  const readSheet = useMutation({
    mutationFn: (next: Choice) => post<ImportSheet>('/import/sheet', next, csrf),
    onSuccess: (sheet, sent) => {
      setChoice({ ...sent, sheet: sheet.sheet, fieldRow: sheet.fieldRow, firstDataRow: sheet.firstDataRow, skuColumn: sheet.skuColumn < 0 ? undefined : sheet.skuColumn });
      go({ name: 'sheet', sheet });
    },
    onError: failed,
  });
  const upload = useMutation({
    mutationFn: async (first: Choice) => {
      const form = new FormData();
      form.set('mode', mode);
      form.set('account', first.account!);
      form.set('kind', first.kind!);
      if (file) form.set('file', file);
      else form.set('text', text);
      const answer = await request<Envelope<ImportStage>>('/import/files', { method: 'POST', body: form }, csrf);
      return { ...first, stage: answer.data.stage };
    },
    onSuccess: next => {
      setChoice(next);
      readSheet.mutate(next);
    },
    onError: failed,
  });
  const readColumns = useMutation({
    mutationFn: async (sheet: ImportSheet) => ({ sheet, mapping: await post<ImportMapping>('/import/mapping', choice, csrf) }),
    onSuccess: ({ sheet, mapping }) => {
      setChoice({
        ...choice,
        columns: Object.fromEntries(mapping.rows.map(row => [row.index, row.target])),
        separators: Object.fromEntries(mapping.separators.map(item => [item.target, item.chosen])),
      });
      go({ name: 'columns', sheet, mapping });
    },
    onError: failed,
  });
  const preview = useMutation({
    mutationFn: async (from: { sheet: ImportSheet; mapping: ImportMapping }) => ({ from, plan: await post<ImportPlan>('/import/preview', choice, csrf) }),
    onSuccess: ({ from, plan }) => {
      setChoice({ ...choice, overwriteLines: plan.edited.filter(row => row.overwrite).map(row => row.line), overwriteGroups: [] });
      go({ name: 'preview', ...from, plan });
    },
    onError: failed,
  });
  const write = useMutation({
    mutationFn: () => post<ImportDone>(template ? '/import/template' : '/import/commit', choice, csrf),
    onSuccess: done => go({ name: 'done', done }),
    onError: failed,
  });
  const busy = upload.isPending || readSheet.isPending || readColumns.isPending || preview.isPending || write.isPending;

  const again = () => {
    setChoice({});
    setFile(null);
    setText('');
    go({ name: 'file' });
  };
  const cancel = () => {
    // the file of this person is thrown away; when that fails it goes with the others that expired
    if (choice.stage) void request<void>('/import/files/' + choice.stage, { method: 'DELETE' }, csrf).catch(() => undefined);
    again();
  };

  const title = <h1 ref={heading} tabIndex={-1}>{template ? t('app.import.template.page') : t('app.import.page')}</h1>;
  if (start.error instanceof ApiError && (start.error.status === 403 || start.error.status === 404)) {
    return <>{title}<section className="state"><p>{t('app.import.forbidden')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.import.listings')}</Link></section></>;
  }
  if (start.error && !start.data) {
    return <>{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void start.refetch(); } }} /></>;
  }
  const data = start.data;
  if (!data) return <>{title}<Skeleton label={t('app.web.loading')} /></>;
  if (data.accounts.length === 0) {
    return <>{title}<section className="state"><h2>{t('app.import.noaccounts')}</h2><p>{t('app.import.noaccounts.detail')}</p>
      <a className="primary" data-primary="true" href="/console/workspace/accounts">{t('app.import.accounts.open')}</a></section></>;
  }

  const account = choice.account ?? data.accounts.find(item => item.code === params.get('account'))?.code ?? data.accounts[0].code;
  const kind = choice.kind ?? data.kinds[0].code;
  const status = choice.status ?? data.statuses[0].code;
  const owner = choice.owner ?? (data.chooseOwner ? data.me : '');
  const set = (part: Choice) => setChoice(current => ({ ...current, ...part }));

  const submitFile = (event: FormEvent) => {
    event.preventDefault();
    if (!file && text.trim() === '') {
      setProblem(t('app.import.required'));
      return;
    }
    setProblem('');
    upload.mutate({ mode, account, kind, status: template ? undefined : status, owner: !template && data.chooseOwner && owner ? owner : undefined });
  };

  return <div className="files import-workspace" aria-busy={busy}>
    {title}
    <Link className="import-back" to="/listings">{t('app.import.listings')}</Link>
    {step.name !== 'done' && <Steps current={step.name} template={template} t={t} />}
    {busy && <p className="files-note" role="status">{t('app.web.loading')}</p>}
    {problem && <p className="files-error" role="alert">{problem}</p>}

    {step.name === 'file' && <form className="files-card" onSubmit={submitFile}>
      <p className="files-note">{t('app.import.intro')}</p>
      <Link to={'/import/tracking' + (project ? '?project=' + encodeURIComponent(project) : '')}>{t('app.tracking.page')}</Link>
      {data.canTemplate && <label className="files-check">
        <input type="checkbox" checked={template} onChange={event => {
          const next = new URLSearchParams(params);
          if (event.target.checked) next.set('mode', 'template');
          else next.delete('mode');
          setChoice({});
          setParams(next);
        }} />{t('app.import.template')}
      </label>}
      <div className="files-fields">
        <label className="files-field">{t('app.import.account')}
          <select value={account} onChange={event => set({ account: event.target.value })}>
            {data.accounts.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.import.kind')}
          <select value={kind} onChange={event => set({ kind: event.target.value })}>
            {data.kinds.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
          </select>
        </label>
        {!template && data.chooseOwner && <label className="files-field">{t('app.import.owner')}
          <select value={owner} onChange={event => set({ owner: event.target.value })}>
            {data.owners.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
          </select>
        </label>}
        {!template && <label className="files-field">{t('app.import.status')}
          <select value={status} onChange={event => set({ status: event.target.value })}>
            {data.statuses.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
          </select>
        </label>}
      </div>
      {!template && !data.chooseOwner && <p className="files-note">{t('app.import.owner.self')}</p>}
      <label className="files-field">{t('app.import.file')}
        <input type="file" accept=".xlsx,.xlsm,.tsv,.csv,.txt" aria-describedby="import-file-hint" onChange={event => setFile(event.target.files?.[0] ?? null)} />
      </label>
      <p id="import-file-hint" className="files-note">{fill(t('app.import.file.hint'), data.maxMegabytes, data.maxRows)}</p>
      {!template && <label className="files-field">{t('app.import.paste')}
        <textarea rows={5} value={text} disabled={file !== null} onChange={event => setText(event.target.value)} />
      </label>}
      <div className="files-actions"><button type="submit" className="primary" data-primary="true" disabled={busy}>{t('app.import.next')}</button></div>
    </form>}

    {step.name === 'sheet' && <>
      {step.sheet.macro && <p className="files-warn">{t('app.import.macro')}</p>}
      <form className="files-card" onSubmit={event => { event.preventDefault(); readColumns.mutate(step.sheet); }}>
        <h2>{step.sheet.fileName}</h2>
        <div className="files-fields">
          <label className="files-field">{t('app.import.sheet')}
            <select value={step.sheet.sheet} onChange={event => readSheet.mutate({ ...choice, sheet: event.target.value, fieldRow: undefined, firstDataRow: undefined, skuColumn: undefined })}>
              {step.sheet.sheets.map(name => <option key={name} value={name}>{name}</option>)}
            </select>
          </label>
          <label className="files-field">{t('app.import.fieldrow')}
            <input type="number" min={1} required value={choice.fieldRow ?? ''} onChange={event => set({ fieldRow: event.target.value ? Number(event.target.value) : undefined })}
              onBlur={() => {
                if (choice.fieldRow && choice.fieldRow !== step.sheet.fieldRow) readSheet.mutate({ ...choice, firstDataRow: undefined, skuColumn: undefined });
              }} />
          </label>
          <label className="files-field">{t('app.import.firstdata')}
            <input type="number" min={2} required value={choice.firstDataRow ?? ''} onChange={event => set({ firstDataRow: event.target.value ? Number(event.target.value) : undefined })} />
          </label>
          <label className="files-field">{t('app.import.skucolumn')}
            <select value={choice.skuColumn ?? ''} onChange={event => set({ skuColumn: event.target.value === '' ? undefined : Number(event.target.value) })}>
              <option value="">{t('app.import.skucolumn.none')}</option>
              {step.sheet.columns.map(column => <option key={column.index} value={column.index}>{column.label}</option>)}
            </select>
          </label>
        </div>
        {step.sheet.headerGuessed && !step.sheet.guessConfident && <p className="files-warn">{t('app.import.fieldrow.unsure')}</p>}
        <div className="files-scroll" role="region" aria-label={t('app.import.contents')} tabIndex={0}>
          <table>
            <thead><tr><th scope="col">{t('app.import.line')}</th>{step.sheet.letters.map(letter => <th scope="col" key={letter}>{letter}</th>)}</tr></thead>
            <tbody>{step.sheet.preview.map(row => <tr key={row.number}>
              <th scope="row">{row.number}</th>
              {step.sheet.letters.map((letter, index) => <td key={letter}>{row.cells[index] ?? ''}</td>)}
            </tr>)}</tbody>
          </table>
        </div>
        <div className="files-actions">
          <button type="submit" className="primary" data-primary="true" disabled={busy}>{t('app.import.next')}</button>
          <button type="button" className={button} onClick={cancel}>{t('app.import.cancel')}</button>
        </div>
      </form>
    </>}

    {step.name === 'columns' && <form className="files-card" onSubmit={event => {
      event.preventDefault();
      if (template) write.mutate();
      else preview.mutate({ sheet: step.sheet, mapping: step.mapping });
    }}>
      <h2>{step.mapping.kindLabel}</h2>
      {step.mapping.readOnly && <p className="files-note">{t('app.import.readonly')}</p>}
      {!step.mapping.hasTemplate && !template && <p className="files-note">{t('app.import.first')}</p>}
      <table className="files-cards" aria-label={t('app.import.step.columns')}>
        <thead><tr><th scope="col">{t('app.import.column')}</th><th scope="col">{t('app.import.header')}</th><th scope="col">{t('app.import.target')}</th><th scope="col">{t('app.import.origin')}</th></tr></thead>
        <tbody>{step.mapping.rows.map(row => <tr key={row.index}>
          <td data-label={t('app.import.column')}>{row.letters}</td>
          <td data-label={t('app.import.header')}>{row.header}</td>
          <td data-label={t('app.import.target')}>
            <select aria-label={fill(t('app.import.target.for'), row.header || row.letters)} disabled={step.mapping.readOnly} value={choice.columns?.[row.index] ?? ''}
              onChange={event => set({ columns: { ...choice.columns, [row.index]: event.target.value } })}>
              {step.mapping.targets.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
            </select>
          </td>
          <td data-label={t('app.import.origin')}>{row.origin}</td>
        </tr>)}</tbody>
      </table>
      {step.mapping.separators.length > 0 && <fieldset className="files-fields" disabled={step.mapping.readOnly}>
        <legend>{t('app.import.separators')}</legend>
        {step.mapping.separators.map(item => <label className="files-field" key={item.target}>{item.label}
          <select value={choice.separators?.[item.target] ?? ''} onChange={event => set({ separators: { ...choice.separators, [item.target]: event.target.value } })}>
            {step.mapping.separatorOptions.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>)}
      </fieldset>}
      <div className="files-actions">
        <button type="submit" className="primary" data-primary="true" disabled={busy}>{template ? t('app.import.save') : t('app.import.columns.next')}</button>
        <button type="button" className={button} onClick={() => go({ name: 'sheet', sheet: step.sheet })}>{t('app.import.back')}</button>
        <button type="button" className={button} onClick={cancel}>{t('app.import.cancel')}</button>
      </div>
    </form>}

    {step.name === 'preview' && <>
      <section className="files-card import-context" aria-label={t('app.import.step.preview')}>
        <div><span className="files-note">{t('app.import.account')}</span><strong>{data.accounts.find(item => item.code === account)?.label ?? account}</strong></div>
        <div><span className="files-note">{t('app.import.file')}</span><strong>{step.sheet.fileName}</strong></div>
        <div><span className="files-note">{t('app.import.kind')}</span><strong>{step.mapping.kindLabel}</strong></div>
      </section>
      {step.plan.blocking ? <p className="files-error" role="alert">{step.plan.blocking}</p> : <p className="files-note">{step.plan.templateAction}</p>}
      <dl className="files-counts import-summary">
        {([['app.import.rows', step.plan.rows], ['app.import.created', step.plan.created], ['app.import.updated', step.plan.updated],
          ['app.import.unchanged', step.plan.unchanged], ['app.import.errors', step.plan.errors]] as const)
          .map(([key, value]) => <div key={key}><dt>{t(key)}</dt><dd>{value}</dd></div>)}
      </dl>
      {step.plan.notes.length > 0 && <div className="files-warn">{step.plan.notes.map(note => <p className="m-0" key={note}>{note}</p>)}</div>}
      <Issues title={t('app.import.issues')} rows={step.plan.issues} more={step.plan.moreIssues} tone="error" t={t} />
      <Issues title={t('app.import.warnings')} rows={step.plan.warnings} more={step.plan.moreWarnings} tone="warning" t={t} />
      {step.plan.edited.length > 0 && <section className="files-card">
        <h2>{fill(t('app.import.edited'), step.plan.edited.length)}</h2>
        <p className="files-note">{t('app.import.edited.detail')}</p>
        <table className="files-cards" aria-label={t('app.import.edited.table')}>
          <thead><tr><th scope="col">{t('app.import.edited.overwrite')}</th><th scope="col">{t('app.import.line')}</th><th scope="col">{t('app.import.sku')}</th><th scope="col">{t('app.import.edited.how')}</th><th scope="col">{t('app.import.edited.when')}</th></tr></thead>
          <tbody>{step.plan.edited.map(row => <tr key={row.line}>
            <td data-label={t('app.import.edited.overwrite')}>
              <label className="files-check">
                <input type="checkbox" aria-label={fill(t('app.import.edited.row'), row.sku)} checked={choice.overwriteLines?.includes(row.line) ?? false}
                  onChange={event => set({ overwriteLines: toggled(choice.overwriteLines, row.line, event.target.checked) })} />
              </label>
              {row.parentOfOthers && <label className="files-check">
                <input type="checkbox" checked={choice.overwriteGroups?.includes(row.line) ?? false}
                  onChange={event => set({ overwriteGroups: toggled(choice.overwriteGroups, row.line, event.target.checked) })} />{t('app.import.edited.group')}
              </label>}
            </td>
            <td data-label={t('app.import.line')}>{row.line}</td>
            <td data-label={t('app.import.sku')}>{row.sku}</td>
            <td data-label={t('app.import.edited.how')}>{row.change}</td>
            <td data-label={t('app.import.edited.when')}>{row.when}</td>
          </tr>)}</tbody>
        </table>
      </section>}
      {!step.plan.canWrite && <p className="files-note">{t('app.import.nothing')}</p>}
      <div className="files-actions">
        <button type="button" className="primary" data-primary="true" disabled={busy || !step.plan.canWrite} onClick={() => write.mutate()}>{t('app.import.commit')}</button>
        <button type="button" className={button} onClick={() => go({ name: 'columns', sheet: step.sheet, mapping: step.mapping })}>{t('app.import.back')}</button>
        <button type="button" className={button} onClick={cancel}>{t('app.import.cancel')}</button>
      </div>
    </>}

    {step.name === 'done' && <section className="files-card">
      <p role="status">{step.done.message}</p>
      {step.done.warning && <p className="files-warn">{step.done.warning}</p>}
      <div className="files-actions">
        <Link className="primary" data-primary="true" to={'/listings' + (project ? '?' + new URLSearchParams({ project }) : '')}>{t('app.import.listings')}</Link>
        <button type="button" className={button} onClick={again}>{t('app.import.again')}</button>
      </div>
    </section>}
  </div>;
}

function toggled(lines: number[] | undefined, line: number, on: boolean) {
  const others = (lines ?? []).filter(item => item !== line);
  return on ? [...others, line] : others;
}
