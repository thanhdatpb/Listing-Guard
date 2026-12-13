import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { ListingChildren, ListingChildrenAnswer, ListingChildrenBody, ListingChildrenPlan, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, get, post } from '../shared';
import '../files.css';
import './listing.css';

type Step = 1 | 2 | 3;

/**
 * Adding children to a set, in the three steps of the Console: a child to copy, the column that tells the new children apart with its values (one on each
 * line) and a preview with the SKU, the title and the test of each child. Nothing is written before "Tạo": the server makes the plan again, under the lock of
 * the account, and writes only the number of children the person saw.
 */
export default function ChildrenScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const navigate = useNavigate();
  const [step, setStep] = useState<Step>(1);
  const [sample, setSample] = useState('');
  const [column, setColumn] = useState('');
  const [pasted, setPasted] = useState('');
  const [title, setTitle] = useState('');
  const [skus, setSkus] = useState<Record<string, string>>({});
  const [plan, setPlan] = useState<ListingChildrenPlan | null>(null);
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const view = useQuery({
    queryKey: ['listing', 'children', id, sample],
    queryFn: ({ signal }) => get<ListingChildren>('/listings/' + encodeURIComponent(id) + '/children' + (sample ? '?sample=' + encodeURIComponent(sample) : ''), signal),
    // the sample on the screen is the one that was asked for: a child added meanwhile does not change it under the person
    refetchOnWindowFocus: false,
    retry: false,
  });
  const body = (test: boolean, confirm = 0): ListingChildrenBody => ({ sample: view.data?.sample.id ?? sample, column, pasted, title, skus, test, confirm });
  const planned = useMutation({
    mutationFn: (test: boolean) => post<ListingChildrenPlan>('/listings/' + encodeURIComponent(id) + '/children/plan', body(test), csrf),
    onSuccess: (result, test) => {
      // a refusal or a limit keeps the plan the person has: only what the server could work out replaces it
      if (result.outcome === 'PLAN') setPlan(result);
      setSaid(result.outcome === 'PLAN' ? null : { text: result.notice, error: true });
      // the preview is shown when there is a child to show; else the person stays with the values and reads what is wrong
      if (test && result.outcome === 'PLAN' && result.children.length > 0) setStep(3);
    },
    onError: () => setSaid({ text: t('app.listing.edit.failed'), error: true }),
  });
  const created = useMutation({
    mutationFn: (confirm: number) => post<ListingChildrenAnswer>('/listings/' + encodeURIComponent(id) + '/children', body(false, confirm), csrf),
    onSuccess: result => {
      if (result.outcome === 'DONE') {
        navigate({ pathname: '/listings/' + id, search: result.focus ? '?row=' + result.focus : '' }, { state: { notice: result.notice } });
        return;
      }
      setSaid({ text: result.notice, error: true });
    },
    onError: () => setSaid({ text: t('app.listing.edit.failed'), error: true }),
  });

  const back = <Link to={'/listings/' + id}>{t('app.customize.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.children.title')}</h1><section className="state"><p>{t('app.listing.missing')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.listing.back')}</Link></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const page = view.data;
  if (!page) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const busy = planned.isPending || created.isPending;
  const counts = plan?.outcome === 'PLAN' ? plan.counts : null;
  const labels = [t('app.children.step.sample'), t('app.children.step.values'), t('app.children.step.preview')];
  // a value of step 2 changed: what the lines came to is not what the person sees any more
  const edit = (set: (value: string) => void) => (value: string) => {
    set(value);
    setPlan(null);
  };
  const toValues = (event: FormEvent) => {
    event.preventDefault();
    setSaid(null);
    setStep(2);
  };
  const count = (event: FormEvent) => {
    event.preventDefault();
    planned.mutate(false);
  };
  const ready = column !== '' && pasted.trim() !== '';

  return <div className="files listing" aria-busy={view.isFetching}>
    {back}
    <header className="listing-head">
      <h1>{t('app.children.title')}</h1>
      <p className="files-note">{page.sku}</p>
    </header>
    <ol className="listing-steps" aria-label={t('app.children.steps')}>
      {labels.map((label, index) => <li key={label} aria-current={step === index + 1 ? 'step' : undefined}>{label}</li>)}
    </ol>
    {said && <p role="alert" className="files-error">{said.text}</p>}

    {step === 1 && <form className="files-card" onSubmit={toValues} aria-label={t('app.children.step.sample')}>
      <h2>{t('app.children.step.sample')}</h2>
      <p className="files-note">{t('app.children.sample.hint')}</p>
      <label>{t('app.children.sample.label')}
        <select className={field} value={page.sample.id} onChange={event => { setSample(event.target.value); setColumn(''); setPlan(null); }}>
          {page.samples.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
        </select>
      </label>
      <div className="files-scroll" tabIndex={0} role="region" aria-label={fill(t('app.children.sample.caption'), page.sample.sku)}>
        <table>
          <thead><tr><th scope="col">{t('app.children.sample.column')}</th><th scope="col">{t('app.children.sample.value')}</th></tr></thead>
          <tbody>{page.sample.cells.map(cell => <tr key={cell.header}><th scope="row">{cell.header}</th><td>{cell.value}</td></tr>)}</tbody>
        </table>
      </div>
      <div className="files-actions"><button type="submit" className={button} data-primary="true">{t('app.children.next')}</button></div>
    </form>}

    {step === 2 && <form className="files-card" onSubmit={count} aria-label={t('app.children.step.values')}>
      <h2>{t('app.children.step.values')}</h2>
      <p className="files-note">{t('app.children.values.hint')}</p>
      <label>{t('app.children.column.label')}
        <select className={field} value={column} onChange={event => edit(setColumn)(event.target.value)}>
          <option value="">{t('app.children.column.choose')}</option>
          {page.columns.map(item => <option key={item.key} value={item.key}>{item.header + (item.sampleValue ? ' (' + Array.from(item.sampleValue).slice(0, 24).join('') + ')' : '')}</option>)}
        </select>
      </label>
      <label>{t('app.children.pasted.label')}
        <textarea className={field} rows={10} autoComplete="off" value={pasted} onChange={event => edit(setPasted)(event.target.value)} />
        <span className="files-note">{t('app.children.pasted.hint')}</span>
      </label>
      <label>{t('app.children.title.label')}
        <input className={field} value={title} autoComplete="off" placeholder="{base} - {color}" onChange={event => edit(setTitle)(event.target.value)} />
        <span className="files-note">{t('app.children.title.hint')}</span>
      </label>
      <div className="listing-counts" aria-live="polite">
        {counts ? <>
          <ul className="listing-choices" aria-label={t('app.children.counts.aria')}>
            <li><span className="listing-chip">{fill(t('app.children.counts.usable'), counts.usable)}</span></li>
            {counts.existing > 0 && <li><span className="listing-chip">{fill(t('app.children.counts.existing'), counts.existing)}</span></li>}
            {counts.repeated > 0 && <li><span className="listing-chip">{fill(t('app.children.counts.repeated'), counts.repeated)}</span></li>}
            {counts.blank > 0 && <li><span className="listing-chip">{fill(t('app.children.counts.blank'), counts.blank)}</span></li>}
          </ul>
          {plan && plan.problems.length > 0 && <ul className="files-warn">{plan.problems.map(problem => <li key={problem}>{problem}</li>)}</ul>}
          {plan && plan.titleProblems.length > 0 && <ul className="files-warn">{plan.titleProblems.map(problem => <li key={problem}>{problem}</li>)}</ul>}
        </> : <p className="files-note">{t('app.children.counts.none')}</p>}
        <p className="files-note">{fill(t('app.children.room'), page.have, page.max)}</p>
      </div>
      <div className="files-actions">
        <button type="button" className={button} onClick={() => setStep(1)}>{t('app.children.back')}</button>
        <button type="submit" className={button} disabled={busy || !ready}>{t('app.children.count')}</button>
        <button type="button" className={button} data-primary="true" disabled={busy || !ready} onClick={() => planned.mutate(true)}>{t('app.children.preview')}</button>
      </div>
    </form>}

    {step === 3 && plan?.outcome === 'PLAN' && <section className="files-card" aria-label={t('app.children.step.preview')}>
      <h2>{t('app.children.step.preview')}</h2>
      <p className="files-note">{fill(t('app.children.preview.hint'), plan.children.length)}</p>
      {!plan.patternSkus && <p className="files-note">{t('app.children.nopattern')}</p>}
      {plan.problems.length > 0 && <ul className="files-warn">{plan.problems.map(problem => <li key={problem}>{problem}</li>)}</ul>}
      {plan.titleProblems.length > 0 && <ul className="files-warn">{plan.titleProblems.map(problem => <li key={problem}>{problem}</li>)}</ul>}
      <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.children.preview.caption')}>
        <table>
          <thead><tr>
            <th scope="col">{t('app.children.col.sku')}</th><th scope="col">{t('app.children.col.value')}</th>
            <th scope="col">{t('app.children.col.title')}</th><th scope="col">{t('app.children.col.check')}</th>
          </tr></thead>
          <tbody>{plan.children.map(child => <tr key={child.index}>
            <td>
              <input className={field} autoComplete="off" value={skus[String(child.index)] ?? child.sku} aria-label={fill(t('app.children.sku.aria'), child.value)}
                onChange={event => setSkus(current => ({ ...current, [String(child.index)]: event.target.value }))} />
              {child.fromPattern && skus[String(child.index)] === undefined && <span className="listing-chip">{t('app.children.pattern')}</span>}
              {child.problems.length > 0 && <ul className="files-warn">{child.problems.map(problem => <li key={problem}>{problem}</li>)}</ul>}
            </td>
            <td>{child.value}</td>
            <td>{child.title}</td>
            <td>{child.check === 'OK' ? fill(t('app.children.findings'), child.findings) : child.check === 'INVALID' ? t('app.children.invalid') : t('app.children.nocheck')}</td>
          </tr>)}</tbody>
        </table>
      </div>
      <p className="files-note">{t('app.children.nowrite')}</p>
      <div className="files-actions">
        <button type="button" className={button} onClick={() => setStep(2)}>{t('app.children.back')}</button>
        <button type="button" className={button} disabled={busy} onClick={() => planned.mutate(true)}>{t('app.children.recheck')}</button>
        <button type="button" className={button} data-primary="true" disabled={busy || !plan.canCreate} onClick={() => created.mutate(plan.children.length)}>
          {fill(t('app.children.create'), plan.children.length)}</button>
      </div>
    </section>}
  </div>;
}
