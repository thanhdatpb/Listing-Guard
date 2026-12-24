import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import { request } from '../../api/client';
import type { ReviewPanel, Translate } from '../../api/client';
import { button, field, fill, post } from '../shared';
import type { Envelope } from '../shared';

type Said = { message: string | null; problem: string | null };

/**
 * The review of the set as its sender sees it: what the reviewers wrote (the sender may answer, and close what is dealt with), and the two things the sender may do:
 * take the set back while it waits, and send it, the first time or again after changes were asked for. What was typed and not saved is not what the reviewer would
 * get, so it is saved or dropped first. Nothing shows when the project asks for no review or there is nothing to say.
 */
export default function ReviewPanelView({ id, csrf, t, dirty = false, onChanged }: { id: string; csrf: string; t: Translate; dirty?: boolean; onChanged: () => void }) {
  const panel = useQuery<ReviewPanel>({
    queryKey: ['listing-review', id],
    queryFn: ({ signal }) => request<Envelope<ReviewPanel>>(`/review/${id}/panel`, { signal }).then(body => body.data),
    retry: false,
  });
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const [replying, setReplying] = useState<string | null>(null);
  const [reply, setReply] = useState('');
  const done = (answer: Said) => {
    setSaid(answer.problem ? { text: answer.problem, error: true } : { text: answer.message ?? '', error: false });
    setReplying(null);
    setReply('');
    void panel.refetch();
    onChanged();
  };
  const failed = () => setSaid({ text: t('app.listing.review.failed'), error: true });
  const act = useMutation({ mutationFn: (what: 'withdraw' | 'resend') => post<Said>(`/review/${id}/${what}`, {}, csrf), onSuccess: done, onError: failed });
  const answer = useMutation({
    mutationFn: (to: string) => post<Said>(`/review/${id}/comments`, { replyTo: to, body: reply }, csrf),
    onSuccess: done,
    onError: failed,
  });
  const close = useMutation({
    mutationFn: (pick: { comment: string; resolved: boolean }) => post<Said>(`/review/${id}/comments/${pick.comment}`, { resolved: pick.resolved }, csrf),
    onSuccess: done,
    onError: failed,
  });
  const data = panel.data;
  if (!data || !Array.isArray(data.comments) || (!data.waiting && !data.sentBack && !data.canSend && data.comments.length === 0)) return null;
  return <section className="files-card" aria-label={t('app.listing.review.title')}>
    <h2>{t('app.listing.review.title')}</h2>
    <p className="files-note">
      {data.waiting ? fill(t('app.listing.review.waiting'), data.sentBy ?? '', data.sentAt ?? '') : data.sentBack ? t('app.listing.review.sentback')
        : data.canSend && !data.resend ? t('app.listing.review.draft') : t('app.listing.review.history')}
      {data.rowsNew + data.rowsChanged > 0 && <> · {fill(t('app.listing.review.rows'), data.rowsNew, data.rowsChanged)}</>}
    </p>
    <div className="files-actions">
      {data.canTakeBack && <button type="button" className={button} disabled={act.isPending} onClick={() => act.mutate('withdraw')}>{t('app.listing.review.withdraw')}</button>}
      {data.canSend && <button type="button" className={button} disabled={act.isPending || dirty} onClick={() => act.mutate('resend')}>
        {data.resend || data.sentBack ? t('app.listing.review.resend') : t('app.listing.review.send')}</button>}
      {data.canSend && dirty && <span className="files-note">{t('app.listing.review.needsave')}</span>}
      {data.reviewHref && <Link className={button} to={data.reviewHref.replace(/^\/app/, '')}>{t('app.listing.review.open')}</Link>}
    </div>
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}
    {data.comments.length > 0 && <>
      <h3>{fill(t('app.listing.review.comments'), data.open)}</h3>
      <ul className="m-0 grid list-none gap-2 p-0">{data.comments.map(comment => <li key={comment.id} className="rounded-md border border-border p-3">
        <p className="m-0"><strong>{comment.author}</strong> · {comment.at}{comment.place && <> · {comment.place}</>}{comment.resolved && <> · {t('app.listing.review.resolved')}</>}</p>
        <p className="m-0">{comment.body}</p>
        {comment.replies.map(item => <p key={item.id} className="m-0 pl-4 text-ink-muted">↳ <strong>{item.author}</strong> · {item.at}: {item.body}</p>)}
        <div className="files-actions">
          {data.mayComment && replying !== comment.id && <button type="button" className={button} onClick={() => { setReplying(comment.id); setReply(''); }}>{t('app.listing.review.reply')}</button>}
          {comment.mayAct && <button type="button" className={button} disabled={close.isPending} onClick={() => close.mutate({ comment: comment.id, resolved: !comment.resolved })}>
            {comment.resolved ? t('app.listing.review.reopen') : t('app.listing.review.resolve')}</button>}
        </div>
        {replying === comment.id && <form className="flex flex-wrap items-end gap-2" onSubmit={event => { event.preventDefault(); if (reply.trim()) answer.mutate(comment.id); }}>
          <label className="grid min-w-48 flex-1 gap-1">{t('app.listing.review.reply.body')}
            <textarea className={field} value={reply} rows={2} required onChange={event => setReply(event.target.value)} /></label>
          <button type="submit" className={button} disabled={answer.isPending || reply.trim() === ''}>{t('app.listing.review.reply.send')}</button>
        </form>}
      </li>)}</ul>
    </>}
  </section>;
}
