import { useQuery } from '@tanstack/react-query';
import type { Translate } from '../../api/client';
import type { components } from '../../api/app-api';
import { get } from '../shared';

type Rows = components['schemas']['TrackingRows'];

/**
 * What the tracking sheet says about a listing: design link or code, notes, date of posting. It is read on its own, so the page keeps
 * its statements; a listing without any of them, or a server without the import, shows nothing.
 */
export function Tracking({ id, t }: { id: string; t: Translate }) {
  const query = useQuery({
    queryKey: ['listing-tracking', id],
    queryFn: ({ signal }) => get<Rows>('/tracking-import/listings/' + encodeURIComponent(id), signal),
    retry: false,
    refetchOnWindowFocus: false,
  });
  const rows = (query.data?.rows ?? []).filter(row => row.design || row.note || row.postedOn);
  if (rows.length === 0) return null;
  return <section className="editor-findings" aria-label={t('app.listing.tracking.title')}>
    <h2 className="editor-side-title">{t('app.listing.tracking.title')}</h2>
    {rows.map(row => <dl key={row.rowId}>
      {rows.length > 1 && <dt><strong>{row.sku}</strong></dt>}
      {row.design && <>
        <dt className="files-note">{t('app.listing.tracking.design')}</dt>
        {/* only a web address is a link; a code or anything else is plain text */}
        <dd>{/^https?:\/\//i.test(row.design) ? <a href={row.design} target="_blank" rel="noreferrer noopener">{row.design}</a> : row.design}</dd>
      </>}
      {row.note && <><dt className="files-note">{t('app.listing.tracking.note')}</dt><dd>{row.note}</dd></>}
      {row.postedOn && <><dt className="files-note">{t('app.listing.tracking.posted')}</dt><dd>{row.postedOn}</dd></>}
    </dl>)}
  </section>;
}
