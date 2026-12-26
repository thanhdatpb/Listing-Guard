import { useQuery } from '@tanstack/react-query';
import { CircleAlert, CircleHelp, LockKeyhole } from 'lucide-react';
import { Component, lazy, Suspense, useEffect, useRef } from 'react';
import type { ReactNode } from 'react';
import { Link, Navigate, Route, Routes, useSearchParams } from 'react-router';
import { ApiError, request, translator } from './api/client';
import type { Frame, Messages, Translate } from './api/client';
import { useLeaving } from './leave';
import { Search } from './Search';
import { Skeleton } from './ui/Skeleton';

const StyleGuide = lazy(() => import('./screens/styleguide'));
const Listings = lazy(() => import('./screens/listings'));
const ListingScreen = lazy(() => import('./screens/listing'));
const ListingCustomize = lazy(() => import('./screens/listing/customize'));
const ListingChildren = lazy(() => import('./screens/listing/children'));
const ListingCreate = lazy(() => import('./screens/listing/create'));
const ListingClone = lazy(() => import('./screens/listing/clone'));
const ListingHistory = lazy(() => import('./screens/listing/versions'));
const ListingImages = lazy(() => import('./screens/listing/images'));
const ListingPreview = lazy(() => import('./screens/listing/preview'));
const BulkFixChoose = lazy(() => import('./screens/bulk-fix/form'));
const BulkFixImpact = lazy(() => import('./screens/bulk-fix/impact'));
const BulkFixPreview = lazy(() => import('./screens/bulk-fix/preview'));
const BulkFixRuns = lazy(() => import('./screens/bulk-fix/runs').then(module => ({ default: module.Runs })));
const BulkFixRun = lazy(() => import('./screens/bulk-fix/runs').then(module => ({ default: module.Run })));
const Trademark = lazy(() => import('./screens/trademark'));
const Check = lazy(() => import('./screens/check'));
const Import = lazy(() => import('./screens/import'));
const TrackingImport = lazy(() => import('./screens/import/tracking'));
const Export = lazy(() => import('./screens/export'));
const ExportSets = lazy(() => import('./screens/export/sets'));
const ExportChanges = lazy(() => import('./screens/export/changes'));
const ExportPosted = lazy(() => import('./screens/export/posted'));
const FeedReport = lazy(() => import('./screens/export/feed-report'));
const ProducedFiles = lazy(() => import('./screens/export/files'));
const ReviewQueue = lazy(() => import('./screens/review'));
const ReviewSet = lazy(() => import('./screens/review/set'));
const Notices = lazy(() => import('./screens/review/notices'));
const Overview = lazy(() => import('./screens/overview'));
const OverviewReport = lazy(() => import('./screens/overview/report'));
const Settings = lazy(() => import('./screens/settings'));
const Ads = lazy(() => import('./screens/ads'));
const DesignCheck = lazy(() => import('./screens/design-check'));
const DesignCheckResult = lazy(() => import('./screens/design-check/page'));

// The screens that are built, by their address under /app. Every other entry of the menu waits for its screen.
const SCREENS = {
  '/overview': Overview, '/overview/report': OverviewReport, '/listings': Listings, '/import': Import, '/import/tracking': TrackingImport, '/export': Export, '/export/sets': ExportSets, '/export/changes': ExportChanges,
  '/export/posted': ExportPosted, '/export/feed-report': FeedReport, '/export/files': ProducedFiles, '/trademark': Trademark, '/check': Check, '/check/keywords': Check, '/check/history': Check, '/check/reaudit': Check,
  '/projects': Settings, '/projects/members': Settings, '/projects/brands': Settings,
  '/projects/nice-classes': Settings, '/projects/sku-patterns': Settings, '/projects/rules': Settings,
  '/projects/accounts': Settings, '/projects/requirements': Settings, '/projects/audit': Settings, '/projects/watchlist': Settings, '/projects/keys': Settings, '/projects/hints': Settings,
  '/projects/quality': Settings,
  '/admin': Settings, '/admin/people': Settings, '/admin/trademark-data': Settings,
  '/ads': Ads, '/design-check': DesignCheck,
} as const;

export class ErrorBoundary extends Component<{ children: ReactNode; fallback: ReactNode }, { error: boolean }> {
  state = { error: false };

  static getDerivedStateFromError() {
    return { error: true };
  }

  render() {
    return this.state.error ? this.props.fallback : this.props.children;
  }
}

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const statusKeys = {
  failed: { title: 'app.web.failed', detail: 'app.web.failed.detail' },
  forbidden: { title: 'app.web.forbidden', detail: 'app.web.forbidden.detail' },
  missing: { title: 'app.web.missing', detail: 'app.web.missing.detail' },
} as const;

