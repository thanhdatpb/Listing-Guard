import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router';
import { App, ErrorBoundary, startup } from './App';
import './styles/app.css';

const queryClient = new QueryClient();
createRoot(document.getElementById('root')!).render(
  <ErrorBoundary fallback={<main><h1>{startup('app.web.failed')}</h1><a className="primary" href="/app">{startup('app.web.retry')}</a></main>}>
    <QueryClientProvider client={queryClient}>
      <BrowserRouter basename="/app"><App /></BrowserRouter>
    </QueryClientProvider>
  </ErrorBoundary>,
);
