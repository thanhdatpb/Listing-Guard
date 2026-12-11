import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { lazy, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router';
import { App, ErrorBoundary, startup } from './App';
import './styles/app.css';

const queryClient = new QueryClient();
// A page on the way in (/login, /console/start) carries its own view: it has no session, so no router and no call to /app-api.
const signIn = document.querySelector('meta[name="lg-sign-in"]')?.getAttribute('content');
const SignIn = lazy(() => import('./screens/sign-in'));
createRoot(document.getElementById('root')!).render(
  <ErrorBoundary fallback={<main><h1>{startup('app.web.failed')}</h1><a className="primary" href="/app">{startup('app.web.retry')}</a></main>}>
    {signIn
      ? <Suspense fallback={null}><SignIn view={JSON.parse(signIn)} /></Suspense>
      : (
        <QueryClientProvider client={queryClient}>
          <BrowserRouter basename="/app"><App /></BrowserRouter>
        </QueryClientProvider>
      )}
  </ErrorBoundary>,
);