function Status({ kind, t, retry }: { kind: keyof typeof statusKeys; t: Translate; retry?: () => void }) {
  const Icon = kind === 'forbidden' ? LockKeyhole : kind === 'missing' ? CircleHelp : CircleAlert;
  return (
    <section className="state">
      <Icon aria-hidden="true" />
      <h1>{t(statusKeys[kind].title)}</h1>
      <p>{t(statusKeys[kind].detail)}</p>
      {retry
        ? <button className="primary" data-primary="true" type="button" onClick={retry}>{t('app.web.retry')}</button>
        : <Link className="primary" data-primary="true" to="/">{t('app.web.home')}</Link>}
    </section>
  );
}

const startupMessages: Record<string, string> = {
  'app.web.loading': 'Đang tải…',
  'app.web.forbidden': 'Không có quyền',
  'app.web.forbidden.detail': 'Liên hệ người quản lý project nếu bạn cần truy cập.',
  'app.web.failed': 'Không tải được trang',
  'app.web.failed.detail': 'Kiểm tra kết nối rồi thử lại.',
  'app.web.retry': 'Thử lại',
  'app.web.home': 'Về trang mở đầu',
};
export const startup = translator(startupMessages);

function Address({ href, children, current }: { href: string; children: ReactNode; current?: boolean }) {
  return href.startsWith('/app/')
    ? <Link to={href.slice('/app'.length)} aria-current={current ? 'page' : undefined}>{children}</Link>
    : <a href={href}>{children}</a>;
}

export function App() {
  const [params] = useSearchParams();
  // without a project in the address the server answers with the one this person chose last
  const project = params.get('project');
  const frame = useQuery({
    queryKey: ['nav', project ?? 'remembered'],
    queryFn: ({ signal }) => request<Frame>('/nav' + (project ? '?' + new URLSearchParams({ project }) : ''), { signal }),
    placeholderData: previous => previous,
    retry: false,
  });
  const words = useQuery({
    queryKey: ['messages'],
    queryFn: ({ signal }) => request<Messages>('/messages?ns=app', { signal }),
    staleTime: Infinity,
    retry: false,
  });
  const messages = words.data?.messages;
  const t = messages ? translator(messages) : startup;

  useEffect(() => {
    const locale = words.data?.locale;
    if (locale) document.documentElement.lang = locale;
  }, [words.data?.locale]);

  const error = frame.error ?? words.error;
  if (error instanceof ApiError && error.status === 401) return <main><Skeleton label={t('app.web.loading')} /></main>;
  if (error instanceof ApiError && error.status === 403) return <main><Status kind="forbidden" t={t} /></main>;
  if (error) return <main><Status kind="failed" t={t} retry={() => { void frame.refetch(); void words.refetch(); }} /></main>;
  if (!frame.data || !words.data) return <main><Skeleton label={t('app.web.loading')} /></main>;
  return <FrameView frame={frame.data} t={t} />;
}

