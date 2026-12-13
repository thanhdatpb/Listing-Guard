import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { ListingMade, ListingNew, ListingNewField, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, get, post } from '../shared';
import '../files.css';
import './listing.css';

/**
 * "Tạo listing": the seller account first, then the columns of the newest template of that account. The listing is made as a draft the person is responsible for.
 * What a SKU may be, what a column needs and who may create in the account are the server's: a refusal comes back as words and nothing is written.
 */
export default function CreateScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const [params] = useSearchParams();
  const account = params.get('account') ?? '';
  const navigate = useNavigate();
  const [values, setValues] = useState<Record<string, string>>({});
  const [said, setSaid] = useState<string | null>(null);
  const view = useQuery({
    queryKey: ['listing', 'new', account],
    queryFn: ({ signal }) => get<ListingNew>('/listings/new' + (account ? '?account=' + encodeURIComponent(account) : ''), signal),
    refetchOnWindowFocus: false,
    retry: false,
  });
  const create = useMutation({
    mutationFn: () => post<ListingMade>('/listings/new', { account, values }, csrf),
    onSuccess: made => {
      if (made.outcome === 'DONE' && made.open) {
        navigate('/listings/' + made.open, { state: { notice: made.notice } });
        return;
      }
      setSaid(made.notice);
    },
    onError: () => setSaid(t('app.listing.edit.failed')),
  });

  const back = <Link to="/listings">{t('app.listing.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.new.title')}</h1><section className="state"><p>{t('app.new.missing')}</p>{back}</section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const page = view.data;
  if (!page) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  if (!page.account) {
    return <div className="files listing">
      {back}
      <header className="listing-head"><h1>{t('app.new.title')}</h1><p className="files-note">{t('app.new.choose')}</p></header>
      {page.accounts.length === 0 ? <section className="files-card"><p>{t('app.new.none')}</p></section>
        : <ul className="files-actions">{page.accounts.map(item => <li key={item.code}>
          <Link className={button} to={'/listings/new?account=' + encodeURIComponent(item.code)}>{item.label}</Link></li>)}</ul>}
    </div>;
  }

  const input = (item: ListingNewField) => {
    const id = 'new-' + item.key;
    const label = <label htmlFor={id}>{item.header}{item.target && <span className="files-note"> · {item.target}</span>}</label>;
    const common = { id, name: item.key, className: field, value: values[item.key] ?? '', onChange: (event: { target: { value: string } }) => setValues(current => ({ ...current, [item.key]: event.target.value })) };
    return <div key={item.key} className="listing-field">{label}{item.multiline ? <textarea rows={4} {...common} /> : <input type="text" {...common} />}</div>;
  };
  const send = (event: FormEvent) => {
    event.preventDefault();
    setSaid(null);
    create.mutate();
  };

  return <div className="files listing" aria-busy={view.isFetching}>
    {back}
    <header className="listing-head">
      <h1>{t('app.new.title')}</h1>
      <p className="files-note">{fill(t('app.new.sub'), page.account.label, page.marketplace ?? '')}</p>
      <p>{t('app.new.intro')}</p>
      {page.skuPattern && <p className="files-note">{t('app.new.sku.pattern')}</p>}
    </header>
    {page.problem ? <p role="alert" className="files-error">{page.problem}</p> : <form className="files-card" onSubmit={send} aria-label={t('app.new.title')}>
      {said && <p role="alert" className="files-error">{said}</p>}
      {page.fields.map(input)}
      {page.extra.length > 0 && <details><summary>{t('app.new.extra')}</summary>{page.extra.map(input)}</details>}
      <div className="files-actions">
        <button type="submit" className={button} data-primary="true" disabled={create.isPending}>{t('app.new.create')}</button>
      </div>
    </form>}
  </div>;
}
