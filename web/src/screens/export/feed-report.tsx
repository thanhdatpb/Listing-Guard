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
type Item = { sku: string; listingId: string | null; severity: string; code: string | null; message: string; field: string | null; edited: boolean;
  hint: string | null; rawLevel: string | null };
type Report = { id: number; layout: string; rows: number; errors: number; warnings: number; matched: number; unmatched: number; unknownLevels: number;
  listings: Record<string, Item[]>; unknownSkus: Item[]; fileMessages: Item[]; project?: string | null; canAddHint?: boolean };
type Made = { id: number; exportedAt: string; removal: boolean; rows: number };
type Past = { id: number; fileName: string; uploadedAt: string; rows: number; errors: number; warnings: number; matched: number; unmatched: number;
  unknownLevels: number; fileMessages: number };

export default function FeedReport({ t, csrf }: { t: Translate; csrf: string }) {
  const [params] = useSearchParams();
  const [account, setAccount] = useState(params.get('account') ?? '');
  const [file, setFile] = useState<File | null>(null);
  const [encoding, setEncoding] = useState('UTF-8');
  const [uploaded, setUploaded] = useState<Report | null>(null);
  // the list of file states leads here with the report to open
  const [openId, setOpenId] = useState<number | null>(Number(params.get('report')) || null);
  const [exportId, setExportId] = useState('');
  const accounts = useQuery({ queryKey: ['feed-report-accounts'], queryFn: ({ signal }) =>
    request<Envelope<Account[]>>('/feed-reports', { signal }).then(answer => answer.data), retry: false });
  const history = useQuery({ queryKey: ['feed-report-history', account], enabled: !!account, retry: false, queryFn: ({ signal }) =>
    request<Envelope<Past[]>>('/feed-reports/history?' + new URLSearchParams({ account }), { signal }).then(answer => answer.data) });
  const made = useQuery({ queryKey: ['feed-report-exports', account], enabled: !!account, retry: false, queryFn: ({ signal }) =>
    request<Envelope<Made[]>>('/feed-reports/exports?' + new URLSearchParams({ account }), { signal }).then(answer => answer.data) });
  // A past entry is read again each time it is opened: "edited after the report" follows the listing as it is now.
  const stored = useQuery({ queryKey: ['feed-report', openId], enabled: openId !== null, retry: false, gcTime: 0, queryFn: ({ signal }) =>
    request<Envelope<Report>>('/feed-reports/' + openId, { signal }).then(answer => answer.data) });
  const upload = useMutation({
    mutationFn: async () => {
      if (!account || !file) throw new Error(t('app.feed.choose'));
      const data = new FormData();
      data.set('account', account);
      data.set('file', file);
      data.set('encoding', encoding);
      // nothing chosen: the server takes the nearest earlier export, which is the one shown first
      if (exportId) data.set('export', exportId);
      const response = await send('/feed-reports', { method: 'POST', body: data }, csrf);
      return (await response.json() as Envelope<Report>).data;
    },
    onSuccess: answer => { setOpenId(null); setUploaded(answer); void history.refetch(); },
  });
  const error = upload.error instanceof ApiError ? upload.error.detail : upload.error instanceof Error ? upload.error.message : '';
  const report = openId === null ? uploaded : stored.data;
  const choose = (next: string) => { setAccount(next); setExportId(''); setOpenId(null); setUploaded(null); upload.reset(); };
  const failed = (retry: () => void) => <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
    retry={{ label: t('app.web.retry'), run: retry }} />;
  const line = (item: Item) => <>
    <strong>{item.severity}</strong>{item.rawLevel !== null && <> ({t('app.feed.unknown.level')}: {item.rawLevel})</>}{item.code && <> · {item.code}</>}
    {item.field && <> · {item.field}</>} · {item.message}{item.hint && <> · <em>{t('app.hint.label')}: {item.hint}</em></>}{item.edited && <> · {t('app.feed.edited')}</>}
    {item.code && report?.canAddHint && <> · <Link to={'/projects/hints?' + new URLSearchParams({ scope: 'FLAT_FILE_REPORT', code: item.code, project: report.project ?? '' })}>{t('app.hint.add')}</Link></>}
  </>;
  const counts = (entry: Past | Report, fileMessages: number) => <dl className="files-counts">
    <div><dt>{t('app.feed.rows')}</dt><dd>{entry.rows}</dd></div>
    <div><dt>{t('app.feed.errors')}</dt><dd>{entry.errors}</dd></div>
    <div><dt>{t('app.feed.warnings')}</dt><dd>{entry.warnings}</dd></div>
    <div><dt>{t('app.feed.matched')}</dt><dd>{entry.matched}</dd></div>
    <div><dt>{t('app.feed.unmatched')}</dt><dd>{entry.unmatched}</dd></div>
    <div><dt>{t('app.feed.file.messages')}</dt><dd>{fileMessages}</dd></div>
    <div><dt>{t('app.feed.unknown.level')}</dt><dd>{entry.unknownLevels}</dd></div>
  </dl>;
  return <>
    <ExportTabs current="/export/feed-report" sets t={t} />
    <h1>{t('app.feed.title')}</h1>
    <p className="files-note">{t('app.feed.intro')}</p>
    {accounts.isPending && <Skeleton label={t('app.web.loading')} />}
    {accounts.isError && failed(() => { void accounts.refetch(); })}
    {accounts.data && <form className="files-card files-fields" onSubmit={event => { event.preventDefault(); upload.mutate(); }}>
      <label className="files-field">{t('app.feed.account')}
        <select value={account} onChange={event => choose(event.target.value)} required disabled={upload.isPending}>
          <option value="">{t('app.feed.choose.account')}</option>
          {accounts.data.map(option => <option key={option.id} value={option.id}>{option.name}</option>)}
        </select>
      </label>
      <label className="files-field">{t('app.feed.file')}
        <input type="file" accept=".txt,.tsv,.xlsx" onChange={event => setFile(event.target.files?.[0] ?? null)} required />
      </label>
      {account && made.data && (made.data.length === 0 ? <p className="files-note">{t('app.feed.export.none')}</p>
        : <label className="files-field">{t('app.feed.export')}
          <select value={exportId || String(made.data[0].id)} onChange={event => setExportId(event.target.value)}>
            {made.data.map(one => <option key={one.id} value={one.id}>{one.exportedAt} · {t(one.removal ? 'app.files.kind.removal' : 'app.files.kind.flat')} · {t('app.files.rows')}: {one.rows}</option>)}
          </select>
        </label>)}
      <label className="files-field">{t('app.feed.encoding')}
        <select value={encoding} onChange={event => setEncoding(event.target.value)}>
          <option value="UTF-8">UTF-8</option><option value="windows-1252">Windows-1252</option>
        </select>
      </label>
      <button className="primary" type="submit" disabled={upload.isPending || !account || !file}>{t('app.feed.upload')}</button>
      {error && <p role="alert">{error}</p>}
    </form>}
    {account && <section className="files-card" aria-label={t('app.feed.history')}>
      <h2>{t('app.feed.history')}</h2>
      {history.isPending && <Skeleton label={t('app.web.loading')} />}
      {history.isError && failed(() => { void history.refetch(); })}
      {history.data?.length === 0 && <p>{t('app.feed.history.none')}</p>}
      <ul>{history.data?.map(entry => <li key={entry.id}>
        <button type="button" className="btn btn-small" aria-pressed={openId === entry.id} onClick={() => setOpenId(entry.id)}>{entry.uploadedAt} · {entry.fileName}</button>
        {counts(entry, entry.fileMessages)}
      </li>)}</ul>
    </section>}
    {openId !== null && stored.isPending && <Skeleton label={t('app.web.loading')} />}
    {openId !== null && stored.isError && failed(() => { void stored.refetch(); })}
    {report && <>
      <section className="files-card" aria-label={t('app.feed.summary')}>
        <h2>{t('app.feed.summary')}</h2>
        {counts(report, report.fileMessages.length)}
      </section>
      {report.fileMessages.length > 0 && <section className="files-card"><h2>{t('app.feed.file.messages')}</h2>
        <ul>{report.fileMessages.map((item, index) => <li key={index}>{line(item)}</li>)}</ul>
      </section>}
      <section className="files-card"><h2>{t('app.feed.listings')}</h2>
        {Object.entries(report.listings).map(([id, items]) => <section key={id}>
          <h3><Link to={'/listings?' + new URLSearchParams({ account, q: items[0].sku, peek: id })}>{items[0].sku}</Link></h3>
          <ul>{items.map((item, index) => <li key={index}>{line(item)}</li>)}</ul>
        </section>)}
      </section>
      <section className="files-card"><h2>{t('app.feed.unmatched.title')}</h2>
        <p>{t('app.feed.unmatched.detail')}</p>
        <ul>{report.unknownSkus.map((item, index) => <li key={index}>{item.sku}: {line(item)}</li>)}</ul>
      </section>
    </>}
  </>;
}
