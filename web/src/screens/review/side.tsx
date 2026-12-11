import { useState } from 'react';
import type { ReviewComment, ReviewSet, Translate } from '../../api/client';
import { ConfirmDialog } from '../../ui/ConfirmDialog';
import { button, fill } from '../shared';
import { Writing } from './parts';

export type Act = (path: string, body: unknown) => Promise<unknown>;

/** Beside the grid: what was written about the set, what the checks found in the rows shown, and the sentences the project keeps for comments. */
export function Side({ set, busy, act, goTo, t }: {
  set: ReviewSet; busy: boolean; act: Act; goTo: (row: string, column: string | null) => void; t: Translate;
}) {
  const open = set.comments.filter(comment => !comment.resolved).length;
  const findings = set.grid.flatMap(row => row.findings.map(finding => ({ row, finding })));
  return <aside className="review-side">
    <section className="files-card">
      <h2>{fill(t('app.review.comments.title'), open)}</h2>
      <Writing label={t('app.review.comment.set')} send={t('app.review.comment.send')} sentences={set.sentences} required busy={busy}
        onSend={body => act('/comments', { body })} t={t} />
      {set.comments.length === 0
        ? <p className="files-note">{t('app.review.comments.none')}</p>
        : <ul className="review-threads">{set.comments.map(comment =>
          <Thread key={comment.id} comment={comment} busy={busy} act={act} goTo={goTo} t={t} />)}</ul>}
    </section>
    <section className="files-card">
      <h2>{t('app.review.findings')}</h2>
      {findings.length === 0
        ? <p className="files-note">{t('app.review.findings.none')}</p>
        : <ul className="review-threads">{findings.map(({ row, finding }, index) => <li key={row.id + index}>
          <p><span className={finding.severity === 'ERROR' ? 'review-chip review-chip-danger' : 'review-chip'}>{finding.level}</span> <strong>{row.sku}</strong></p>
          <p>{finding.message}</p>
          <p className="files-actions">
            {finding.column && <button type="button" className={button} onClick={() => goTo(row.id, finding.column)}>{t('app.review.comment.goto')}</button>}
            {finding.evidence && <a href={finding.evidence}>{t('app.review.evidence')}</a>}
          </p>
        </li>)}</ul>}
    </section>
    <Sentences set={set} busy={busy} act={act} t={t} />
  </aside>;
}

function Thread({ comment, busy, act, goTo, t }: {
  comment: ReviewComment; busy: boolean; act: Act; goTo: (row: string, column: string | null) => void; t: Translate;
}) {
  const [replying, setReplying] = useState(false);
  return <li>
    <p><span className="review-chip">{comment.resolved ? t('app.review.comment.done') : t('app.review.comment.open')}</span> <strong>{comment.place}</strong></p>
    <p className="review-text">{comment.body}</p>
    <p className="files-note">{comment.author} · {comment.at}{comment.resolvedBy && <> · {comment.resolvedBy}</>}</p>
    {comment.replies.map(reply => <div key={reply.id} className="review-reply">
      <p className="review-text">{reply.body}</p>
      <p className="files-note">{reply.author} · {reply.at}</p>
    </div>)}
    <div className="files-actions">
      {comment.row && <button type="button" className={button} onClick={() => goTo(comment.row, comment.column)}>{t('app.review.comment.goto')}</button>}
      {comment.mayAct && <>
        <button type="button" className={button} disabled={busy} onClick={() => { void act('/comments/' + comment.id, { resolved: !comment.resolved }).catch(() => undefined); }}>
          {comment.resolved ? t('app.review.comment.reopen') : t('app.review.comment.fixed')}
        </button>
        {!replying && <button type="button" className={button} onClick={() => setReplying(true)}>{t('app.review.comment.reply')}</button>}
      </>}
    </div>
    {replying && <Writing label={fill(t('app.review.comment.reply.label'), comment.author)} send={t('app.review.comment.reply.send')} sentences={[]} required busy={busy}
      onSend={body => act('/comments', { body, replyTo: comment.id }).then(() => setReplying(false))} onCancel={() => setReplying(false)} t={t} />}
  </li>;
}

function Sentences({ set, busy, act, t }: { set: ReviewSet; busy: boolean; act: Act; t: Translate }) {
  const [added, setAdded] = useState('');
  const [editing, setEditing] = useState<{ id: string; body: string } | null>(null);
  const [removing, setRemoving] = useState<{ id: string; body: string } | null>(null);
  const keep = (body: unknown, then: () => void) => { void act('/sentences', body).then(then, () => undefined); };
  return <details className="files-card">
    <summary>{t('app.review.sentence.title')}</summary>
    <p className="files-note">{t('app.review.sentence.hint')}</p>
    <ul className="review-threads">{set.sentences.map(sentence => <li key={sentence.code}>
      {editing?.id === sentence.code
        ? <form className="review-form" onSubmit={event => { event.preventDefault(); keep(editing, () => setEditing(null)); }}>
          <label className="files-field">{t('app.review.sentence.edit')}
            <textarea rows={2} maxLength={500} required value={editing.body} onChange={event => setEditing({ id: editing.id, body: event.target.value })} />
          </label>
          <div className="files-actions">
            <button type="submit" className={button} disabled={busy}>{t('app.review.sentence.save')}</button>
            <button type="button" className={button} onClick={() => setEditing(null)}>{t('app.review.cancel')}</button>
          </div>
        </form>
        : <>
          <p className="review-text">{sentence.label}</p>
          {set.canManageSentences && <div className="files-actions">
            <button type="button" className={button} onClick={() => setEditing({ id: sentence.code, body: sentence.label })}>{t('app.review.sentence.change')}</button>
            <button type="button" className={button} onClick={() => setRemoving({ id: sentence.code, body: sentence.label })}>{t('app.review.sentence.delete')}</button>
          </div>}
        </>}
    </li>)}</ul>
    <form className="review-form" onSubmit={event => { event.preventDefault(); keep({ body: added }, () => setAdded('')); }}>
      <label className="files-field">{t('app.review.sentence.new')}
        <textarea rows={2} maxLength={500} required value={added} onChange={event => setAdded(event.target.value)} />
      </label>
      <div className="files-actions"><button type="submit" className={button} disabled={busy || !added.trim()}>{t('app.review.sentence.save')}</button></div>
    </form>
    {removing && <ConfirmDialog title={t('app.review.sentence.delete.title')} detail={removing.body} confirm={t('app.review.sentence.delete')}
      cancel={t('app.review.cancel')} danger onCancel={() => setRemoving(null)}
      onConfirm={() => { keep({ id: removing.id, delete: true }, () => undefined); setRemoving(null); }} />}
  </details>;
}
