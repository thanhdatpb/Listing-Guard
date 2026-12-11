import { useQuery } from '@tanstack/react-query';
import { Search as SearchIcon, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import type { KeyboardEvent, MouseEvent } from 'react';
import { useNavigate } from 'react-router';
import { request } from './api/client';
import type { SearchHit, Translate } from './api/client';

export type Page = { href: string; label: string };

/**
 * Quick search (ADR-075): Ctrl or Cmd + K, also while typing. The pages offered are the links of the person's own menu, so nobody is offered a page their menu
 * does not have; the listings come from the server, which keeps them to the projects the person may see. Arrows choose, Enter opens, Escape closes and the
 * native dialog gives the focus back.
 */
export function Search({ project, pages, t }: { project: string; pages: readonly Page[]; t: Translate }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const navigate = useNavigate();
  const [text, setText] = useState('');
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(false);
  const [chosen, setChosen] = useState(0);
  const results = useQuery({
    queryKey: ['search', query, project],
    queryFn: ({ signal }) => request<{ data: { hits: SearchHit[] } }>('/search?' + new URLSearchParams({ q: query, project }), { signal })
      .then(body => body.data.hits),
    enabled: active && query.length >= 2,
    retry: false,
  });

  const wanted = text.trim().toLocaleLowerCase();
  const options = [
    ...pages.filter(page => page.label.toLocaleLowerCase().includes(wanted)).map(page => ({ href: page.href, label: page.label, note: '' })),
    ...(query.length >= 2 ? results.data ?? [] : []).map(hit => ({ href: hit.href, label: hit.sku, note: hit.note })),
  ];
  const current = Math.min(chosen, options.length - 1);

  function open() {
    dialog.current?.showModal();
    input.current?.focus();
    setActive(true);
  }

  function go(href: string) {
    dialog.current?.close();
    if (href.startsWith('/app/')) void navigate(href.slice('/app'.length));
    else window.location.assign(href);
  }

  function keys(event: KeyboardEvent) {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      if (options.length > 0) setChosen((current + (event.key === 'ArrowDown' ? 1 : -1) + options.length) % options.length);
    } else if (event.key === 'Enter' && options[current]) {
      event.preventDefault();
      go(options[current].href);
    } else if (event.key === 'Escape') {
      // a search field would only clear itself on the first press
      event.preventDefault();
      dialog.current?.close();
    }
  }

  function press(event: MouseEvent, href: string) {
    // a click with a modifier or the middle button stays the browser's: a new tab
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.button !== 0) return;
    event.preventDefault();
    go(href);
  }

  useEffect(() => {
    function shortcut(event: globalThis.KeyboardEvent) {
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
      <dialog ref={dialog} className="palette" aria-labelledby="search-title" onClose={() => { setActive(false); setText(''); setQuery(''); setChosen(0); }}>
        <header>
          <h2 id="search-title">{t('app.web.search.label')}</h2>
          <button type="button" aria-label={t('app.web.close')} onClick={() => dialog.current?.close()}><X size={18} /></button>
        </header>
        <input ref={input} type="search" role="combobox" aria-expanded={options.length > 0} aria-controls="search-options" aria-autocomplete="list"
          aria-activedescendant={options[current] ? `search-option-${current}` : undefined} aria-label={t('app.web.search.label')}
          placeholder={t('app.web.search')} value={text} maxLength={100} onKeyDown={keys}
          onChange={event => { setText(event.target.value); setChosen(0); }} />
        <ul id="search-options" role="listbox" aria-label={t('app.web.search.label')}>
          {options.map((option, index) => <li key={option.href} role="presentation">
            <a id={`search-option-${index}`} role="option" aria-selected={index === current} tabIndex={-1} href={option.href}
              onClick={event => press(event, option.href)}>{option.label} <span>{option.note}</span></a>
          </li>)}
        </ul>
        <div aria-live="polite">
          {query.length >= 2 && results.isLoading && <p>{t('app.web.search.loading')}</p>}
          {query.length >= 2 && results.isError && <p>{t('app.web.failed.detail')}</p>}
          {query.length >= 2 && results.data && options.length === 0 && <p>{t('app.web.search.empty')}</p>}
        </div>
      </dialog>
    </>
  );
}
