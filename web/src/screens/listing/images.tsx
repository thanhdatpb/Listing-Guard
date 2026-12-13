import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ListingImageAnswer, ListingImages, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field, fill, get, post } from '../shared';
import '../files.css';
import './listing.css';

type Envelope<T> = { data: T };

/**
 * "Ảnh" of a listing: the mockups and designs kept with it, adding one and removing one. The picture is read by the server, which judges it by what it
 * contains and not by its name; the limits it says are the ones it applies. Nothing is kept in the browser.
 */
export default function ImagesScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const client = useQueryClient();
  const form = useRef<HTMLFormElement>(null);
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const [removing, setRemoving] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const base = '/listings/' + encodeURIComponent(id) + '/images';
  const view = useQuery({
    queryKey: ['listing', 'images', id],
    queryFn: ({ signal }) => get<ListingImages>(base, signal),
    refetchOnWindowFocus: false,
    retry: false,
  });
  const answered = async (answer: ListingImageAnswer) => {
    setSaid({ text: answer.notice, error: answer.outcome !== 'DONE' });
    if (answer.outcome === 'DONE') await client.invalidateQueries({ queryKey: ['listing', 'images', id] });
  };
  const upload = useMutation({
    mutationFn: (data: FormData) => request<Envelope<ListingImageAnswer>>(base, { method: 'POST', body: data }, csrf).then(body => body.data),
    onSuccess: async answer => {
      await answered(answer);
      if (answer.outcome === 'DONE') {
        form.current?.reset();
        setFile(null);
      }
    },
    onError: () => setSaid({ text: t('app.images.failed'), error: true }),
  });
  const remove = useMutation({
    mutationFn: (asset: string) => post<ListingImageAnswer>(base + '/' + encodeURIComponent(asset) + '/delete', {}, csrf),
    onSuccess: async answer => {
      setRemoving('');
      await answered(answer);
    },
    onError: () => setSaid({ text: t('app.images.failed'), error: true }),
  });

  const back = <Link to={'/listings/' + id}>{t('app.images.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.images.title')}</h1><section className="state"><p>{t('app.listing.missing')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.listing.back')}</Link></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const page = view.data;
  if (!page) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    if (!file || file.size === 0) {
      setSaid({ text: t('app.images.pick'), error: true });
      return;
    }
    data.set('file', file);
    setSaid(null);
    upload.mutate(data);
  };

  return <div className="files listing" aria-busy={view.isFetching}>
    {back}
    <header className="listing-head">
      <h1>{fill(t('app.images.heading'), page.sku)}</h1>
      <p className="files-note">{fill(t('app.images.sub'), page.maxMegabytes, page.maxMegapixels, page.max)}</p>
    </header>
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}

    {page.canAdd ? <form ref={form} className="files-card listing-tools" onSubmit={send} aria-label={t('app.images.upload.heading')}>
      <h2>{t('app.images.upload.heading')}</h2>
      <label>{t('app.images.upload.file')} <input className={field} type="file" name="file" accept="image/png,image/jpeg"
        onChange={event => setFile(event.target.files?.[0] ?? null)} /></label>
      <label>{t('app.images.upload.kind')} <select className={field} name="kind" defaultValue="MOCKUP">
        <option value="MOCKUP">{t('app.images.kind.mockup')}</option>
        <option value="DESIGN">{t('app.images.kind.design')}</option>
      </select></label>
      <button type="submit" className={button} data-primary="true" disabled={upload.isPending}>{t('app.images.upload.submit')}</button>
    </form> : <p className="files-note">{t(page.canEdit ? 'app.images.full' : 'app.images.readonly').replace('{0}', String(page.max))}</p>}

    {page.items.length === 0 ? <section className="files-card"><h2>{t('app.images.empty.title')}</h2><p>{t('app.images.empty.text')}</p></section> :
      <section className="files-card listing-grid">
        <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.images.caption')}>
          <table>
            <caption className="sr-only">{t('app.images.caption')}</caption>
            <thead><tr>
              <th scope="col">{t('app.images.col.image')}</th><th scope="col">{t('app.images.col.kind')}</th><th scope="col">{t('app.images.col.type')}</th>
              <th scope="col">{t('app.images.col.size')}</th><th scope="col">{t('app.images.col.weight')}</th>
              {page.canEdit && <th scope="col"><span className="sr-only">{t('app.images.col.action')}</span></th>}
            </tr></thead>
            <tbody>{page.items.map((item, index) => <tr key={item.id}>
              <th scope="row"><a href={'/app-api/listings/' + encodeURIComponent(id) + '/images/' + item.id + '/file'} target="_blank" rel="noopener noreferrer"
                aria-label={fill(t('app.images.open'), index + 1)}>
                <img src={'/app-api/listings/' + encodeURIComponent(id) + '/images/' + item.id + '/file'} alt={fill(t('app.images.alt'), index + 1)}
                  className="listing-thumb" loading="lazy" width={80} height={80} /></a></th>
              <td>{item.kindLabel}</td><td>{item.mime}</td>
              <td>{fill(t('app.images.px'), item.width + ' x ' + item.height)}</td><td>{fill(t('app.images.kb'), item.kilobytes)}</td>
              {page.canEdit && <td>{removing === item.id ? <>
                <button type="button" className={button} data-primary="true" disabled={remove.isPending} onClick={() => remove.mutate(item.id)}>{t('app.images.delete.confirm')}</button>
                {' '}<button type="button" className={button} onClick={() => setRemoving('')}>{t('app.images.delete.cancel')}</button></>
                : <button type="button" className={button} aria-label={fill(t('app.images.delete.aria'), index + 1)} onClick={() => setRemoving(item.id)}>{t('app.images.delete')}</button>}</td>}
            </tr>)}</tbody>
          </table>
        </div>
      </section>}
  </div>;
}
