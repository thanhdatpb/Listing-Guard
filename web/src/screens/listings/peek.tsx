import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import { ApiError } from '../../api/client';
import type { ListingFindings, ListingHistory, ListingIndex, ListingPage, ListingSaved, Translate } from '../../api/client';
import { Skeleton } from '../../ui/Skeleton';
import { Sheet } from '../../ui/Sheet';
import { levelPill } from '../../ui/level';
import { get, post } from '../shared';

type Row = ListingIndex['rows'][number];
type AmazonItem = { sku: string; severity: string; code: string | null; message: string; field: string | null; edited: boolean; hint: string | null; rawLevel: string | null };

const at = (id: string, rest = '') => '/listings/' + encodeURIComponent(id) + rest;

const useListing = (id: string) => useQuery<ListingPage>({ queryKey: ['listing', 'peek', id], queryFn: ({ signal }) => get<ListingPage>(at(id), signal), retry: false });

/** The title of one listing as an input, saved through the same edit as its page, so the hash, the audit and the history follow. */
export function TitleEdit({ row, csrf, t, onClose, onSaved }: { row: Row; csrf: string; t: Translate; onClose: () => void; onSaved: (title: string) => void }) {
  const listing = useListing(row.id);
  const [typed, setTyped] = useState<string | null>(null);
  const client = useQueryClient();
  const column = listing.data?.titleColumn ?? null;
  const index = listing.data?.columns.findIndex(item => item.key === column) ?? -1;
  const own = listing.data?.rows.find(item => item.id === row.id);
  const value = typed ?? (index >= 0 ? own?.cells[index]?.value ?? '' : '');
  const locked = !!listing.data && (index < 0 || !own?.editable || !own.cells[index]?.editable);
  const save = useMutation({
    mutationFn: () => post<ListingSaved>(at(row.id, '/save'), { rows: [{ id: row.id, version: own!.version, values: { [column!]: value } }] }, csrf),
    onSuccess: result => {
      if (result.outcome === 'CONFLICT' || result.outcome === 'REJECTED') return;
      void client.invalidateQueries({ queryKey: ['listing'] });
      if (result.outcome === 'SAVED') onSaved(value); else onClose();
    },
  });
  const refused = save.data && (save.data.outcome === 'CONFLICT' || save.data.outcome === 'REJECTED') ? save.data.notice : null;
  return <form className="listing-title-edit" onSubmit={event => { event.preventDefault(); if (!locked && own && value.trim() !== '') save.mutate(); }}
    onKeyDown={event => { if (event.key === 'Escape') { event.preventDefault(); onClose(); } }}>
    <input className="control" autoFocus value={value} aria-label={t('app.listings.title.label')} disabled={!listing.data || locked}
      onChange={event => setTyped(event.target.value)} />
    <button type="submit" className="btn btn-small" disabled={!own || locked || save.isPending || value.trim() === ''}>{t('app.listings.title.save')}</button>
    <button type="button" className="btn btn-small btn-quiet" onClick={onClose}>{t('app.listings.cancel')}</button>
    {(listing.error || locked) && <span role="alert">{t('app.listings.title.locked')}</span>}
    {refused && <span role="alert">{refused}</span>}
    {save.error && <span role="alert">{t('app.web.failed')}</span>}
  </form>;
}

