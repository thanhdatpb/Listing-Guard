import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { request } from '../../api/client';
import type { DesignCheckAnswer, DesignCheckList, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { fill, get } from '../shared';
import type { Envelope } from '../shared';
import '../files.css';
import '../listing/listing.css';
import './design-check.css';

/** The line every page of the design check shows: what is not checked in a picture. With the objects of ADR-112 on, a short list of things is looked for. */
export function Caveat({ t, objects = false }: { t: Translate; objects?: boolean }) {
  return <p className="design-check-caveat" role="note">{t(objects ? 'app.designcheck.caveat.objects' : 'app.designcheck.caveat')}</p>;
}

/**
 * "Kiểm thiết kế" (ADR-111): a design picture is sent and checked before any listing exists, and the checks the person sees are listed. The server judges the
 * picture by its bytes, applies its limits and says what the person may do; nothing is kept in the browser.
 */
export default function DesignCheckScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const client = useQueryClient();
  const navigate = useNavigate();
  const [file, setFile] = useState<File | null>(null);
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const view = useQuery({
    queryKey: ['design-checks'],
    queryFn: ({ signal }) => get<DesignCheckList>('/design-checks', signal),
    refetchOnWindowFocus: false,
    retry: false,
    // while a picture waits for the reading job, ask again for about two minutes
    refetchInterval: query => query.state.data?.pending && query.state.dataUpdateCount < 24 ? 5000 : false,
  });
  const upload = useMutation({
    mutationFn: (data: FormData) => request<Envelope<DesignCheckAnswer>>('/design-checks', { method: 'POST', body: data }, csrf).then(body => body.data),
    onSuccess: async answer => {
      if (answer.outcome === 'DONE' && answer.id) {
        await client.invalidateQueries({ queryKey: ['design-checks'] });
        void navigate('/design-check/' + encodeURIComponent(answer.id));
        return;
      }
      setSaid({ text: answer.notice, error: true });
    },
    onError: () => setSaid({ text: t('app.designcheck.failed'), error: true }),
  });

  const head = <div className="page-head"><h1>{t('app.designcheck.title')}</h1></div>;
  if (view.error && !view.data) {
    return <div className="files design-check">{head}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const list = view.data;
  if (!list) return <div className="files design-check">{head}<Skeleton label={t('app.web.loading')} /></div>;

  const open = list.projects.filter(project => project.enabled);
  const uploaders = list.items.some(item => item.uploader);
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!file || file.size === 0) {
      setSaid({ text: t('app.designcheck.pick'), error: true });
      return;
    }
    const data = new FormData(event.currentTarget);
    data.set('file', file);
    setSaid(null);
    upload.mutate(data);
  };

  return <div className="files design-check" aria-busy={view.isFetching}>
    {head}
    <p className="files-note">{t('app.designcheck.sub')}</p>
    <Caveat t={t} objects={list.objectsOn} />
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}

    {list.canUpload ? <form className="files-card" onSubmit={send} aria-labelledby="design-check-upload">
      <h2 id="design-check-upload">{t('app.designcheck.upload.heading')}</h2>
      <div className="files-fields">
        <label className="files-field">{t('app.designcheck.upload.file')}
          <input type="file" name="file" accept="image/png,image/jpeg" required onChange={event => setFile(event.target.files?.[0] ?? null)} />
          <span className="files-note">{fill(t('app.designcheck.upload.limits'), list.maxMegabytes, list.maxMegapixels)}</span>
        </label>
        <label className="files-field">{t('app.designcheck.upload.name')}
          <input type="text" name="name" required maxLength={list.nameMax} autoComplete="off" />
        </label>
        {open.length > 1 ? <label className="files-field">{t('app.designcheck.upload.project')}
          <select name="project" required defaultValue="">
            <option value="" disabled>—</option>
            {open.map(project => <option key={project.id} value={project.id}>{project.name}</option>)}
          </select>
        </label> : <input type="hidden" name="project" value={open[0]?.id ?? ''} />}
        <label className="files-field">{t('app.designcheck.upload.marketplace')}
          <select name="marketplace" defaultValue="AMAZON">
            <option value="AMAZON">Amazon</option>
            <option value="ETSY">Etsy</option>
          </select>
        </label>
      </div>
      <label className="files-field">{t('app.designcheck.upload.text')}
        <textarea name="text" rows={3} maxLength={list.textMax} aria-describedby="design-check-hint" />
        <span id="design-check-hint" className="files-note">{fill(t('app.designcheck.upload.text_hint'), list.textMax)}</span>
      </label>
      <div className="files-actions">
        <button type="submit" className="primary" data-primary="true" disabled={upload.isPending}>{t('app.designcheck.upload.submit')}</button>
      </div>
    </form> : <p className="files-note">{t('app.designcheck.upload.none')}</p>}

    <section className="files-card" aria-labelledby="design-check-list">
      <h2 id="design-check-list">{t('app.designcheck.list.heading')}</h2>
      {list.items.length === 0 ? <p className="files-note">{t('app.designcheck.list.empty')}</p>
        : <table className="files-cards">
          <thead><tr>
            <th scope="col">{t('app.designcheck.col.name')}</th>
            <th scope="col">{t('app.designcheck.col.project')}</th>
            <th scope="col">{t('app.designcheck.col.level')}</th>
            <th scope="col">{t('app.designcheck.col.read')}</th>
            <th scope="col">{t('app.designcheck.col.when')}</th>
            {uploaders && <th scope="col">{t('app.designcheck.col.uploader')}</th>}
          </tr></thead>
          <tbody>{list.items.map(item => <tr key={item.id}>
            <td><Link to={'/design-check/' + encodeURIComponent(item.id)}>{item.name}</Link></td>
            <td data-label={t('app.designcheck.col.project')}>{item.project}</td>
            <td data-label={t('app.designcheck.col.level')}><span className="listing-chip" data-risk={item.level}>{item.levelLabel}</span></td>
            <td data-label={t('app.designcheck.col.read')}><span className={item.readFull ? undefined : 'design-check-unread'}>{item.readLabel}</span></td>
            <td data-label={t('app.designcheck.col.when')}>{item.createdAt}</td>
            {uploaders && <td data-label={t('app.designcheck.col.uploader')}>{item.uploader ?? '—'}</td>}
          </tr>)}</tbody>
        </table>}
    </section>
  </div>;
}
