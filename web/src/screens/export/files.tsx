import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';
import { request } from '../../api/client';
import type { Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { fill } from '../shared';
import type { Envelope } from '../shared';
import { ExportTabs } from './parts';
import '../files.css';

type FileRow = { id: string; kind: 'FLAT_FILE' | 'REMOVAL' | 'ADS'; at: string; person: string | null; account: string; rows: number;
  status: 'WAITING' | 'DONE' | 'ERRORS'; errors: number; unknownLevels: number; href: string | null };
type Page = { accounts: { id: string; name: string }[]; files: FileRow[]; adsShown: boolean; more: boolean };

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const kinds = { FLAT_FILE: 'app.files.kind.flat', REMOVAL: 'app.files.kind.removal', ADS: 'app.files.kind.ads' } as const;
const states = { WAITING: 'app.files.status.waiting', DONE: 'app.files.status.done', ERRORS: 'app.files.status.errors' } as const;

/** "Trạng thái file" (ADR-101): every produced file with a status that follows from what was uploaded for it. */
export default function ProducedFiles({ t }: { t: Translate }) {
  const [params, setParams] = useSearchParams();
  const asked = new URLSearchParams();
  ['account', 'kind', 'status'].forEach(name => { const value = params.get(name); if (value) asked.set(name, value); });
  const page = useQuery<Page>({ queryKey: ['export-files', asked.toString()], retry: false, placeholderData: keepPreviousData,
    queryFn: ({ signal }) => request<Envelope<Page>>('/export/files?' + asked, { signal }).then(answer => answer.data) });
  const filter = (name: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(name, value); else next.delete(name);
    setParams(next);
  };
  const state = (row: FileRow) => fill(t(states[row.status]), row.errors);
  const select = (name: string, label: string, options: [string, string][]) => <label className="files-field">{label}
    <select value={params.get(name) ?? ''} onChange={event => filter(name, event.target.value)}>
      <option value="">{t('app.files.all')}</option>
      {options.map(([value, text]) => <option key={value} value={value}>{text}</option>)}
    </select>
  </label>;

  return <div className="files" aria-busy={page.isFetching}>
    <ExportTabs current="/export/files" sets t={t} />
    <h1>{t('app.files.title')}</h1>
    <p className="files-note">{t('app.files.intro')}</p>
    {page.isError && <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void page.refetch(); } }} />}
    {page.isPending && <Skeleton label={t('app.web.loading')} />}
    {page.data && <section className="files-card">
      <div className="files-fields">
        {select('account', t('app.files.account'), page.data.accounts.map(account => [account.id, account.name]))}
        {select('kind', t('app.files.kind'), (Object.keys(kinds) as FileRow['kind'][])
          .filter(kind => kind !== 'ADS' || page.data.adsShown).map(kind => [kind, t(kinds[kind])]))}
        {select('status', t('app.files.status'), [['WAITING', t('app.files.status.waiting')], ['DONE', t('app.files.status.done')],
          ['ERRORS', fill(t('app.files.status.errors'), '…')]])}
      </div>
      {page.data.files.length === 0 ? <p className="files-note">{t('app.files.none')}</p>
        : <table className="files-cards" aria-label={t('app.files.title')}>
          <thead><tr>
            <th scope="col">{t('app.files.time')}</th><th scope="col">{t('app.files.person')}</th><th scope="col">{t('app.files.account')}</th>
            <th scope="col">{t('app.files.kind')}</th><th scope="col">{t('app.files.rows')}</th><th scope="col">{t('app.files.status')}</th>
          </tr></thead>
          <tbody>{page.data.files.map(row => <tr key={row.id}>
            <th scope="row" className="font-normal">{row.at}</th>
            <td data-label={t('app.files.person')}>{row.person ?? '—'}</td>
            <td data-label={t('app.files.account')}>{row.account}</td>
            <td data-label={t('app.files.kind')}>{t(kinds[row.kind])}</td>
            <td data-label={t('app.files.rows')}>{row.rows}</td>
            <td data-label={t('app.files.status')}>
              {row.href ? <Link to={row.href} aria-label={state(row) + ' · ' + t('app.files.open')}>{state(row)}</Link> : state(row)}
              {row.unknownLevels > 0 && <span className="block text-ink-muted">{fill(t('app.files.unknown'), row.unknownLevels)}</span>}
            </td>
          </tr>)}</tbody>
        </table>}
      {page.data.more && <p className="files-note">{fill(t('app.files.more'), page.data.files.length)}</p>}
    </section>}
  </div>;
}
