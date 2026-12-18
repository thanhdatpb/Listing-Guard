import { useLocation, useNavigate } from 'react-router';
import type { Translate } from '../../api/client';
import { Tabs } from '../../ui/Tabs';
import Keywords from './keywords';
import History from './history';
import ListingCheck from './listing';
import Reaudit from './reaudit';

export default function Check({ t, csrf }: { t: Translate; csrf: string }) {
  const { pathname, search } = useLocation();
  const navigate = useNavigate();
  const tab = pathname.startsWith('/check/keywords') ? 'keywords' : pathname.startsWith('/check/history') ? 'history' : pathname.startsWith('/check/reaudit') ? 'reaudit' : 'listing';
  // "Kiểm từ khóa" is an entry of the menu with a head of its own (sketch 09); the other checks keep the row of tabs
  if (tab === 'keywords') return <Keywords t={t} csrf={csrf} />;
  return <div className="grid min-w-0 gap-4">
    <header><h1>{t('app.check.page')}</h1></header>
    <Tabs label={t('app.check.tabs')} selected={tab} onSelect={next => navigate({ pathname: next === 'keywords' ? '/check/keywords' : next === 'history' ? '/check/history' : next === 'reaudit' ? '/check/reaudit' : '/check', search: next === 'history' || next === 'reaudit' ? '' : search })}
      items={[
        { id: 'listing', label: t('app.check.tab.listing'), content: <ListingCheck t={t} csrf={csrf} /> },
        { id: 'keywords', label: t('app.check.tab.keywords'), content: <Keywords t={t} csrf={csrf} /> },
        { id: 'reaudit', label: t('app.check.tab.reaudit'), content: <Reaudit t={t} csrf={csrf} /> },
        { id: 'history', label: t('app.check.tab.history'), content: <History t={t} /> },
      ]} />
  </div>;
}
