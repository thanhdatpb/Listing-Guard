import { useQuery } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { BulkFixGroupImpact, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, get } from '../shared';
import { Impact, local } from './preview';
import '../files.css';
import '../listing/listing.css';

/** What a group of findings would touch before any fix is chosen: the sets and rows, what an edit would mean for the review and the exports, a sample of cells. */
export default function BulkFixImpactScreen({ t }: { t: Translate }) {
  const [params] = useSearchParams();
  const view = useQuery({
    queryKey: ['bulk-fix', 'impact', params.toString()],
    queryFn: ({ signal }) => get<BulkFixGroupImpact>('/bulk-fix/impact?' + params, signal),
    enabled: params.has('project'),
    refetchOnWindowFocus: false,
    retry: false,
  });
  const back = <Link to="/listings">{t('app.bulkfix.back')}</Link>;
  const title = <h1>{t('app.bulkfix.impact.title')}</h1>;
  if (!params.has('project') || (view.error instanceof ApiError && [403, 404].includes(view.error.status))) {
    return <div className="files">{title}<section className="state"><p>{t('app.bulkfix.missing')}</p>{back}</section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  if (!view.data) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;
  return <div className="files listing">
    {back}
    <header className="listing-head">{title}</header>
    <Impact impact={view.data.impact} t={t} />
    {view.data.fix && <div className="files-actions"><Link className={button} data-primary="true" to={local(view.data.fix)}>{t('app.bulkfix.impact.fix')}</Link></div>}
  </div>;
}
