import { useState } from 'react';
import type { FormEvent } from 'react';
import type { ListingConflictRow, ListingPage, ListingPageColumn, Translate } from '../../api/client';
import { button, field, fill } from '../shared';

/** How a counter counts: characters are code points (an emoji is one), search terms are UTF-8 bytes, as the checks count them. */
export function size(text: string, mode: string | null | undefined): number {
  return mode === 'bytes' ? new TextEncoder().encode(text).length : Array.from(text).length;
}

export function Counter({ value, column, t }: { value: string; column: ListingPageColumn; t: Translate }) {
  if (!column.mode) return null;
  const used = size(value, column.mode);
  const limit = column.limit ?? null;
  const bytes = column.mode === 'bytes';
  const text = limit === null
    ? fill(t(bytes ? 'app.listing.counter.bytes.free' : 'app.listing.counter.chars.free'), used)
    : fill(t(bytes ? 'app.listing.counter.bytes' : 'app.listing.counter.chars'), used, limit);
  return <span className="listing-count" data-over={limit !== null && used > limit ? 'true' : undefined}>{text}</span>;
}

/** One cell the person may type into: a line, or a box for a long text, its counter, and the way to open a long one wider. */
export function CellEditor({ id, value, column, label, long, onChange, onBlur, onExpand, t }: {
  id: string; value: string; column: ListingPageColumn; label: string; long: boolean;
  onChange: (text: string) => void; onBlur: () => void; onExpand?: () => void; t: Translate;
}) {
  return <div className="listing-edit">
    {long
      ? <textarea id={id} aria-label={label} value={value} rows={3} className={field} onChange={event => onChange(event.target.value)} onBlur={onBlur} />
      : <input id={id} aria-label={label} type="text" value={value} className={field} onChange={event => onChange(event.target.value)} onBlur={onBlur} />}
    <Counter value={value} column={column} t={t} />
    {long && onExpand && <button type="button" className="listing-link" onClick={onExpand}>{t('app.listing.edit.expand')}</button>}
  </div>;
}

/** What two people changed, cell by cell. Nothing was written: the person decides, with both texts in front of them. */
export function Conflict({ rows, onTake, onKeep, t }: { rows: ListingConflictRow[]; onTake: () => void; onKeep: () => void; t: Translate }) {
  return <section className="files-card listing-conflict" role="alert" aria-label={t('app.listing.conflict.title')}>
    <h2>{t('app.listing.conflict.title')}</h2>
    {rows.map(row => <div key={row.id} className="files-scroll" tabIndex={0} role="region" aria-label={row.sku}>
      <table>
        <caption>{row.sku}</caption>
        <thead><tr>
          <th scope="col">{t('app.listing.conflict.cell')}</th><th scope="col">{t('app.listing.conflict.base')}</th>
          <th scope="col">{t('app.listing.conflict.yours')}</th><th scope="col">{t('app.listing.conflict.theirs')}</th>
        </tr></thead>
        <tbody>{row.cells.map(cell => <tr key={cell.key}>
          <th scope="row">{cell.label}</th>
          <td>{cell.base ?? '—'}</td>
          <td data-changed={cell.yoursChanged || undefined}>{cell.yours}</td>
          <td data-changed={cell.theirsChanged || undefined}>{cell.theirs}</td>
        </tr>)}</tbody>
      </table>
    </div>)}
    <div className="files-actions">
      <button type="button" className={button} onClick={onTake}>{t('app.listing.conflict.reload')}</button>
      <button type="button" className={button} onClick={onKeep}>{t('app.listing.conflict.keep')}</button>
    </div>
  </section>;
}

/** The item id, the store and the live status of a listing that stands alone, saved with the version of its row. */
export function Market({ market, editable, busy, onSave, t }: {
  market: NonNullable<ListingPage['marketplace']>; editable: boolean; busy: boolean;
  onSave: (value: { itemId: string; storeName: string; liveStatus: string }) => void; t: Translate;
}) {
  const [itemId, setItemId] = useState(market.itemId);
  const [storeName, setStoreName] = useState(market.storeName);
  const [liveStatus, setLiveStatus] = useState(market.liveStatus);
  const submit = (event: FormEvent) => {
    event.preventDefault();
    onSave({ itemId, storeName, liveStatus });
  };
  const status = market.liveStatuses.find(item => item.code === market.liveStatus)?.label ?? t('app.listing.market.unknown');
  return <section className="files-card" aria-label={t('app.listing.market.title')}>
    <h2>{t('app.listing.market.title')}</h2>
    {editable
      ? <form className="listing-market" onSubmit={submit}>
        <label>{t('app.listing.market.item')} <input className={field} value={itemId} maxLength={32767} onChange={event => setItemId(event.target.value)} /></label>
        <label>{t('app.listing.market.store')} <input className={field} value={storeName} maxLength={32767} onChange={event => setStoreName(event.target.value)} /></label>
        <label>{t('app.listing.market.status')}
          <select className={field} value={liveStatus} onChange={event => setLiveStatus(event.target.value)}>
            <option value="">{t('app.listing.market.unknown')}</option>
            {market.liveStatuses.map(item => <option key={item.code} value={item.code}>{item.label}</option>)}
          </select>
        </label>
        <button type="submit" className={button} disabled={busy}>{t('app.listing.market.save')}</button>
      </form>
      : <dl className="listing-fields">
        <div><dt>{t('app.listing.market.item')}</dt><dd>{market.itemId || t('app.listing.market.unknown')}</dd></div>
        <div><dt>{t('app.listing.market.store')}</dt><dd>{market.storeName || t('app.listing.market.unknown')}</dd></div>
        <div><dt>{t('app.listing.market.status')}</dt><dd>{status}</dd></div>
      </dl>}
  </section>;
}
