import { useLocation, useNavigate } from 'react-router';
import type { Translate } from '../../api/client';
import { Tabs } from '../../ui/Tabs';
import Keywords from './keywords';

/** The tab "Listing" is QC-1's: until it is built it says so and leads to the check the Console already has. */
function ListingTab({ t }: { t: Translate }) {
  return <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4">
    <h2>{t('app.check.listing.title')}</h2><p>{t('app.check.listing.detail')}</p>
    <a className="primary" data-primary="true" href="/console/bulk">{t('app.check.listing.open')}</a>
  </section>;
}

export default function Check({ t, csrf }: { t: Translate; csrf: string }) {
  const { pathname, search } = useLocation();
  const navigate = useNavigate();
  const tab = pathname.startsWith('/check/keywords') ? 'keywords' : 'listing';
  return <div className="grid min-w-0 gap-4">
    <header><h1>{t('app.check.page')}</h1></header>
    <Tabs label={t('app.check.tabs')} selected={tab} onSelect={next => navigate({ pathname: next === 'keywords' ? '/check/keywords' : '/check', search })}
      items={[
        { id: 'listing', label: t('app.check.tab.listing'), content: <ListingTab t={t} /> },
        { id: 'keywords', label: t('app.check.tab.keywords'), content: <Keywords t={t} csrf={csrf} /> },
      ]} />
  </div>;
}
