import { useMutation, useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { Translate } from '../../api/client';
import type { components } from '../../api/app-api';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, post } from '../shared';
import type { Envelope } from '../shared';
import '../files.css';

type Start = components['schemas']['TrackingStart'];
type Choice = Partial<components['schemas']['TrackingChoice']>;
type Sheet = components['schemas']['TrackingSheetStep'];
type Values = components['schemas']['TrackingValues'];
type Plan = components['schemas']['TrackingPlan'];
type Done = components['schemas']['TrackingDone'];
type Stage = components['schemas']['ImportStage'];
type Step =
  | { name: 'file' }
  | { name: 'columns'; sheet: Sheet }
  | { name: 'values'; sheet: Sheet; values: Values }
  | { name: 'preview'; sheet: Sheet; values: Values; plan: Plan }
  | { name: 'done'; done: Done };

function Summary({ plan, t }: { plan: Plan; t: Translate }) {
  const counts = [['app.tracking.rows', plan.rows], ['app.tracking.created', plan.created], ['app.tracking.updated', plan.updated],
    ['app.tracking.unchanged', plan.unchanged], ['app.tracking.skipped', plan.skipped]] as const;
  return <>
    <dl className="files-counts">{counts.map(([key, value]) => <div key={key}><dt>{t(key)}</dt><dd>{value}</dd></div>)}</dl>
    {(plan.unknownOwners ?? []).length > 0 && <p className="files-warn">{fill(t('app.tracking.owners'), (plan.unknownOwners ?? []).join(', '))}</p>}
    {(plan.ignored ?? []).length > 0 && <p className="files-note">{fill(t('app.tracking.ignored'), (plan.ignored ?? []).join(', '))}</p>}
    {(plan.problems ?? []).length > 0 && <section className="files-card">
      <h2>{t('app.tracking.problems')}</h2>
      <table className="files-cards" aria-label={t('app.tracking.problems')}>
        <thead><tr><th scope="col">{t('app.tracking.line')}</th><th scope="col">SKU</th><th scope="col">{t('app.tracking.problem')}</th></tr></thead>
        <tbody>{(plan.problems ?? []).map((row, index) => <tr key={index}>
          <td data-label={t('app.tracking.line')}>{row.line}</td>
          <td data-label="SKU">{row.sku}</td>
          <td data-label={t('app.tracking.problem')}>{row.text}</td>
        </tr>)}</tbody>
      </table>
      {(plan.moreProblems ?? 0) > 0 && <p className="files-note">{fill(t('app.tracking.problems.more'), plan.moreProblems ?? 0)}</p>}
    </section>}
  </>;
}