export function FrameView({ frame, t }: { frame: Frame; t: Translate }) {
  const nav = frame.nav;
  const groups = nav.groups ?? [];
  const { location, question } = useLeaving(t);
  const { pathname } = location;
  const [params, setParams] = useSearchParams();
  const localPath = '/app' + pathname;
  // a screen owns its address and the addresses under it (the tabs of "Kiểm nhanh"); 0: this address is not one of them, else how much of it is
  const covers = (href?: string) => {
    // "Kiểm từ khóa" of the menu opens one tab of the check screen, which owns every address under /check
    const base = href?.split('?')[0].replace(/^\/app\/check\/keywords$/, '/app/check');
    return base && (localPath === base || localPath.startsWith(base + '/')) ? base.length : 0;
  };
  // the entry this page belongs to: the row has one link an entry, and the server names the other addresses that are the entry's; of several the closest holds the page
  const reach = (group: (typeof groups)[number]) => Math.max(0, ...(group.tabs ?? []).map(tab => covers(tab.href)), ...(group.under ?? []).map(covers));
  const entry = groups.filter(reach).sort((one, other) => reach(other) - reach(one))[0];
  // on a narrow screen the row scrolls: the entry of the page is brought into it, and the page itself stays where it is
  const row = useRef<HTMLElement>(null);
  useEffect(() => {
    const active = row.current?.querySelector<HTMLElement>('.active');
    if (row.current && active) row.current.scrollLeft = active.offsetLeft - row.current.offsetLeft - (row.current.clientWidth - active.offsetWidth) / 2;
  }, [entry?.item?.code]);
  const Screen = pathname in SCREENS ? SCREENS[pathname as keyof typeof SCREENS] : null;
  // "Duyệt" is open to whoever may review, with or without a tab for it, and the notices have no tab: the server refuses who may not read them
  const set = /^\/review\/([^/]+)$/.exec(pathname)?.[1];
  const reviewing = (pathname === '/review' || !!set);
  const notices = !!nav.screens?.NOTIFICATIONS && pathname === '/notifications';
  // one listing or one set: the page of a listing is under the address of the list, so it is open to whoever has the list in the menu
  const listing = entry && /^\/listings\/(?!new$|clone$|bulk-fix$)([^/]+)$/.exec(pathname)?.[1];
  // the Customize rows of a set and adding children to it are pages of the set, under its address
  const children = entry && /^\/listings\/([^/]+)\/(customize|add-children|history|images|preview)$/.exec(pathname)?.[1];
  // a new listing and a clone are pages of the list too
  const making = !!entry && /^\/listings\/(new|clone)$/.test(pathname);
  // the bulk fix: its choice, its preview and its runs are pages of the list too
  const fixing = !!entry && /^\/listings\/bulk-fix(\/.*)?$/.test(pathname);
  // the result of one design check is a page of the design check (ADR-111)
  const designCheck = entry && /^\/design-check\/([^/]+)$/.exec(pathname)?.[1];
  // a person who only checks designs has no project to pick and nothing to search
  const designOnly = !!nav.screens?.DESIGN_ONLY;
  const pages = groups.flatMap(group => group.tabs ?? [])
    .flatMap(tab => tab.href && tab.item?.label ? [{ href: tab.href, label: tab.item.label }] : []);
  // to the bar of the actions of the selection when there is one, else to the screen's one primary button
  const toActions = () => {
    const main = document.getElementById('main');
    (main?.querySelector<HTMLElement>('[data-actionbar]') ?? main?.querySelector<HTMLElement>('[data-primary]') ?? main)?.focus();
  };
  const email = nav.viewer?.email ?? '';
  // the initial is that of the name the person goes by, else of the e-mail
  const personalName = nav.displayName || email.split('@')[0];
  const projects = nav.viewer?.projects ?? [];
  const trademarkReviewer = nav.viewer?.clientRole?.code === 'TRADEMARK_REVIEWER';
  const restricted = trademarkReviewer && !['/', '/trademark', '/listings', '/projects/audit'].includes(pathname) && !reviewing &&
    !listing && !(children && /\/(history|images|preview)$/.test(pathname));

  return (
    <>
      <a className="skip" href="#main">{t('app.web.skip')}</a>
      <button type="button" className="skip" onClick={toActions}>{t('app.web.skip.actions')}</button>
      <header className="top">
        <Link className="logo" to="/" aria-label="Listing Guard">
          <img width="28" height="28" src="/brand/logo/symbol.svg" alt="" />Listing Guard
        </Link>
        {!designOnly && <select className="project" aria-label={t(trademarkReviewer ? 'app.trademark.assigned.projects' : 'app.web.project')} value={nav.project} onChange={event => {
          // the choice is always in the address, 'all' too, so the server keeps it for the next visit
          const next = new URLSearchParams(params);
          next.set('project', event.target.value);
          next.delete('page');
          setParams(next);
        }}>
          <option value="all">{[nav.clientDisplayName, t('app.web.all')].filter(Boolean).join(' · ')}</option>
          {projects.filter(project => project.enabled).map(project => <option value={project.id} key={project.id}>{project.name}</option>)}
        </select>}
        <nav className="nav" ref={row} aria-label={t('app.web.navigation')}>
          {groups.map(group => {
            const first = group.tabs?.[0];
            if (!first?.href) return null;
            return (
              <div key={group.item?.code} className={group === entry ? 'nav-group active' : 'nav-group'}>
                <Address href={first.href} current={group === entry && covers(first.href) > 0}>{group.item?.label}
                  {group.counts?.map((count, index) => count > 0 && <span key={index} className="badge">{count}</span>)}
                </Address>
              </div>
            );
          })}
        </nav>
        {!designOnly && <Search project={nav.project ?? 'all'} pages={pages} t={t} />}
        <details className="personal">
          <summary aria-label={t('app.web.personal')}>{personalName.slice(0, 1).toLocaleUpperCase(nav.locale)}</summary>
          <div className="personal-panel">
            <strong>{nav.displayName || email}</strong>
            {nav.displayName && <span>{email}</span>}
            <span>{nav.roleLabel}</span>
            {nav.screens?.NOTIFICATIONS && <Link to="/notifications">{t('app.review.notices.title')}</Link>}
            <label>{t('app.web.language')}
              <select value={nav.locale} onChange={event => {
                const next = new URL(window.location.href);
                next.searchParams.set('lang', event.target.value);
                window.location.assign(next);
              }}>
                <option value="vi">Tiếng Việt</option><option value="en">English</option>
              </select>
            </label>
            <form method="post" action="/logout"><input type="hidden" name="_csrf" value={frame.csrfToken} />
              <button type="submit">{t('app.web.logout')}</button>
            </form>
          </div>
        </details>
      </header>
      <main id="main" tabIndex={-1}>
        <ErrorBoundary key={pathname} fallback={<Status kind="failed" t={t} retry={() => window.location.reload()} />}>
          <Suspense fallback={<Skeleton label={t('app.web.loading')} />}>
            {pathname === '/trademark' && nav.screens?.TRADEMARK_OFF ? <section className="state"><p>{t('app.trademark.off')}</p></section> : restricted ? <Status kind="forbidden" t={t} /> : <>
              {pathname === '/' && (nav.home?.startsWith('/app/')
                ? <Navigate replace to={nav.home.slice('/app'.length)} />
                : <ClassicLanding href={nav.home ?? '/console'} />)}
              {Screen && entry && <Screen t={t} csrf={frame.csrfToken} designs={!!nav.screens?.DESIGNS_GIVEN} title={entry.item?.label} />}
              {reviewing && (set
                ? <Routes><Route path="/review/:id" element={<ReviewSet key={set} t={t} csrf={frame.csrfToken} investigationOnly={trademarkReviewer} />} /></Routes>
                : <ReviewQueue t={t} csrf={frame.csrfToken} investigationOnly={trademarkReviewer} />)}
              {notices && <Notices t={t} csrf={frame.csrfToken} />}
              {listing && <Routes location={location}><Route path="/listings/:id" element={<ListingScreen key={listing} t={t} csrf={frame.csrfToken} />} /></Routes>}
              {children && <Routes location={location}>
                <Route path="/listings/:id/customize" element={<ListingCustomize key={children} t={t} csrf={frame.csrfToken} />} />
                <Route path="/listings/:id/add-children" element={<ListingChildren key={children} t={t} csrf={frame.csrfToken} />} />
                <Route path="/listings/:id/history" element={<ListingHistory key={children} t={t} csrf={frame.csrfToken} />} />
                <Route path="/listings/:id/images" element={<ListingImages key={children} t={t} csrf={frame.csrfToken} />} />
                <Route path="/listings/:id/preview" element={<ListingPreview key={children} t={t} />} />
              </Routes>}
              {making && <Routes>
                <Route path="/listings/new" element={<ListingCreate t={t} csrf={frame.csrfToken} />} />
                <Route path="/listings/clone" element={<ListingClone t={t} csrf={frame.csrfToken} />} />
              </Routes>}
              {designCheck && <Routes><Route path="/design-check/:id" element={<DesignCheckResult key={designCheck} t={t} csrf={frame.csrfToken} />} /></Routes>}
              {fixing && <Routes>
                <Route path="/listings/bulk-fix" element={<BulkFixChoose t={t} csrf={frame.csrfToken} />} />
                <Route path="/listings/bulk-fix/impact" element={<BulkFixImpact t={t} />} />
                <Route path="/listings/bulk-fix/preview/:token" element={<BulkFixPreview key={pathname} t={t} csrf={frame.csrfToken} />} />
                <Route path="/listings/bulk-fix/runs" element={<BulkFixRuns t={t} />} />
                <Route path="/listings/bulk-fix/runs/:id" element={<BulkFixRun key={pathname} t={t} csrf={frame.csrfToken} />} />
              </Routes>}
              {pathname === '/keywords' && <Navigate replace to={{ pathname: '/check/keywords', search: window.location.search }} />}
              {pathname === '/_styleguide' && (nav.screens?.STYLE_GUIDE ? <StyleGuide t={t} /> : <Status kind="forbidden" t={t} />)}
              {pathname !== '/' && pathname !== '/_styleguide' && pathname !== '/keywords' && !entry && !reviewing && !notices && <Status kind="missing" t={t} />}
            </>}
          </Suspense>
        </ErrorBoundary>
        {question}
      </main>
    </>
  );
}

function ClassicLanding({ href }: { href: string }) {
  useEffect(() => { window.location.replace(href); }, [href]);
  return null;
}
