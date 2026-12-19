import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request, send } from '../../api/client';
import type { Translate } from '../../api/client';
import type { Envelope } from '../shared';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { ExportTabs } from './parts';
import '../files.css';

type Account = { id: string; name: string };
type Item = { sku: string; listingId: string | null; severity: string; code: string | null; message: string; field: string | null; edited: boolean; hint: string | null };
type Report = { id: number; layout: string; rows: number; errors: number; warnings: number; matched: number; unmatched: number;
  listings: Record<string, Item[]>; unknownSkus: Item[] };

export default function FeedReport({ t, csrf }: { t: Translate; csrf: string }) {
  const [params] = useSearchParams();
  const [account, setAccount] = useState(params.get('account') ?? '');
  const [file, setFile] = useState<File | null>(null);
  const [encoding, setEncoding] = useState('UTF-8');
  const [report, setReport] = useState<Report | null>(null);
  const accounts = useQuery({ queryKey: ['feed-report-accounts'], queryFn: ({ signal }) =>
    request<Envelope<Account[]>>('/feed-reports', { signal }).then(answer => answer.data), retry: false });
  const upload = useMutation({
    mutationFn: async () => {
      if (!account || !file) throw new Error(t('app.feed.choose'));
      const data = new FormData();
      data.set('account', account);
      data.set('file', file);
      data.set('encoding', encoding);
      const response = await send('/feed-reports', { method: 'POST', body: data }, csrf);
      return (await response.json() as Envelope<Report>).data;
    },
    onSuccess: setReport,
  });
  const error = upload.error instanceof ApiError ? upload.error.detail : upload.error instanceof Error ? upload.error.message : '';
  return <>
    <ExportTabs current="/export/feed-report" sets t={t} />
    <h1>{t('app.feed.title')}</h1>
    <p className="files-note">{t('app.feed.intro')}</p>
    {accounts.isPending && <Skeleton label={t('app.web.loading')} />}
    {accounts.isError && <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void accounts.refetch(); } }} />}
    {accounts.data && <form className="files-card files-fields" onSubmit={event => { event.preventDefault(); upload.mutate(); }}>
      <label className="files-field">{t('app.feed.account')}
        <select value={account} onChange={event => setAccount(event.target.value)} required>
          <option value="">{t('app.feed.choose.account')}</option>
          {accounts.data.map(option => <option key={option.id} value={option.id}>{option.name}</option>)}
        </select>
      </label>
      <label className="files-field">{t('app.feed.file')}
        <input type="file" accept=".txt,.tsv,.xlsx" onChange={event => setFile(event.target.files?.[0] ?? null)} required />
      </label>
      <label className="files-field">{t('app.feed.encoding')}
        <select value={encoding} onChange={event => setEncoding(event.target.value)}>
          <option value="UTF-8">UTF-8</option><option value="windows-1252">Windows-1252</option>
        </select>
      </label>
      <button className="primary" type="submit" disabled={upload.isPending || !account || !file}>{t('app.feed.upload')}</button>
      {error && <p role="alert">{error}</p>}
    </form>}
    {report && <>
      <section className="files-card" aria-label={t('app.feed.summary')}>
        <h2>{t('app.feed.summary')}</h2>
        <dl className="files-counts">
          <div><dt>{t('app.feed.rows')}</dt><dd>{report.rows}</dd></div>
          <div><dt>{t('app.feed.errors')}</dt><dd>{report.errors}</dd></div>
          <div><dt>{t('app.feed.warnings')}</dt><dd>{report.warnings}</dd></div>
          <div><dt>{t('app.feed.matched')}</dt><dd>{report.matched}</dd></div>
          <div><dt>{t('app.feed.unmatched')}</dt><dd>{report.unmatched}</dd></div>
        </dl>
      </section>
      <section className="files-card"><h2>{t('app.feed.listings')}</h2>
        {Object.entries(report.listings).map(([id, items]) => <section key={id}>
          <h3><Link to={'/listings?' + new URLSearchParams({ account, q: items[0].sku, peek: id })}>{items[0].sku}</Link></h3>
          <ul>{items.map((item, index) => <li key={index}><strong>{item.severity}</strong>{item.code && <> · {item.code}</>}
            {item.field && <> · {item.field}</>} · {item.message}{item.hint && <> · {item.hint}</>}{item.edited && <> · {t('app.feed.edited')}</>}</li>)}</ul>
        </section>)}
      </section>
      <section className="files-card"><h2>{t('app.feed.unmatched.title')}</h2>
        <p>{t('app.feed.unmatched.detail')}</p>
        <ul>{report.unknownSkus.map((item, index) => <li key={index}>{item.sku}: {item.message}</li>)}</ul>
      </section>
    </>}
  </>;
}
