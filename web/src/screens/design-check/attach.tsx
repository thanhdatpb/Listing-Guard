import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link } from 'react-router';
import { ApiError } from '../../api/client';
import type { DesignCheckAnswer, DesignCheckCandidates, Translate } from '../../api/client';
import { get, post } from '../shared';

export type Said = { text: string; error: boolean } | null;

/** Whether the server says that the design is not there for this person any more, or not theirs to change: somebody else did something with it meanwhile. */
export const outdated = (error: unknown) => error instanceof ApiError && (error.status === 403 || error.status === 404);

/**
 * Keeps the design on a listing of its project, found by its SKU: for a lead or an owner, and for the seller the design was given to. {@code done} hears that it
 * was attached, {@code changed} that what is shown of the design is out of date.
 */
export function Attach({ t, id, csrf, said, done, changed }: {
  t: Translate; id: string; csrf: string; said: (words: Said) => void; done: () => void; changed: () => void;
}) {
  const base = '/design-checks/' + encodeURIComponent(id);
  const [sku, setSku] = useState('');
  const [found, setFound] = useState<DesignCheckCandidates | null>(null);
  const [attached, setAttached] = useState('');
  const onError = (error: unknown) => {
    said({ text: t('app.designcheck.failed'), error: true });
    if (outdated(error)) changed();
  };
  const search = useMutation({
    mutationFn: (value: string) => get<DesignCheckCandidates>(base + '/listings?' + new URLSearchParams({ sku: value }), new AbortController().signal),
    onSuccess: setFound, onError,
  });
  const attach = useMutation({
    mutationFn: (listingId: string) => post<DesignCheckAnswer>(base + '/attach', { listingId }, csrf),
    onSuccess: answer => {
      said({ text: answer.notice, error: answer.outcome !== 'DONE' });
      if (answer.outcome === 'DONE' && answer.listingId) {
        setAttached(answer.listingId);
        done();
      } else changed();
    },
    onError,
  });
  const find = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    said(null);
    setAttached('');
    search.mutate(sku.trim());
  };
  return <>
    <p className="files-note">{t('app.designcheck.attach.text')}</p>
    <form className="files-actions" onSubmit={find} role="search">
      <label className="files-field">{t('app.designcheck.attach.sku')}
        <input type="text" name="sku" required value={sku} onChange={event => setSku(event.target.value)} autoComplete="off" />
      </label>
      <button type="submit" className="btn" disabled={search.isPending || !sku.trim()}>{t('app.designcheck.attach.find')}</button>
    </form>
    {found && (found.items.length === 0 ? <p className="files-note">{t('app.designcheck.attach.none')}</p>
      : <ul className="design-check-candidates">{found.items.map(item => <li key={item.listingId}>
        <span><strong>{item.sku}</strong> · {item.account} · {item.marketplace}</span>
        {attached === item.listingId
          ? <Link to={'/listings/' + encodeURIComponent(item.listingId)}>{t('app.designcheck.attach.open')}</Link>
          : <button type="button" className="btn btn-small" disabled={attach.isPending} onClick={() => { said(null); attach.mutate(item.listingId); }}>
            {t('app.designcheck.attach.submit')}</button>}
      </li>)}</ul>)}
  </>;
}
