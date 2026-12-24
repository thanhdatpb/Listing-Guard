import { useState } from 'react';
import type { FormEvent } from 'react';
import type { ListingOperated, ListingOperationBody, ListingPage, Translate } from '../../api/client';
import { button, field, fill } from '../shared';

export type Move = { to: 'READY' | 'DRAFT'; open: boolean; reason: string };

/** Ready to export or back to a draft. An administrator may open what the gate holds back, with a reason; what was typed is saved or dropped first. */
export function Status({ page, busy, dirty, onMove, t }: { page: ListingPage; busy: boolean; dirty: boolean; onMove: (move: Move) => void; t: Translate }) {
  const draft = page.header.status.code === 'DRAFT';
  const held = page.gate.active && page.gate.lines.length > 0 && page.can.openGate;
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const needsReason = open && reason.trim() === '';
  return <div className="listing-tool" role="group" aria-label={t('app.listing.status.title')}>
    {draft
      ? <>
        {held && <label className="listing-check"><input type="checkbox" checked={open} onChange={event => setOpen(event.target.checked)} /> {t('app.listing.status.open')}</label>}
        {held && open && <label>{t('app.listing.status.reason')}
          <input className={field} value={reason} maxLength={page.gate.reasonMax} onChange={event => setReason(event.target.value)} />
        </label>}
        <button type="button" className={button} disabled={busy || dirty || needsReason} onClick={() => onMove({ to: 'READY', open: held && open, reason })}>
          {busy ? t('app.listing.status.working') : t('app.listing.status.ready')}</button>
      </>
      : <button type="button" className={button} disabled={busy || dirty} onClick={() => onMove({ to: 'DRAFT', open: false, reason: '' })}>
        {busy ? t('app.listing.status.working') : t('app.listing.status.draft')}</button>}
    {dirty && <span className="files-note">{t('app.listing.status.needsave')}</span>}
  </div>;
}

/** Who is responsible: a person of the project, or nobody. For a set it is one person for every listing of it. */
export function Owner({ page, busy, onSave, t }: { page: ListingPage; busy: boolean; onSave: (owner: string) => void; t: Translate }) {
  const current = page.header.ownerId ?? '';
  const [value, setValue] = useState(current);
  const submit = (event: FormEvent) => {
    event.preventDefault();
    onSave(value);
  };
  return <form className="listing-tool" onSubmit={submit}>
    <label>{t('app.listing.owner.change')}
      <select className={field} value={value} onChange={event => setValue(event.target.value)}>
        <option value="">{t('app.listing.owner.nobody')}</option>
        {page.owners.map(person => <option key={person.code} value={person.code}>{person.label}</option>)}
      </select>
    </label>
    <button type="submit" className={button} disabled={busy || value === current}>{t('app.listing.owner.save')}</button>
  </form>;
}

/** The columns of the grid of a set: the ones every grid has are always there, the others are the person's choice for this template. */
export function Columns({ page, busy, onSave, t }: { page: ListingPage; busy: boolean; onSave: (keys: string[]) => void; t: Translate }) {
  const [keys, setKeys] = useState(() => page.choices.filter(choice => choice.shown && !choice.fixed).map(choice => choice.key));
  const toggle = (key: string) => setKeys(current => current.includes(key) ? current.filter(item => item !== key) : [...current, key]);
  const submit = (event: FormEvent) => {
    event.preventDefault();
    onSave(keys);
  };
  return <details className="files-card listing-columns">
    <summary>{t('app.listing.columns.title')}</summary>
    <form onSubmit={submit}>
      <p className="files-note">{t('app.listing.columns.hint')}</p>
      <ul className="listing-choices">{page.choices.map(choice => <li key={choice.key}>
        <label><input type="checkbox" checked={choice.fixed || keys.includes(choice.key)} disabled={choice.fixed} onChange={() => toggle(choice.key)} /> {choice.label}
          {choice.target && <span className="files-note"> {choice.target}</span>}</label>
      </li>)}</ul>
      <button type="submit" className={button} disabled={busy}>{t('app.listing.columns.save')}</button>
    </form>
  </details>;
}

/** Stopping children: the ones chosen in the grid stay in the set with their history, nothing is deleted, and the next export of the set can say so. */
export function Stop({ count, busy, dirty, onStop, t }: { count: number; busy: boolean; dirty: boolean; onStop: (to: 'stop' | 'resume') => void; t: Translate }) {
  return <div className="listing-tool" role="group" aria-label={t('app.listing.stop.title')}>
    <span className="files-note">{count === 0 ? t('app.listing.stop.hint') : fill(t('app.listing.stop.count'), count)}</span>
    <button type="button" className={button} disabled={busy || dirty || count === 0} onClick={() => onStop('stop')}>{t('app.listing.stop.do')}</button>
    <button type="button" className={button} disabled={busy || dirty || count === 0} onClick={() => onStop('resume')}>{t('app.listing.stop.resume')}</button>
    {dirty && <span className="files-note">{t('app.listing.status.needsave')}</span>}
  </div>;
}

