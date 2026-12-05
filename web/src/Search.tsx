import { useQuery } from '@tanstack/react-query';
import { Search as SearchIcon, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import type { Translate } from './api/client';
import { loginAddress } from './api/client';

async function findListings(text: string, project: string, signal: AbortSignal) {
  const query = new URLSearchParams({ q: text, project });
  const response = await fetch('/console/workspace/search?' + query, { signal });
  if (response.redirected && new URL(response.url).pathname === '/login') {
    window.location.assign(loginAddress(window.location));
    return [];
  }
  if (!response.ok) throw new Error(String(response.status));
  const fragment = new DOMParser().parseFromString(await response.text(), 'text/html');
  return [...fragment.querySelectorAll('a')].flatMap(link => {
    const href = link.getAttribute('href');
    return href?.startsWith('/console/') ? [{
      href, label: link.querySelector('.lg-palette__main')?.textContent ?? '', title: link.getAttribute('title') ?? '',
    }] : [];
  });
}

export function Search({ project, t }: { project: string; t: Translate }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const [text, setText] = useState('');
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(false);
  const results = useQuery({
    queryKey: ['search', query, project],
    queryFn: ({ signal }) => findListings(query, project, signal),
    enabled: active && query.length >= 2,
    retry: false,
  });

  function open() {
    dialog.current?.showModal();
    input.current?.focus();
    setActive(true);
  }

  useEffect(() => {
    function shortcut(event: KeyboardEvent) {
      if ((event.ctrlKey || event.metaKey) && !event.altKey && !event.shiftKey && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        if (dialog.current?.open) dialog.current.close();
        else open();
      }
    }
    document.addEventListener('keydown', shortcut);
    return () => document.removeEventListener('keydown', shortcut);
  }, []);

  useEffect(() => {
    const timer = window.setTimeout(() => setQuery(text.trim()), 150);
    return () => window.clearTimeout(timer);
  }, [text]);

  return (
    <>
      <button type="button" className="search" aria-keyshortcuts="Control+K Meta+K" onClick={open}>
        <SearchIcon size={16} aria-hidden="true" /><span>{t('app.web.search')}</span><kbd>Ctrl K</kbd>
      </button>
      <dialog ref={dialog} className="palette" aria-labelledby="search-title" onClose={() => { setActive(false); setText(''); setQuery(''); }}>
        <header>
          <h2 id="search-title">{t('app.web.search.label')}</h2>
          <button type="button" aria-label={t('app.web.close')} onClick={() => dialog.current?.close()}><X size={18} /></button>
        </header>
        <input ref={input} type="search" aria-label={t('app.web.search.label')} placeholder={t('app.web.search')} value={text}
          maxLength={100} onChange={event => setText(event.target.value)} />
        {query.length >= 2 && (
          <div aria-live="polite">
            {results.isLoading && <p>{t('app.web.search.loading')}</p>}
            {results.isError && <p>{t('app.web.failed.detail')}</p>}
            {results.data?.length === 0 && <p>{t('app.web.search.empty')}</p>}
            <ul>{results.data?.map(hit => <li key={hit.href}><a href={hit.href}>{hit.label} <span>{hit.title}</span></a></li>)}</ul>
          </div>
        )}
      </dialog>
    </>
  );
}