/** The import of a listing tracking sheet: the server keeps only the file, every step sends the choices again and says what they mean. */
export default function TrackingImport({ t, csrf }: { t: Translate; csrf: string }) {
  const [params] = useSearchParams();
  const project = params.get('project') ?? '';
  const start = useQuery({
    queryKey: ['tracking-import', project],
    queryFn: ({ signal }) => request<Envelope<Start>>('/tracking-import?' + new URLSearchParams({ project }), { signal }).then(body => body.data),
    retry: false,
  });
  const [step, setStep] = useState<Step>({ name: 'file' });
  const [choice, setChoice] = useState<Choice>({});
  const [file, setFile] = useState<File | null>(null);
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
  const set = (part: Choice) => setChoice(current => ({ ...current, ...part }));

  const readSheet = useMutation({
    mutationFn: (next: Choice) => post<Sheet>('/tracking-import/sheet', next, csrf),
    onSuccess: (sheet, sent) => {
      setChoice({
        ...sent, sheet: sheet.sheet, headerRow: sheet.headerRow,
        columns: Object.fromEntries((sheet.columns ?? []).map(column => [String(column.index), column.target ?? ''])),
      });
      go({ name: 'columns', sheet });
    },
    onError: failed,
  });
  const upload = useMutation({
    mutationFn: async () => {
      const form = new FormData();
      form.set('file', file!);
      const answer = await request<Envelope<Stage>>('/tracking-import/files', { method: 'POST', body: form }, csrf);
      return { project, stage: answer.data.stage, updateContent: false } as Choice;
    },
    onSuccess: next => {
      setChoice(next);
      readSheet.mutate(next);
    },
    onError: failed,
  });
  const preview = useMutation({
    mutationFn: async (from: { sheet: Sheet; values: Values; sent: Choice }) =>
      ({ from, plan: await post<Plan>('/tracking-import/preview', from.sent, csrf) }),
    onSuccess: ({ from, plan }) => go({ name: 'preview', sheet: from.sheet, values: from.values, plan }),
    onError: failed,
  });
  const readValues = useMutation({
    mutationFn: async (sheet: Sheet) => ({ sheet, values: await post<Values>('/tracking-import/values', choice, csrf) }),
    onSuccess: ({ sheet, values }) => {
      const chosen = (target: string) => {
        const column = (values.columns ?? []).find(item => item.target === target);
        return Object.fromEntries((column?.values ?? []).map(value => [value.key ?? '', value.choice ?? '']));
      };
      const sent: Choice = { ...choice, statuses: chosen('STATUS'), lives: chosen('LIVE_STATE') };
      setChoice(sent);
      if ((values.columns ?? []).length > 0) go({ name: 'values', sheet, values });
      else preview.mutate({ sheet, values, sent });
    },
    onError: failed,
  });
  const write = useMutation({
    mutationFn: () => post<Done>('/tracking-import/commit', choice, csrf),
    onSuccess: done => go({ name: 'done', done }),
    onError: failed,
  });
  const busy = upload.isPending || readSheet.isPending || readValues.isPending || preview.isPending || write.isPending;

  const again = () => {
    setChoice({});
    setFile(null);
    go({ name: 'file' });
  };
  const cancel = () => {
    // the file of this person is thrown away; when that fails it goes with the others that expired
    if (choice.stage) void request<void>('/tracking-import/files/' + choice.stage, { method: 'DELETE' }, csrf).catch(() => undefined);
    again();
  };

  const title = <h1 ref={heading} tabIndex={-1}>{t('app.tracking.page')}</h1>;
  if (start.error instanceof ApiError && (start.error.status === 403 || start.error.status === 404)) {
    return <>{title}<section className="state"><p>{t('app.tracking.forbidden')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.tracking.listings')}</Link></section></>;
  }
  if (start.error && !start.data) {
    return <>{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void start.refetch(); } }} /></>;
  }
  const data = start.data;
  if (!data) return <>{title}<Skeleton label={t('app.web.loading')} /></>;
  const accounts = data.accounts ?? [];
  if (accounts.length === 0) return <>{title}<section className="state"><p>{t('app.tracking.noaccounts')}</p></section></>;

  const cancelButton = <button type="button" className={button} onClick={cancel}>{t('app.tracking.cancel')}</button>;
  const nothing = step.name === 'preview' && (step.plan.created ?? 0) + (step.plan.updated ?? 0) === 0;

  return <div className="files" aria-busy={busy}>
    {title}
    <Link to="/listings">{t('app.tracking.listings')}</Link>
    {busy && <p className="files-note" role="status">{t('app.web.loading')}</p>}
    {problem && <p className="files-error" role="alert">{problem}</p>}

    {step.name === 'file' && <form className="files-card" onSubmit={(event: FormEvent) => {
      event.preventDefault();
      setProblem('');
      if (file) upload.mutate();
    }}>
      <p className="files-note">{t('app.tracking.intro')}</p>
      <label className="files-field">{t('app.tracking.file')}
        <input type="file" required accept=".xlsx,.xlsm,.tsv,.csv,.txt" aria-describedby="tracking-file-hint" onChange={event => setFile(event.target.files?.[0] ?? null)} />
      </label>
      <p id="tracking-file-hint" className="files-note">{fill(t('app.tracking.file.hint'), data.maxMegabytes ?? 0, data.maxRows ?? 0)}</p>
      <div className="files-actions"><button type="submit" className="primary" data-primary="true" disabled={busy}>{t('app.tracking.next')}</button></div>
    </form>}

    {step.name === 'columns' && <form className="files-card" onSubmit={event => { event.preventDefault(); readValues.mutate(step.sheet); }}>
      <h2>{step.sheet.fileName}</h2>
      <div className="files-fields">
        <label className="files-field">{t('app.tracking.sheet')}
          <select value={step.sheet.sheet} onChange={event => readSheet.mutate({ ...choice, sheet: event.target.value, headerRow: undefined, columns: undefined })}>
            {(step.sheet.sheets ?? []).map(name => <option key={name} value={name}>{name}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.tracking.header')}
          <input type="number" min={1} required value={choice.headerRow ?? ''} onChange={event => set({ headerRow: event.target.value ? Number(event.target.value) : undefined })}
            onBlur={() => { if (choice.headerRow && choice.headerRow !== step.sheet.headerRow) readSheet.mutate({ ...choice, columns: undefined }); }} />
        </label>
        <label className="files-field">{t('app.tracking.account')}
          <select value={choice.account ?? ''} aria-describedby="tracking-account-hint" onChange={event => set({ account: event.target.value || undefined })}>
            <option value="">{t('app.tracking.account.none')}</option>
            {accounts.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
          </select>
        </label>
      </div>
      <p id="tracking-account-hint" className="files-note">{t('app.tracking.account.hint')}</p>
      <div className="files-scroll" role="region" aria-label={t('app.tracking.preview.table')} tabIndex={0}>
        <table>
          <tbody>{(step.sheet.preview ?? []).map(row => <tr key={row.number}>
            <th scope="row">{row.number}</th>
            {(row.cells ?? []).map((cell, index) => <td key={index}>{cell}</td>)}
          </tr>)}</tbody>
        </table>
      </div>
      <h3>{t('app.tracking.columns')}</h3>
      <table className="files-cards" aria-label={t('app.tracking.columns')}>
        <thead><tr><th scope="col">{t('app.tracking.column')}</th><th scope="col">{t('app.tracking.name')}</th><th scope="col">{t('app.tracking.target')}</th><th scope="col">{t('app.tracking.origin')}</th></tr></thead>
        <tbody>{(step.sheet.columns ?? []).map(column => <tr key={column.index}>
          <td data-label={t('app.tracking.column')}>{column.letters}</td>
          <td data-label={t('app.tracking.name')}>{column.header}</td>
          <td data-label={t('app.tracking.target')}>
            <select aria-label={fill(t('app.tracking.target.for'), column.header ?? '')} value={choice.columns?.[String(column.index)] ?? ''}
              onChange={event => set({ columns: { ...choice.columns, [String(column.index)]: event.target.value } })}>
              {(step.sheet.targets ?? []).map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
            </select>
          </td>
          <td data-label={t('app.tracking.origin')}>{column.origin}</td>
        </tr>)}</tbody>
      </table>
      <label className="files-check">
        <input type="checkbox" checked={choice.updateContent ?? false} onChange={event => set({ updateContent: event.target.checked })} />{t('app.tracking.content')}
      </label>
      <div className="files-actions">
        <button type="submit" className="primary" data-primary="true" disabled={busy}>{t('app.tracking.next')}</button>
        {cancelButton}
      </div>
    </form>}

    {step.name === 'values' && <form className="files-card" onSubmit={event => {
      event.preventDefault();
      preview.mutate({ sheet: step.sheet, values: step.values, sent: choice });
    }}>
      <h2>{t('app.tracking.values')}</h2>
      {(step.values.columns ?? []).map(column => {
        const key = column.target === 'STATUS' ? 'statuses' : 'lives';
        return <fieldset className="files-fields" key={column.target}>
          <legend>{column.label}</legend>
          {(column.values ?? []).map(value => <label className="files-field" key={value.key}>{value.text}
            <select aria-label={fill(t('app.tracking.values.for'), value.text ?? '')} value={choice[key]?.[value.key ?? ''] ?? ''}
              onChange={event => set({ [key]: { ...choice[key], [value.key ?? '']: event.target.value } })}>
              {(column.options ?? []).map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
            </select>
          </label>)}
          {(column.more ?? 0) > 0 && <p className="files-note">{fill(t('app.tracking.values.more'), column.more ?? 0)}</p>}
        </fieldset>;
      })}
      <div className="files-actions">
        <button type="submit" className="primary" data-primary="true" disabled={busy}>{t('app.tracking.check')}</button>
        <button type="button" className={button} onClick={() => go({ name: 'columns', sheet: step.sheet })}>{t('app.tracking.back')}</button>
        {cancelButton}
      </div>
    </form>}

    {step.name === 'preview' && <>
      {(step.values.columns ?? []).length === 0 && <p className="files-note">{t('app.tracking.values.none')}</p>}
      <Summary plan={step.plan} t={t} />
      {nothing && <p className="files-note">{t('app.tracking.nothing')}</p>}
      <div className="files-actions">
        <button type="button" className="primary" data-primary="true" disabled={busy || nothing} onClick={() => write.mutate()}>{t('app.tracking.commit')}</button>
        <button type="button" className={button} onClick={() => go({ name: 'columns', sheet: step.sheet })}>{t('app.tracking.back')}</button>
        {cancelButton}
      </div>
    </>}

    {step.name === 'done' && <>
      <p className="files-note" role="status">{step.done.message}</p>
      {step.done.plan && <Summary plan={step.done.plan} t={t} />}
      <div className="files-actions">
        <Link className="primary" data-primary="true" to="/listings">{t('app.tracking.listings')}</Link>
        <button type="button" className={button} onClick={again}>{t('app.tracking.again')}</button>
      </div>
    </>}
  </div>;
}
