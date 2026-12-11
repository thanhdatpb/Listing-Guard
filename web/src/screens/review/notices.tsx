import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ApiError, request } from '../../api/client';
import type { ReviewNotices, ReviewSaid, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, post } from '../shared';
import type { Envelope } from '../shared';
import { refusal } from './parts';
import '../files.css';
import './review.css';

/** What a person was told about the review of their sets, and which e-mails they want. */
export default function Notices({ t, csrf }: { t: Translate; csrf: string }) {
  const client = useQueryClient();
  const view = useQuery({
    queryKey: ['review', 'notices'],
    queryFn: ({ signal }) => request<Envelope<ReviewNotices>>('/review/notices', { signal }).then(body => body.data),
    retry: false,
  });
  const [said, setSaid] = useState<{ done: boolean; text: string } | null>(null);
  const act = useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) => post<ReviewSaid>('/review/notices/' + path, body, csrf),
    onSuccess: result => {
      setSaid({ done: true, text: result.message ?? '' });
      void client.invalidateQueries({ queryKey: ['review', 'notices'] });
    },
    onError: error => setSaid({ done: false, text: refusal(error, t) }),
  });

  const title = <h1>{t('app.review.notices.title')}</h1>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files">{title}<section className="state"><p>{t('app.review.notices.none')}</p></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{title}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const data = view.data;
  if (!data) return <div className="files">{title}<Skeleton label={t('app.web.loading')} /></div>;

  return <div className="files" aria-busy={view.isFetching || act.isPending}>
    {title}
    <p className="files-note">{t('app.review.notices.intro')}</p>
    {said && <p className={said.done ? 'files-note' : 'files-error'} role={said.done ? 'status' : 'alert'}>{said.text}</p>}
    <section className="files-card">
      {data.unread > 0 && <div className="files-actions">
        <button type="button" className={button} disabled={act.isPending} onClick={() => act.mutate({ path: 'read', body: {} })}>
          {fill(t('app.review.notices.mark'), data.unread)}
        </button>
      </div>}
      {data.items.length === 0
        ? <p className="files-note">{t('app.review.notices.empty')}</p>
        : <ul className="review-threads">{data.items.map(item => <li key={item.id}>
          <p>{item.unread && <span className="review-chip">{t('app.review.notices.new')}</span>} <a href={item.href}>{item.sku}</a> · {item.account}</p>
          <p>{item.text}</p>
          <p className="files-note">{item.at}</p>
        </li>)}</ul>}
    </section>
    {/* keyed by what is stored, so the boxes show it again after a save */}
    <Preferences key={String(data.email) + data.digest} data={data} busy={act.isPending} save={body => act.mutate({ path: 'preference', body })} t={t} />
  </div>;
}

function Preferences({ data, busy, save, t }: {
  data: ReviewNotices; busy: boolean; save: (body: { email: boolean; digest: boolean }) => void; t: Translate;
}) {
  const [email, setEmail] = useState(data.email);
  const [digest, setDigest] = useState(data.digest);
  return <form className="files-card" onSubmit={event => { event.preventDefault(); save({ email, digest }); }}>
    <h2>{t('app.review.prefs.title')}</h2>
    <label className="files-check"><input type="checkbox" checked={email} onChange={event => setEmail(event.target.checked)} />{t('app.review.prefs.email')}</label>
    {data.reviews && <label className="files-check"><input type="checkbox" checked={digest} onChange={event => setDigest(event.target.checked)} />{t('app.review.prefs.digest')}</label>}
    <p className="files-note">{t('app.review.prefs.hint')}</p>
    <div className="files-actions"><button type="submit" className="primary" data-primary="true" disabled={busy}>{t('app.review.prefs.save')}</button></div>
  </form>;
}
