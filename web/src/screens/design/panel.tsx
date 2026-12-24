import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { Design, DesignAnswer, DesignDetail, ListingImages, Translate } from '../../api/client';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, get, post } from '../shared';
import '../files.css';
import './design.css';

const source = (listing: string, asset: string) => '/app-api/listings/' + encodeURIComponent(listing) + '/images/' + encodeURIComponent(asset) + '/file';

/**
 * The printed design of a listing (ADR-107): the text, what changed since the approval, the pictures with what was read from them, and the confirmation by
 * a person. Nothing is asked for before the section is open. {@code stamp} changes when the page it is on read the listing again.
 */
export default function DesignPanel({ id, csrf, t, open: openAtFirst = false, stamp = 0, onChanged }: {
  id: string; csrf: string; t: Translate; open?: boolean; stamp?: number; onChanged?: () => void;
}) {
  const client = useQueryClient();
  const [open, setOpen] = useState(openAtFirst);
  const [row, setRow] = useState('');
  const [said, setSaid] = useState<{ done: boolean; text: string } | null>(null);
  const view = useQuery({
    queryKey: ['design', id, row, stamp],
    queryFn: ({ signal }) => get<Design>('/listings/' + encodeURIComponent(id) + '/design' + (row ? '?row=' + encodeURIComponent(row) : ''), signal),
    enabled: open,
    placeholderData: keepPreviousData,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const design = view.data;
  const detail = design?.selected;
  const images = useQuery({
    queryKey: ['design', id, 'images', detail?.id, stamp],
    queryFn: ({ signal }) => get<ListingImages>('/listings/' + encodeURIComponent(detail?.id ?? '') + '/images', signal),
    enabled: open && !!detail && detail.pictures.count > 0,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const write = useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) =>
      post<DesignAnswer>('/listings/' + encodeURIComponent(detail?.id ?? '') + '/design' + path, body, csrf),
    onSuccess: async answer => {
      setSaid({ done: answer.outcome === 'DONE', text: answer.notice });
      await client.invalidateQueries({ queryKey: ['design'] });
      onChanged?.();
    },
    onError: () => setSaid({ done: false, text: t('app.design.failed') }),
  });

  return <details className="files-card design" open={open} onToggle={event => setOpen(event.currentTarget.open)}>
    <summary>{t('app.design.title')}</summary>
    {open && view.isLoading && <Skeleton label={t('app.web.loading')} />}
    {view.error && <p className="files-error" role="alert">{t('app.design.failed')}</p>}
    {design && detail && <div className="design-body">
      {design.required && <p className="files-note">{t('app.design.required')}</p>}
      {design.rows.length > 1 && <label className="files-field">{t('app.design.row')}
        <select className={field} value={detail.id} onChange={event => { setRow(event.target.value); setSaid(null); }}>
          {design.rows.map(line => <option key={line.id} value={line.id}>{line.sku} · {line.state.label}</option>)}
        </select></label>}
      <p className="design-states"><span className="design-chip" data-state={detail.textState.code}>{detail.textState.label}</span>
        <span className="design-chip" data-state={detail.state.code}>{detail.state.label}</span></p>
      {said && <p className={said.done ? 'files-note' : 'files-error'} role={said.done ? 'status' : 'alert'}>{said.text}</p>}
      {detail.warnings.length > 0 && <ul className="files-warn design-warnings">{detail.warnings.map(warning => <li key={warning.code}>{warning.label}</li>)}</ul>}
      <Text detail={detail} t={t} />
      <Pictures detail={detail} images={images.data} failed={!!images.error} t={t} />
      <p className="files-note">{t('app.design.limits')}</p>
      <div className="files-actions">
        {detail.canDeclare && <button type="button" className={button} disabled={write.isPending}
          onClick={() => write.mutate({ path: '/no-text', body: { declared: !detail.noText } })}>
          {t(detail.noText ? 'app.design.undeclare' : 'app.design.declare')}</button>}
        {detail.canConfirm && <button type="button" className="primary" disabled={write.isPending || view.isFetching}
          onClick={() => write.mutate({ path: '/confirm', body: { identity: detail.identity } })}>{t('app.design.confirm')}</button>}
        {detail.canRevoke && <button type="button" className={button} disabled={write.isPending}
          onClick={() => write.mutate({ path: '/revoke', body: {} })}>{t('app.design.revoke')}</button>}
      </div>
      {detail.whyNot && <p className="files-note">{detail.whyNot}</p>}
      {detail.history.length > 0 && <>
        <h3>{t('app.design.history')}</h3>
        <ul className="design-history">{detail.history.map((decision, at) => <li key={at}>
          <span>{decision.outcome.label} · {decision.by} · {decision.at} · {fill(t('app.design.pictures.count'), decision.pictures)}</span>
          {decision.noText ? <span className="files-note">{t('app.design.notext')}</span> : <span className="design-text">{decision.text}</span>}
        </li>)}</ul>
      </>}
    </div>}
  </details>;
}

function Text({ detail, t }: { detail: DesignDetail; t: Translate }) {
  const changed = detail.diff.some(line => line.kind !== 'SAME');
  return <>
    <h3>{t('app.design.current')}</h3>
    {detail.text ? <p className="design-text">{detail.text}</p> : <p className="files-note">{detail.noText ? t('app.design.notext') : '—'}</p>}
    {detail.textConfirmed && <p className="files-note">{detail.textConfirmed}</p>}
    {detail.approved && <>
      <h3>{t('app.design.previous')}</h3>
      <p className="files-note">{detail.approvedAt}</p>
      {!detail.previousKnown ? <p className="files-note">{t('app.design.previous.unknown')}</p>
        : <>
          {detail.previousText ? <p className="design-text">{detail.previousText}</p> : <p className="files-note">—</p>}
          {changed && <>
            <h3>{t('app.design.changes')}</h3>
            <ul className="design-diff">{detail.diff.map((line, at) => <li key={at}>
              {line.kind === 'ADDED' ? <ins><span className="design-mark">+ {t('app.design.added')}</span> {line.text}</ins>
                : line.kind === 'REMOVED' ? <del><span className="design-mark">− {t('app.design.removed')}</span> {line.text}</del>
                  : <span>{line.text}</span>}
            </li>)}</ul>
          </>}
        </>}
    </>}
  </>;
}

function Pictures({ detail, images, failed, t }: { detail: DesignDetail; images?: ListingImages; failed: boolean; t: Translate }) {
  const { pictures } = detail;
  const notes = [
    pictures.addedSinceApproval.length > 0 && fill(t('app.design.pictures.added_approval'), pictures.addedSinceApproval.length),
    pictures.removedSinceApproval > 0 && fill(t('app.design.pictures.removed_approval'), pictures.removedSinceApproval),
    pictures.addedSinceReview.length > 0 && fill(t('app.design.pictures.added_review'), pictures.addedSinceReview.length),
    pictures.removedSinceReview > 0 && fill(t('app.design.pictures.removed_review'), pictures.removedSinceReview),
  ].filter((note): note is string => !!note);
  const added = new Set([...pictures.addedSinceApproval, ...pictures.addedSinceReview]);
  return <>
    <h3>{t('app.design.pictures')}</h3>
    {notes.map(note => <p key={note} className="files-warn">{note}</p>)}
    {pictures.count === 0 && <p className="files-note">{t('app.design.pictures.none')}</p>}
    {failed && <p className="files-warn">{t('app.design.pictures.unavailable')}</p>}
    {images && images.items.length > 0 && <ul className="design-pictures">{images.items.map((item, index) => <li key={item.id}>
      <a href={source(images.id, item.id)} target="_blank" rel="noopener noreferrer" aria-label={fill(t('app.images.open'), index + 1)}>
        <img src={source(images.id, item.id)} alt={fill(t('app.images.alt'), index + 1)} loading="lazy" width={150} height={200} /></a>
      <p><strong>{index + 1} · {item.kindLabel}</strong>{added.has(item.id) && <span className="design-chip" data-state="CHANGED">{t('app.design.picture.new')}</span>}</p>
      {item.text && <>
        <p className={item.text.status === 'DONE' ? 'files-note' : 'files-warn'}>{item.text.statusLabel}</p>
        {item.text.lines.length > 0 && <p className="design-text">{item.text.lines.map(line => line.text).join('\n')}</p>}
        {item.text.findings.map((finding, at) => <p key={at}><span className="listing-chip" data-severity={finding.severity}>{finding.level}</span> {finding.message}
          {finding.mark && <> <q>{finding.mark}</q></>}</p>)}
      </>}
    </li>)}</ul>}
  </>;
}
