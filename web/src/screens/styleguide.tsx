import { lazy, Suspense, useState } from 'react';
import type { Translate } from '../api/client';
import { ActionButton } from '../ui/action';
import { AccountCard } from '../ui/AccountCard';
import { AlertStrip } from '../ui/AlertStrip';
import { BarChart } from '../ui/BarChart';
import { BlockerStrip } from '../ui/BlockerStrip';
import { DecisionRow } from '../ui/DecisionRow';
import { EmptyState } from '../ui/EmptyState';
import { ErrorState } from '../ui/ErrorState';
import { EvidenceCard } from '../ui/EvidenceCard';
import { IndexTable } from '../ui/IndexTable';
import { SidePanelTabs } from '../ui/SidePanelTabs';
import { Skeleton } from '../ui/Skeleton';
import { StatusPill, type ListingStatus } from '../ui/StatusPill';
import { Tabs } from '../ui/Tabs';
import { Toast } from '../ui/Toast';

import { Sample } from './styleguide-section';

const InteractiveExamples = lazy(() => import('./styleguide-interactive'));
const VariantGridDemo = lazy(() => import('./listing-edit/VariantGridDemo'));
const statuses: ListingStatus[] = ['DRAFT', 'IN_REVIEW', 'CHANGES_REQUESTED', 'READY', 'EXPORTED', 'LIVE'];

