import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link } from 'react-router';
import type { TakedownReport, Takedowns, TakenDownMatch, Translate } from '../api/client';
import { fill } from '../screens/shared';
import './takedowns.css';

/** What a picture came to against the designs that were taken down (ADR-119); the way to that one is there only for a person who may see it. */
export function TakenDownNote({ t, match }: { t: Translate; match: TakenDownMatch }) {
  return <p className="takedown-match"><span className="listing-chip" data-risk={match.level}>{match.levelLabel}</span> <span>{match.message}</span>
    {match.href && <> <Link to={match.href}>{t('app.takedown.open')}</Link></>}</p>;
}

/**
 * "Đã bị gỡ" of a listing or a design check (ADR-119): what was said and taken back, and, for a lead or an owner, the form to say it. {@code pictures} are those of
 * a listing: only its designs are chosen to begin with, for another picture can be a size chart that many listings use, and {@code elsewhere} says beside each in how
 * many others the same file is; a design check has one picture and shows none.
 */
export function TakedownsBlock({ t, takedowns, pictures = [], busy, record, undo }: {
  t: Translate; takedowns: Takedowns; pictures?: { id: string; label: string; design: boolean; elsewhere?: string | null }[]; busy: boolean;
  record: (report: TakedownReport) => void; undo: (id: string) => void;
}) {
  const [asking, setAsking] = useState('');
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    record({
      reason: String(data.get('reason') ?? ''), date: String(data.get('date') ?? ''), marketplace: String(data.get('marketplace') ?? ''),
      note: String(data.get('note') ?? ''), pictures: pictures.length > 0 ? data.getAll('picture').map(String) : null,
    });
  };
  return <section className="files-card takedowns" aria-labelledby="takedowns-title">
    <h2 id="takedowns-title">{t('app.takedown.title')}</h2>
    {takedowns.entries.length === 0 ? <p className="files-note">{t('app.takedown.none')}</p>
      : <ul className="takedown-entries">{takedowns.entries.map(entry => <li key={entry.id} data-undone={entry.undone ? true : undefined}>
        <p><strong>{entry.facts}</strong>{entry.note && <> · {entry.note}</>}</p>
        <p className="files-note">{entry.undone ?? entry.compared} · {entry.recorded}</p>
        {takedowns.canRecord && !entry.undone && (asking === entry.id ? <div className="files-actions">
          <button type="button" className="btn btn-small btn-danger" disabled={busy} onClick={() => undo(entry.id)}>{t('app.takedown.undo.confirm')}</button>
          <button type="button" className="btn btn-small" onClick={() => setAsking('')}>{t('app.takedown.cancel')}</button>
        </div> : <button type="button" className="btn btn-small" aria-label={t('app.takedown.undo') + ': ' + entry.facts} onClick={() => setAsking(entry.id)}>
          {t('app.takedown.undo')}</button>)}
      </li>)}</ul>}
    {takedowns.canRecord && <form key={takedowns.entries.length} onSubmit={send} aria-label={t('app.takedown.submit')}>
      <p className="files-note">{t('app.takedown.text')}</p>
      <div className="files-fields">
        <label className="files-field">{t('app.takedown.reason')}
          <select name="reason" required defaultValue="">
            <option value="" disabled>—</option>
            {takedowns.reasons.map(reason => <option key={reason.code} value={reason.code}>{reason.label}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.takedown.date')}
          <input type="date" name="date" required max={takedowns.today} />
        </label>
        <label className="files-field">{t('app.takedown.marketplace')}
          <select name="marketplace" defaultValue={takedowns.marketplace}>
            <option value="AMAZON">Amazon</option>
            <option value="ETSY">Etsy</option>
          </select>
        </label>
        <label className="files-field">{t('app.takedown.note')}
          <input type="text" name="note" maxLength={takedowns.noteMax} autoComplete="off" />
        </label>
      </div>
      {pictures.length > 0 && <fieldset className="takedown-pictures">
        <legend>{t('app.takedown.pictures')}</legend>
        {pictures.map((picture, at) => <label key={picture.id}>
          <input type="checkbox" name="picture" value={picture.id} defaultChecked={picture.design} /> {fill('{0} · {1}', at + 1, picture.label)}
          {picture.elsewhere && <> <span className="files-note">{picture.elsewhere}</span></>}</label>)}
      </fieldset>}
      <div className="files-actions"><button type="submit" className="btn" disabled={busy}>{t('app.takedown.submit')}</button></div>
    </form>}
  </section>;
}