/** One listing beside the list: what it says, what the checks found on the current content and how it changed. Its page stays one press away. */
export function Peek({ row, t, csrf, checking, onRecheck, onClose }: { row: Row; t: Translate; csrf: string; checking: boolean; onRecheck?: () => void; onClose: () => void }) {
  const listing = useListing(row.id);
  const client = useQueryClient();
  const amazon = useQuery<AmazonItem[]>({ queryKey: ['listing', 'amazon', row.id], retry: false,
    queryFn: ({ signal }) => get<AmazonItem[]>('/feed-reports/listings/' + encodeURIComponent(row.id), signal) });
  const draft = useMutation({ mutationFn: () => post<object>(at(row.id, '/status'), { to: 'DRAFT', open: false, reason: '' }, csrf),
    onSuccess: () => { void client.invalidateQueries({ queryKey: ['listing'] }); void client.invalidateQueries({ queryKey: ['listings'] }); } });
  const findings = useQuery<ListingFindings>({ queryKey: ['listing', 'findings', row.id, row.id], retry: false,
    queryFn: ({ signal }) => get<ListingFindings>(at(row.id, '/findings/' + encodeURIComponent(row.id)), signal) });
  const history = useQuery<ListingHistory>({ queryKey: ['listing', 'history', row.id], retry: false,
    queryFn: ({ signal }) => get<ListingHistory>(at(row.id, '/history'), signal) });
  const page = listing.data;
  const own = page?.rows.find(item => item.id === row.id);
  const content = page && own ? page.columns.map((column, index) => ({ column, value: own.cells[index]?.value ?? '' }))
    .filter(item => item.value !== '' && item.column.mode !== null) : [];
  const failed = (error: unknown) => <p role="alert">{t(error instanceof ApiError && error.status === 403 ? 'app.listings.forbidden' : 'app.web.failed')}</p>;
  const wait = <Skeleton label={t('app.web.loading')} />;
  const found = findings.data;
  return <Sheet title={row.title || row.sku} close={t('app.web.close')} onClose={onClose}>
    <p><span className={levelPill[row.level.code]}>{row.level.label}</span> <span className="text-ink-muted">{row.sku} · {row.account.name}</span></p>
    <div className="flex flex-wrap items-center gap-2">
      {onRecheck && <button type="button" className="btn btn-small" disabled={checking} onClick={onRecheck}>{t('app.listings.bulk.recheck')}</button>}
      <Link className="btn btn-small" to={at(row.id)}>{t('app.listings.drawer.full')}</Link>
    </div>
    <section><h3>{t('app.listings.drawer.content')}</h3>
      {listing.error ? failed(listing.error) : !page ? wait
        : <dl>{content.map(item => <div key={item.column.key}><dt>{item.column.label}</dt><dd>{item.value}</dd></div>)}</dl>}
    </section>
    <section><h3>{t('app.listings.drawer.findings')}</h3>
      {findings.error ? failed(findings.error) : !found ? wait
        : found.stale || !found.checkedAt ? <p>{t('app.listings.drawer.stale')}</p>
          : found.total === 0 ? <p>{t('app.listings.drawer.nofindings')}</p>
            : <ul>{found.groups.flatMap(group => group.findings.map((finding, index) => <li key={group.field + index}>
              <strong>{group.label}</strong><span>{finding.level} · {finding.message}</span>
              {finding.suggestion && <span className="text-ink-muted">{finding.suggestion}</span>}
            </li>))}</ul>}
    </section>
    <section><h3>{t('app.feed.listing.results')}</h3>
      {amazon.error ? failed(amazon.error) : !amazon.data ? wait : amazon.data.length === 0 ? <p>{t('app.feed.listing.none')}</p>
        : <><ul>{amazon.data.map((item, index) => <li key={index}>
          <strong>{item.severity}{item.code && ' · ' + item.code}</strong>{item.rawLevel && <> ({t('app.feed.unknown.level')}: {item.rawLevel})</>} · {item.message}
          {item.field && <> · {item.field}</>}{item.hint && <> · {item.hint}</>}{item.edited && <> · {t('app.feed.edited')}</>}
        </li>)}</ul>
        {amazon.data.some(item => item.severity === 'ERROR' && !item.edited) && <button type="button" className="btn btn-small"
          disabled={draft.isPending} onClick={() => draft.mutate()}>{t('app.feed.draft')}</button>}
        {draft.error && failed(draft.error)}</>}
    </section>
    <section><h3>{t('app.listings.drawer.history')}</h3>
      {history.error ? failed(history.error) : !history.data ? wait
        : history.data.versions.length === 0 ? <p>{t('app.listings.drawer.nohistory')}</p>
          : <ul>{history.data.versions.slice(0, 8).map(version => <li key={version.version}>
            <span>{version.kind} · {version.status}</span><span className="text-ink-muted">{version.by} · {version.when}</span>
          </li>)}</ul>}
    </section>
  </Sheet>;
}
