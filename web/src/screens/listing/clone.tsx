import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { ListingCloneBody, ListingMade, ListingClonePreview, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, post } from '../shared';
import '../files.css';
import './listing.css';

type Mode = 'project' | 'pattern' | 'manual';

/**
 * "Nhân bản": listings copied into the same account or another one of the marketplace, as drafts. Nothing is written before "Nhân bản ngay": the preview is made
 * by the server from the same request and says each new SKU, each problem and what is left out. The SKU patterns of the project, a pattern on the old SKU or
 * a SKU typed for each listing make the new SKUs.
 */
export default function CloneScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const ids = (params.get('ids') ?? '').split(',').filter(Boolean);
  const [form, setForm] = useState({ target: '', family: params.get('family') === '1', custom: false, skuMode: '', prefix: '', suffix: '', find: '', replace: '', numberFrom: '', numberWidth: '' });
  const [manual, setManual] = useState<Record<string, string>>({});
  const [map, setMap] = useState<Record<string, string>>({});
  const body = (): ListingCloneBody => ({ ids, ...form, manual, map });
  const [asked, setAsked] = useState<ListingCloneBody>(body);
  const [said, setSaid] = useState<string | null>(null);
  const view = useQuery({
    queryKey: ['listing', 'clone', asked],
    queryFn: () => post<ListingClonePreview>('/listings/clone/preview', asked, csrf),
    refetchOnWindowFocus: false,
    retry: false,
    enabled: ids.length > 0,
    placeholderData: previous => previous,
  });
  const clone = useMutation({
    mutationFn: () => post<ListingMade>('/listings/clone', asked, csrf),
    onSuccess: made => {
      if (made.outcome !== 'DONE') {
        setSaid(made.notice);
        return;
      }
      navigate(made.open ? '/listings/' + made.open : { pathname: '/listings', search: '?account=' + made.account + '&owner=me' }, { state: { notice: made.notice } });
    },
    onError: () => setSaid(t('app.listing.edit.failed')),
  });

  const back = <Link to="/listings">{t('app.listing.back')}</Link>;
  if (ids.length === 0) return <div className="files"><h1>{t('app.clone.title')}</h1><section className="state"><p>{t('app.clone.none')}</p>{back}</section></div>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.clone.title')}</h1><section className="state"><p>{t('app.listing.missing')}</p>{back}</section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const page = view.data;
  if (!page) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const mode: Mode = (form.skuMode || page.skuMode) as Mode;
  const set = (key: keyof typeof form, value: string | boolean) => setForm(current => ({ ...current, [key]: value }));
  const stale = JSON.stringify(body()) !== JSON.stringify(asked);
  const refresh = () => {
    setSaid(null);
    setAsked(body());
  };
  const text = (key: 'prefix' | 'suffix' | 'find' | 'replace' | 'numberFrom' | 'numberWidth', label: string) => <label>{label}{' '}
    <input className={field} type="text" value={form[key]} onChange={event => set(key, event.target.value)} /></label>;

  return <div className="files listing" aria-busy={view.isFetching}>
    {back}
    <header className="listing-head">
      <h1>{t('app.clone.title')}</h1>
      <p className="files-note">{fill(t('app.clone.sub'), ids.length)}</p>
      <p>{t('app.clone.owner')}</p>
    </header>
    {page.problems.map(problem => <p key={problem} role="alert" className="files-error">{problem}</p>)}
    {said && <p role="alert" className="files-error">{said}</p>}

    <section className="files-card listing-tools" aria-label={t('app.clone.target')}>
      <label>{t('app.clone.target.label')}{' '}
        <select className={field} value={form.target || page.target?.code || ''} onChange={event => set('target', event.target.value)}>
          {page.targets.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}</select></label>
      <label className="listing-check"><input type="checkbox" checked={form.family} onChange={event => set('family', event.target.checked)} /> {t('app.clone.family')}</label>
      {page.amazon && <label className="listing-check"><input type="checkbox" checked={form.custom} onChange={event => set('custom', event.target.checked)} /> {t('app.clone.custom')}</label>}
      {form.custom && page.customizations > 0 && <span className="files-note">{fill(t('app.clone.custom.count'), page.customizations)}</span>}
    </section>

    <section className="files-card listing-tools" role="group" aria-label={t('app.clone.sku')}>
      <h2>{t('app.clone.sku')}</h2>
      {page.projectSku && <label className="listing-check"><input type="radio" name="sku-mode" checked={mode === 'project'} onChange={() => set('skuMode', 'project')} /> {t('app.clone.sku.project')}</label>}
      <label className="listing-check"><input type="radio" name="sku-mode" checked={mode === 'pattern'} onChange={() => set('skuMode', 'pattern')} /> {t('app.clone.sku.pattern')}</label>
      <label className="listing-check"><input type="radio" name="sku-mode" checked={mode === 'manual'} onChange={() => set('skuMode', 'manual')} /> {t('app.clone.sku.manual')}</label>
      {mode === 'pattern' && <>
        {text('find', t('app.clone.sku.find'))}{text('replace', t('app.clone.sku.replace'))}{text('prefix', t('app.clone.sku.prefix'))}{text('suffix', t('app.clone.sku.suffix'))}
        {text('numberFrom', t('app.clone.sku.number'))}{text('numberWidth', t('app.clone.sku.width'))}
        <p className="files-note">{t('app.clone.sku.hint')}</p>
      </>}
    </section>

    {page.unmapped.length > 0 && <section className="files-card listing-grid" aria-label={t('app.clone.columns')}>
      <h2>{t('app.clone.columns')}</h2>
      <p className="files-note">{t('app.clone.columns.intro')}</p>
      <table>
        <thead><tr><th scope="col">{t('app.clone.columns.source')}</th><th scope="col">{t('app.clone.columns.filled')}</th><th scope="col">{t('app.clone.columns.goes')}</th></tr></thead>
        <tbody>{page.unmapped.map(column => <tr key={column.key}>
          <th scope="row">{column.header}</th><td>{column.filled}</td>
          <td><select className={field} aria-label={fill(t('app.clone.columns.aria'), column.header)} value={map[column.key] ?? column.chosen}
            onChange={event => setMap(current => ({ ...current, [column.key]: event.target.value }))}>
            <option value="">{t('app.clone.columns.skip')}</option>
            {page.free.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}</select></td>
        </tr>)}</tbody>
      </table>
    </section>}

    <div className="files-actions"><button type="button" className={button} onClick={refresh}>{t('app.clone.refresh')}</button></div>
    {page.notices.map(notice => <p key={notice} className="files-note">{notice}</p>)}
    {page.pairs > 0 && <p className="files-note">{fill(t('app.clone.pairs'), page.pairs)}</p>}

    <section className="files-card listing-grid">
      <h2>{t('app.clone.items')}</h2>
      <p className="files-note">{fill(t('app.clone.items.max'), page.max)}</p>
      <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.clone.items')}>
        <table>
          <thead><tr>
            <th scope="col">{t('app.clone.old')}</th><th scope="col">{t('app.clone.new')}</th><th scope="col">{t('app.clone.role')}</th>
            <th scope="col">{t('app.clone.col.title')}</th><th scope="col">{t('app.clone.problem')}</th>
          </tr></thead>
          <tbody>{page.items.map(item => <tr key={item.id}>
            <th scope="row"><span className="listing-sku">{item.sku}</span></th>
            <td>{mode === 'manual' ? <input className={field} type="text" aria-label={fill(t('app.clone.new.aria'), item.sku)} value={manual[item.id] ?? item.newSku}
              onChange={event => setManual(current => ({ ...current, [item.id]: event.target.value }))} /> : item.newSku}</td>
            <td>{item.role}</td><td>{item.title}</td>
            <td>{item.problems.length === 0 ? t('app.clone.ok') : item.problems.join(' ')}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </section>

    <div className="files-actions">
      <button type="button" className={button} data-primary="true" disabled={!page.canWrite || stale || clone.isPending} onClick={() => clone.mutate()}>{t('app.clone.commit')}</button>
      {stale ? <span className="files-note">{t('app.clone.stale')}</span> : !page.canWrite && <span className="files-note">{t('app.clone.blocked')}</span>}
    </div>
  </div>;
}