export default function StyleGuide({ t }: { t: Translate }) {
  const [selected, setSelected] = useState(new Set<string>());
  const [showGrid, setShowGrid] = useState(false);
  const [status, setStatus] = useState('all');
  const [page, setPage] = useState(0);
  const [filter, setFilter] = useState('');
  const [showInteractive, setShowInteractive] = useState(false);
  const [notice, setNotice] = useState<string>();
  const [showToast, setShowToast] = useState(true);
  const close = t('app.web.close');
  const loading = t('app.web.loading');
  const attention = t('app.ui.attention');
  const action = (label: string) => ({ label, run: () => setNotice(label) });
  const open = action(t('app.ui.demo.open'));
  const add = action(t('app.ui.demo.add'));
  const retry = action(t('app.web.retry'));
  const empty = <EmptyState title={t('app.ui.demo.empty')} detail={t('app.ui.demo.emptydetail')} action={add} />;
  const sku = `DEMO-0${page + 1}`;
  const row = { id: sku, title: `Studio ${page === 0 ? 'Cobalt' : 'Sand'}`, subtitle: sku, attention, action: open, image: '/brand/logo/symbol.svg' };

  return <article className="mx-auto grid w-full min-w-0 max-w-6xl grid-cols-1 gap-4">
    <h1 className="text-2xl font-semibold">{t('app.ui.styleguide')}</h1>
    <Sample name="AlertStrip"><AlertStrip title={t('app.ui.demo.alert')} detail={t('app.ui.demo.alertdetail')} action={open} /></Sample>
    <Sample name="IndexTable">
      <IndexTable label={t('app.nav.listings')} statuses={[
        { id: 'all', label: t('app.ui.demo.all'), count: 2 }, { id: 'draft', label: t('app.ui.draft'), count: 2 },
        { id: 'exported', label: t('app.ui.exported'), count: 0 },
      ]} status={status} onStatus={id => { setStatus(id); setPage(0); }}
      filters={<label className="flex flex-wrap items-center gap-2">{t('app.ui.demo.filter')}
        <input value={filter} onChange={event => { setFilter(event.target.value); setPage(0); }}
          className="min-w-0 rounded border border-border bg-surface-1 p-2" /></label>}
      rows={status !== 'exported' && row.title.toLowerCase().includes(filter.toLowerCase()) ? [row] : []}
      selected={selected} onToggle={id => setSelected(current => {
        const next = new Set(current);
        if (next.has(id)) next.delete(id); else next.add(id);
        return next;
      })} bulkActions={[open, add]} page={{ index: page, count: status === 'exported' || filter ? 1 : 2, onChange: setPage }}
      empty={empty} text={{
        select: t('app.ui.demo.select'), selected: count => t('app.ui.demo.selected').replace('{0}', String(count)),
        attention, actions: t('app.ui.demo.actions'), previous: t('app.ui.demo.previous'), next: t('app.ui.demo.next'), loading,
      }} />
    </Sample>
    <Sample name="StatusPill"><div className="flex flex-wrap gap-2">{statuses.map(value => <StatusPill key={value} status={value} t={t} />)}</div></Sample>
    <Sample name="BlockerStrip"><BlockerStrip message={t('app.ui.demo.blocker')} action={open} /></Sample>
    <div className="grid min-w-0 gap-4 lg:grid-cols-2">
      <Sample name="EvidenceCard"><EvidenceCard evidence={{ title: 'Studio Cobalt', severity: 'urgent', explanation: t('app.ui.demo.evidence'),
        owner: 'Demo Studio', niceClass: '25', issued: '2026-11-01', serial: '00000001' }}
        t={t} actions={[open]} onReport={action(t('app.ui.dismissfinding')).run} /></Sample>
      <Sample name="SidePanelTabs"><SidePanelTabs label={attention} t={t}
        checks={{ count: 1, content: <p>{t('app.ui.demo.evidence')}</p> }} feedback={{ count: 0, content: empty }} /></Sample>
    </div>
    <Sample name="VariantGrid"><details onToggle={event => setShowGrid(event.currentTarget.open)}>
      <summary>{t('app.ui.demo.grid')}</summary>
      {showGrid && <Suspense fallback={<Skeleton label={loading} />}><VariantGridDemo t={t} /></Suspense>}
    </details></Sample>
    <Sample name="DecisionRow"><DecisionRow type={t('app.nav.review')} title="Studio Cobalt" detail={sku} main={open} secondary={add} /></Sample>
    <Sample name="AccountCard"><div className="grid gap-3 sm:grid-cols-2">
      <AccountCard name="Demo One" marketplace="Amazon" brand="Studio Cobalt" template="Demo · 01" included action={open} t={t} />
      <AccountCard name="Demo Two" marketplace="Etsy" brand="Studio Sand" template="Demo · 02" included={false} action={open} t={t} />
    </div></Sample>
    <Sample name="Toast">{showToast
      ? <Toast message={t('app.ui.demo.saved')} undo={{ label: t('app.web.undo'), run: () => setShowToast(false) }}
        dismiss={{ label: close, run: () => setShowToast(false) }} />
      : <div><ActionButton action={{ label: open.label, run: () => setShowToast(true) }} /></div>}
    </Sample>
    {notice && <div className="fixed inset-x-4 bottom-4 z-30 ml-auto max-w-md">
      <Toast message={notice} undo={{ label: t('app.web.undo'), run: () => setNotice(undefined) }} dismiss={{ label: close, run: () => setNotice(undefined) }} />
    </div>}
    <details className="rounded-lg border border-border bg-surface-1 p-4" onToggle={event => setShowInteractive(event.currentTarget.open)}>
      <summary>{t('app.ui.demo.interactive')}</summary>
      {showInteractive && <Suspense fallback={<Skeleton label={loading} />}>
        <InteractiveExamples t={t} sku={sku} empty={empty} onNotice={setNotice} />
      </Suspense>}
    </details>
    <Sample name="Tabs"><Tabs label={t('app.nav.listings')} items={[
      { id: 'draft', label: t('app.ui.draft'), content: <p>{sku}</p> },
      { id: 'exported', label: t('app.ui.exported'), content: empty },
    ]} /></Sample>
    <Sample name="Skeleton"><Skeleton label={loading} /></Sample>
    <Sample name="EmptyState">{empty}</Sample>
    <Sample name="ErrorState"><ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestId="demo-41"
      requestLabel={t('app.ui.demo.request')} retry={retry} /></Sample>
    <Sample name="BarChart"><BarChart title={t('app.nav.overview')} categoryLabel={t('app.web.project')} valueLabel={t('app.nav.listings')}
      data={[{ label: 'Cobalt', value: 7 }, { label: 'Sand', value: 12 }]} /></Sample>
  </article>;
}
