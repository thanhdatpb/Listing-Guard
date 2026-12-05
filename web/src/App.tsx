import { useQuery } from '@tanstack/react-query';
import { CircleAlert, CircleHelp, LockKeyhole } from 'lucide-react';
import { Component, lazy, Suspense, useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { Link, Navigate, useLocation, useSearchParams } from 'react-router';
import { ApiError, request, translator } from './api/client';
import type { Frame, Messages, Translate } from './api/client';
import { Search } from './Search';

const StyleGuide = lazy(() => import('./screens/styleguide'));
const Waiting = lazy(() => import('./screens/waiting'));
const themeKey = 'listing-guard.console.theme';

function themePreference() {
  try { return localStorage.getItem(themeKey) ?? 'system'; }
  catch { return 'system'; }
}

function setTheme(value: string) {
  if (value === 'system') delete document.documentElement.dataset.consoleTheme;
  else document.documentElement.dataset.consoleTheme = value;
  try { localStorage.setItem(themeKey, value); }
  catch { /* The in-memory selection still applies to this page. */ }
}

export class ErrorBoundary extends Component<{ children: ReactNode; fallback: ReactNode }, { error: boolean }> {
  state = { error: false };

  static getDerivedStateFromError() {
    return { error: true };
  }

  render() {
    return this.state.error ? this.props.fallback : this.props.children;
  }
}

function Skeleton({ label }: { label: string }) {
  return (
    <div className="skeleton" role="status" aria-label={label}>
      <div aria-hidden="true"></div><div aria-hidden="true"></div>
    </div>
  );
}

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const statusKeys = {
  failed: { title: 'app.web.failed', detail: 'app.web.failed.detail' },
  forbidden: { title: 'app.web.forbidden', detail: 'app.web.forbidden.detail' },
  missing: { title: 'app.web.missing', detail: 'app.web.missing.detail' },
} as const;

const themeKeys = { system: 'app.web.system', light: 'app.web.light', dark: 'app.web.dark' } as const;

function Status({ kind, t, retry }: { kind: keyof typeof statusKeys; t: Translate; retry?: () => void }) {
  const Icon = kind === 'forbidden' ? LockKeyhole : kind === 'missing' ? CircleHelp : CircleAlert;
  return (
    <section className="state">
      <Icon aria-hidden="true" />
      <h1>{t(statusKeys[kind].title)}</h1>
      <p>{t(statusKeys[kind].detail)}</p>
      {retry
        ? <button className="primary" data-primary="true" type="button" onClick={retry}>{t('app.web.retry')}</button>
        : kind === 'forbidden'
          ? <a className="primary" data-primary="true" href="/console">{t('app.web.back')}</a>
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
  'app.web.back': 'Về bản cũ',
};
export const startup = translator(startupMessages);

function Address({ href, children, current }: { href: string; children: ReactNode; current?: boolean }) {
  return href.startsWith('/app/')
    ? <Link to={href.slice('/app'.length)} aria-current={current ? 'page' : undefined}>{children}</Link>
    : <a href={href}>{children}</a>;
}

export function App() {
  const [params] = useSearchParams();
  const project = params.get('project') ?? 'all';
  const frame = useQuery({
    queryKey: ['nav', project],
    queryFn: ({ signal }) => request<Frame>('/nav?' + new URLSearchParams({ project }), { signal }),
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
  const { pathname } = useLocation();
  const [params, setParams] = useSearchParams();
  const [theme, changeTheme] = useState(themePreference);
  const [undo, setUndo] = useState<{ previous: string; message: string }>();
  const localPath = '/app' + pathname;
  const screen = groups.flatMap(group => group.tabs ?? [])
    .find(tab => tab.href?.split('?')[0] === localPath);
  const email = nav.viewer?.email ?? '';
  const personalName = email.split('@')[0];
  const projects = nav.viewer?.projects ?? [];

  useEffect(() => { setTheme(theme); }, [theme]);

  return (
    <>
      <a className="skip" href="#main">{t('app.web.skip')}</a>
      <header className="top">
        <Link className="logo" to="/" aria-label="Listing Guard">
          <img width="28" height="28" src="/brand/logo/symbol.svg" alt="" />Listing Guard
        </Link>
        <select className="project" aria-label={t('app.web.project')} value={nav.project} onChange={event => {
          const next = new URLSearchParams(params);
          if (event.target.value === 'all') next.delete('project');
          else next.set('project', event.target.value);
          setParams(next);
        }}>
          <option value="all">{t('app.web.all')}</option>
          {projects.filter(project => project.enabled).map(project => <option value={project.id} key={project.id}>{project.name}</option>)}
        </select>
        <nav className="nav" aria-label={t('app.web.navigation')}>
          {groups.map(group => {
            const tabs = group.tabs ?? [];
            const first = tabs[0];
            if (!first?.href) return null;
            const current = tabs.some(tab => tab.href?.split('?')[0] === localPath);
            return (
              <div key={group.item?.code} className={current ? 'nav-group active' : 'nav-group'}>
                <Address href={first.href} current={screen === first}>{group.item?.label}
                  {group.counts?.map((count, index) => count > 0 && <span key={index} className="badge">{count}</span>)}
                </Address>
                {tabs.length > 1 && (
                  <details className="nav-more">
                    <summary aria-label={group.item?.label}>⌄</summary>
                    <ul>{tabs.slice(1).map(tab => tab.href && <li key={tab.item?.code}><Address href={tab.href} current={screen === tab}>{tab.item?.label}</Address></li>)}</ul>
                  </details>
                )}
              </div>
            );
          })}
        </nav>
        <Search project={nav.project ?? 'all'} t={t} />
        <details className="personal">
          <summary aria-label={t('app.web.personal')}>{personalName.slice(0, 1).toLocaleUpperCase(nav.locale)}</summary>
          <div className="personal-panel">
            <strong>{email}</strong><span>{nav.roleLabel}</span>
            <label>{t('app.web.theme')}
              <select value={theme} onChange={event => {
                const value = event.target.value;
                setUndo({ previous: theme, message: t(themeKeys[value as keyof typeof themeKeys]) });
                changeTheme(value);
              }}>
                {Object.entries(themeKeys).map(([value, key]) => <option value={value} key={value}>{t(key)}</option>)}
              </select>
            </label>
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
            {pathname === '/' && (nav.home?.startsWith('/app/')
              ? <Navigate replace to={nav.home.slice('/app'.length)} />
              : <ClassicLanding href={nav.home ?? '/console'} />)}
            {screen?.classicHref && <Waiting title={screen.item?.label ?? ''} classicHref={screen.classicHref} t={t} />}
            {pathname === '/_styleguide' && (nav.screens?.STYLE_GUIDE ? <StyleGuide t={t} /> : <Status kind="forbidden" t={t} />)}
            {pathname !== '/' && pathname !== '/_styleguide' && !screen && <Status kind="missing" t={t} />}
          </Suspense>
        </ErrorBoundary>
      </main>
      <div className="toast-host" aria-live="polite">
        {undo && <div className="toast"><span>{t('app.web.theme')} · {undo.message}</span>
          <button type="button" onClick={() => { changeTheme(undo.previous); setUndo(undefined); }}>{t('app.web.undo')}</button>
          <button type="button" aria-label={t('app.web.close')} onClick={() => setUndo(undefined)}>×</button>
        </div>}
      </div>
    </>
  );
}

function ClassicLanding({ href }: { href: string }) {
  useEffect(() => { window.location.replace(href); }, [href]);
  return null;
}