/** Deleting a listing that stands alone: it asks once more, because the listing leaves the lists. */
export function Delete({ busy, dirty, onDelete, t }: { busy: boolean; dirty: boolean; onDelete: () => void; t: Translate }) {
  const [asking, setAsking] = useState(false);
  return <div className="listing-tool" role="group" aria-label={t('app.listing.delete.title')}>
    {asking ? <>
      <span role="alert">{t('app.listing.delete.ask')}</span>
      <button type="button" className={button} data-primary="true" disabled={busy} onClick={onDelete}>{t('app.listing.delete.confirm')}</button>
      <button type="button" className={button} onClick={() => setAsking(false)}>{t('app.listing.delete.cancel')}</button>
    </> : <button type="button" className={button} disabled={busy || dirty} onClick={() => setAsking(true)}>{t('app.listing.delete.do')}</button>}
  </div>;
}

type Op = ListingOperationBody['op'];

/**
 * The operations on one column of a set: the same value for every child, one cell copied to the set, or the column filled from a template of text. The server
 * says what would change; the person puts the values in the grid, where they are saved or tested like anything typed.
 */
export function Operations({ page, busy, preview, onPreview, onApply, onCancel, t }: {
  page: ListingPage; busy: boolean; preview: ListingOperated | null;
  onPreview: (body: Omit<ListingOperationBody, 'edit'>) => void; onApply: () => void; onCancel: () => void; t: Translate;
}) {
  const columns = page.columns.filter((_, index) => page.rows.some(row => row.cells[index]?.editable));
  const [column, setColumn] = useState(columns[0]?.key ?? '');
  const [op, setOp] = useState<Op>('common');
  const [value, setValue] = useState('');
  const [template, setTemplate] = useState('');
  const [row, setRow] = useState(page.rows[0]?.id ?? '');
  const submit = (event: FormEvent) => {
    event.preventDefault();
    onPreview({ op, column, value, template, row, cause: null });
  };
  const shown = preview ? preview.changes.slice(0, preview.limit) : [];
  return <details className="files-card listing-ops">
    <summary>{t('app.listing.ops.title')}</summary>
    <form className="listing-tool" onSubmit={submit}>
      <label>{t('app.listing.ops.column')}
        <select className={field} value={column} onChange={event => setColumn(event.target.value)}>
          {columns.map(item => <option key={item.key} value={item.key}>{item.label}</option>)}
        </select>
      </label>
      <label>{t('app.listing.ops.how')}
        <select className={field} value={op} onChange={event => setOp(event.target.value as Op)}>
          <option value="common">{t('app.listing.ops.op.common')}</option>
          <option value="pattern">{t('app.listing.ops.op.pattern')}</option>
          <option value="cell">{t('app.listing.ops.op.cell')}</option>
        </select>
      </label>
      {op === 'common' && <label>{t('app.listing.ops.value')}
        <input className={field} value={value} onChange={event => setValue(event.target.value)} />
      </label>}
      {op === 'pattern' && <label>{t('app.listing.ops.template')}
        <input className={field} value={template} placeholder="{base} - {color}" onChange={event => setTemplate(event.target.value)} />
        <span className="files-note">{t('app.listing.ops.template.hint')}</span>
      </label>}
      {op === 'cell' && <label>{t('app.listing.ops.row')}
        <select className={field} value={row} onChange={event => setRow(event.target.value)}>
          {page.rows.map(item => <option key={item.id} value={item.id}>{item.sku}</option>)}
        </select>
      </label>}
      <button type="submit" className={button} disabled={busy || column === ''}>{t('app.listing.ops.preview')}</button>
    </form>
    {preview && <div className="listing-preview" aria-live="polite">
      <p>{preview.notice} {fill(t('app.listing.ops.count'), preview.changes.length)}</p>
      {preview.problems.length > 0 && <ul className="files-warn">{preview.problems.map((problem, index) => <li key={index}>{problem.sku && <b>{problem.sku}: </b>}{problem.text}</li>)}</ul>}
      {shown.length > 0 && <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.listing.ops.result')}>
        <table>
          <thead><tr><th scope="col">{t('app.listing.col.row')}</th><th scope="col">{t('app.listing.ops.before')}</th><th scope="col">{t('app.listing.ops.after')}</th></tr></thead>
          <tbody>{shown.map(change => <tr key={change.row + change.column}>
            <th scope="row">{change.sku}</th><td>{change.before}</td><td>{change.after}</td>
          </tr>)}</tbody>
        </table>
      </div>}
      {preview.changes.length > shown.length && <p className="files-note">{fill(t('app.listing.ops.more'), preview.changes.length - shown.length)}</p>}
      <div className="files-actions">
        <button type="button" className={button} data-primary="true" disabled={preview.changes.length === 0} onClick={onApply}>{t('app.listing.ops.apply')}</button>
        <button type="button" className={button} onClick={onCancel}>{t('app.listing.ops.cancel')}</button>
      </div>
    </div>}
  </details>;
}
