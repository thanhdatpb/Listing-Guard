import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ListingImageAnswer, ListingImages, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { MarkedPicture, MarkNumber } from '../../ui/MarkedPicture';
import { PictureObjectsBlock } from '../../ui/PictureObjects';
import { Skeleton } from '../../ui/Skeleton';
import { TakedownsBlock, TakenDownNote } from '../../ui/Takedowns';
import { button, field, fill, get, post } from '../shared';
import '../files.css';
import './listing.css';
import type { ListingPage } from '../../api/client';
import { CausesPanel } from './causes';
import { EditorHead, RowChooser } from './head';

type Envelope<T> = { data: T };

/** What was read from the text on one picture, and what the check of the listing found in it, with the numbers the finds have on the picture. */
function PictureText({ t, text, number, busy, again, target }: {
  t: Translate; text: NonNullable<ListingImages['items'][number]['text']>; number: number; busy: boolean; again: () => void; target: (number: number) => string;
}) {
  return <div className="image-text">
    <p><strong>{t('app.images.text.title')}</strong></p>
    <p className={text.status === 'DONE' || text.status === 'EMPTY' ? 'files-note' : 'files-warn'}>{text.statusLabel}</p>
    {text.lines.length > 0 && <>
      <p className="files-note">{t('app.images.text.caveat')}</p>
      <ul className="image-text-lines">{text.lines.map((line, at) => <li key={at}>{line.text}
        {line.unsure && <span className="files-note"> ({t('app.images.text.unsure')})</span>}</li>)}</ul>
      {!text.checked ? <p className="files-note">{t('app.images.text.checking')}</p>
        : text.findings.length === 0 ? <p className="files-note">{t('app.images.text.nofindings')}</p>
          : <ul className="listing-rules">{text.findings.map((finding, at) => {
            const placed = finding.number ?? null;
            return <li key={at} className="listing-rule" data-severity={finding.severity} id={placed === null ? undefined : target(placed)} tabIndex={placed === null ? undefined : -1}>
              {placed !== null && <><MarkNumber number={placed} level={finding.severity === 'severe' ? 'FIX' : 'WATCH'} /> </>}
              <span className="listing-chip" data-severity={finding.severity}>{finding.level}</span> <span>{finding.message}</span>
              {finding.mark && <> <q>{finding.mark}</q></>} <span className="files-note">{finding.source}</span></li>;
          })}</ul>}
    </>}
    {text.unplaced && <p className="files-note">{text.unplaced}</p>}
    {text.canReread && <button type="button" className="btn btn-small" disabled={busy} aria-label={fill(t('app.images.text.reread.aria'), number)} onClick={again}>
      {t('app.images.text.reread')}</button>}
  </div>;
}

/**
 * "Ảnh" of a listing: the mockups and designs kept with it, adding one and removing one. The picture is read by the server, which judges it by what it
 * contains and not by its name; the limits it says are the ones it applies. Nothing is kept in the browser. The pictures of a set are those of one of its rows: the
 * parent, whose pictures the whole set shares, or a child, which the address names.
 */
export default function ImagesScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const form = useRef<HTMLFormElement>(null);
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const [removing, setRemoving] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const row = params.get('row') ?? id;
  // the head of the editor, the rows of the set and what the checks found: the same answer the content tab reads
  const listing = useQuery({
    queryKey: ['listing', id],
    queryFn: ({ signal }) => get<ListingPage>('/listings/' + encodeURIComponent(id), signal),
    refetchOnWindowFocus: false,
    retry: false,
  });
  const set = listing.data;
  // the address of a child becomes the one of its set with that child chosen, as on the content tab
  useEffect(() => {
    if (set && set.id !== id) navigate({ pathname: '/listings/' + set.id + '/images', search: '?' + new URLSearchParams({ row }) }, { replace: true });
  }, [set, id, row, navigate]);
  // a row that is not one of the set has no pictures here
  const known = row === id || set?.rows.some(line => line.id === row);
  const view = useQuery({
    queryKey: ['listing', 'images', row],
    queryFn: ({ signal }) => get<ListingImages>('/listings/' + encodeURIComponent(row) + '/images', signal),
    enabled: known === true,
    // the chooser stays where it is while the pictures of another row are read
    placeholderData: previous => previous,
    refetchOnWindowFocus: false,
    retry: false,
    // while a picture is still to be read or checked, ask again for about two minutes
    refetchInterval: query => query.state.data?.pending && query.state.dataUpdateCount < 24 ? 5000 : false,
  });
  // the picture the address names is brought into view once it is drawn, and again each time a link leads to it
  const picture = params.get('picture');
  const { key: visit } = useLocation();
  const drawn = picture !== null && view.data?.items.some(item => item.id === picture) === true;
  useEffect(() => {
    const place = drawn ? document.getElementById('picture-' + picture) : null;
    place?.scrollIntoView?.({ block: 'center' });
    place?.focus({ preventScroll: true });
  }, [drawn, picture, visit]);
  // what is done is done to the listing whose pictures are on the screen
  const at = '/listings/' + encodeURIComponent(view.data?.id ?? row);
  const base = at + '/images';
  const chooser = useRef<HTMLInputElement>(null);
  const choose = () => chooser.current?.click();
  // an answer that comes after another row was chosen names the row it is about, and leaves the form of the chosen one alone
  const onMutate = () => row;
  const tell = (text: string, error: boolean, of = row) =>
    setSaid({ text: of === row ? text : (set?.rows.find(line => line.id === of)?.sku ?? '') + ': ' + text, error });
  const failed = (_: Error, __: unknown, of?: string) => tell(t('app.images.failed'), true, of);
  const answered = async (answer: ListingImageAnswer, _: unknown, of: string) => {
    tell(answer.notice, answer.outcome !== 'DONE', of);
    if (answer.outcome !== 'DONE') return;
    void client.invalidateQueries({ queryKey: ['listing', 'causes', id] });
    await client.invalidateQueries({ queryKey: ['listing', 'images', of] });
  };
  const declare = useMutation({
    mutationFn: (change: { asset: string; value: boolean | null }) =>
      post<ListingImageAnswer>(base + '/' + encodeURIComponent(change.asset) + '/ai-person', { containsAiPerson: change.value }, csrf),
    onMutate, onSuccess: answered, onError: failed,
  });
  const upload = useMutation({
    mutationFn: (data: FormData) => request<Envelope<ListingImageAnswer>>(base, { method: 'POST', body: data }, csrf).then(body => body.data),
    onMutate,
    onSuccess: async (answer, data, of) => {
      if (answer.outcome === 'DONE' && of === row) {
        form.current?.reset();
        setFile(null);
      }
      await answered(answer, data, of);
    },
    onError: failed,
  });
  const remove = useMutation({
    mutationFn: (asset: string) => post<ListingImageAnswer>(base + '/' + encodeURIComponent(asset) + '/delete', {}, csrf),
    onMutate,
    onSuccess: async (answer, asset, of) => {
      if (of === row) setRemoving('');
      await answered(answer, asset, of);
    },
    onError: failed,
  });

  const reread = useMutation({
    mutationFn: (asset: string) => post<ListingImageAnswer>(base + '/' + encodeURIComponent(asset) + '/read', {}, csrf),
    onMutate,
    onSuccess: async (answer, asset, of) => {
      await answered(answer, asset, of);
      // the check of the listing reads the new text too
      await client.invalidateQueries({ queryKey: ['listing', id] });
    },
    onError: (error, _, of) => tell(t(error instanceof ApiError && error.status === 503 ? 'app.images.text.busy'
      : error instanceof ApiError && error.status === 429 ? 'app.images.text.limited' : 'app.images.failed'), true, of),
  });

  const objects = useMutation({
    mutationFn: (change: { path: string; body: object }) => post<ListingImageAnswer>(base + change.path, change.body, csrf),
    onMutate, onSuccess: answered, onError: failed,
  });

  const takedowns = useMutation({
    mutationFn: (change: { path: string; body: object }) => post<ListingImageAnswer>(at + '/takedowns' + change.path, change.body, csrf),
    onMutate,
    onSuccess: async (answer, change, of) => {
      await answered(answer, change, of);
      // its own pictures are like those that were taken down: the listing is checked again
      await client.invalidateQueries({ queryKey: ['listing', id] });
    },
    onError: failed,
  });

  const back = <Link to={'/listings/' + id}>{t('app.images.back')}</Link>;
  // without the rows of the set nobody can say whether the row is one of them
  const error = view.error ?? (known ? null : listing.error);
  if ((set && !known) || (error instanceof ApiError && (error.status === 403 || error.status === 404))) {
    return <div className="files"><h1>{t('app.images.title')}</h1><section className="state"><p>{t('app.listing.missing')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.listing.back')}</Link></section></div>;
  }
  if (error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void (known ? view : listing).refetch(); } }} /></div>;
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
    if (!data.get('containsAiPerson')) data.delete('containsAiPerson');
    setSaid(null);
    upload.mutate(data);
  };

  const answer = (value: boolean | null) => value === null ? '' : String(value);
  const choices = <><option value="">{t('app.images.ai.unknown')}</option><option value="true">{t('app.images.ai.yes')}</option>
    <option value="false">{t('app.images.ai.no')}</option></>;
  const source = (asset: string) => '/app-api' + base + '/' + asset + '/file';
  const rows = set?.rows ?? [];
  const child = rows.some(line => line.id === page.id && !line.parent);
  return <div className="files listing editor" aria-busy={view.isFetching}>
    <EditorHead t={t} id={id} page={set} tab="images" images={page.items.length + '/' + page.max} heading={fill(t('app.images.heading'), page.sku)} />
    <div className="editor-cols">
    {set && <CausesPanel t={t} csrf={csrf} id={set.id} />}
    <div className="editor-main">
    {rows.length > 1 && <RowChooser label={t('app.images.row')} rows={rows} value={row} parent={t('app.images.row.shared')} choose={line => {
      setSaid(null);
      setRemoving('');
      setFile(null);
      form.current?.reset();
      setParams({ row: line }, { replace: true });
    }} />}
    {child && set?.can.preview && !page.items.some(item => item.kind === 'MOCKUP') && <p className="files-note">{t('app.images.row.borrows')}</p>}
    <div className="page-head">
      <p className="files-note">{fill(t('app.images.sub'), page.maxMegabytes, page.maxMegapixels, page.max)}</p>
      {page.canAdd && <button type="button" className={button} onClick={choose}>{t('app.images.upload.open')}</button>}
    </div>
    {page.aiDeclaration && <p className="files-note">{t('app.images.ai.note')}</p>}
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}
    {!page.canAdd && <p className="files-note">{t(page.canEdit ? 'app.images.full' : 'app.images.readonly').replace('{0}', String(page.max))}</p>}

    {page.items.length === 0 && <section className="files-card"><h2>{t('app.images.empty.title')}</h2><p>{t('app.images.empty.text')}</p></section>}
    {(page.items.length > 0 || page.canAdd) && <section className="files-card">
      <ul className="image-grid" aria-label={t('app.images.caption')}>
        {page.items.map((item, index) => {
          const open = (picture: ReactNode) => <a href={source(item.id)} target="_blank" rel="noopener noreferrer" aria-label={fill(t('app.images.open'), index + 1)}>{picture}</a>;
          const alt = fill(t('app.images.alt'), index + 1);
          const target = (number: number) => 'found-' + item.id + '-' + number;
          return <li key={item.id} id={'picture-' + item.id} tabIndex={-1} data-marked={item.marks.length > 0 || undefined}>
          {item.marks.length > 0
            ? <MarkedPicture src={source(item.id)} alt={alt} width={item.width} height={item.height} marks={item.marks} target={target} lazy around={open} />
            : open(<img src={source(item.id)} alt={alt} className="listing-thumb" loading="lazy" width={150} height={200} />)}
          <p><strong>{index + 1} · <span>{item.kindLabel}</span></strong></p>
          <p className="files-note">{fill(t('app.images.px'), item.width + ' x ' + item.height)} · {fill(t('app.images.kb'), item.kilobytes)}</p>
          {page.aiDeclaration && <label>{t('app.images.ai.label')} <select className={field} value={answer(item.containsAiPerson)} disabled={!page.canEdit || declare.isPending}
            onChange={event => declare.mutate({ asset: item.id, value: event.target.value === '' ? null : event.target.value === 'true' })}>{choices}</select></label>}
          {item.aiFinding && <p><span className="listing-chip" data-severity={item.aiFinding.level}>{item.aiFinding.levelLabel}</span> {item.aiFinding.message}</p>}
          {item.takenDown && <TakenDownNote t={t} match={item.takenDown} />}
          {item.text && <PictureText t={t} text={item.text} number={index + 1} busy={reread.isPending} again={() => { setSaid(null); reread.mutate(item.id); }} target={target} />}
          {item.objects && <PictureObjectsBlock t={t} seen={item.objects} busy={objects.isPending} target={target}
            answer={(code, answers) => { setSaid(null); objects.mutate({ path: '/' + encodeURIComponent(item.id) + '/objects/' + encodeURIComponent(code), body: { answers } }); }}
            again={() => { setSaid(null); objects.mutate({ path: '/' + encodeURIComponent(item.id) + '/look', body: {} }); }} />}
          {page.canEdit && (removing === item.id ? <div className="files-actions">
            <button type="button" className="btn btn-small btn-danger" disabled={remove.isPending} onClick={() => remove.mutate(item.id)}>{t('app.images.delete.confirm')}</button>
            <button type="button" className="btn btn-small" onClick={() => setRemoving('')}>{t('app.images.delete.cancel')}</button></div>
            : <button type="button" className="btn btn-small btn-quiet" aria-label={fill(t('app.images.delete.aria'), index + 1)} onClick={() => setRemoving(item.id)}>{t('app.images.delete')}</button>)}
          </li>;
        })}
        {page.canAdd && <li><button type="button" className="image-add" onClick={choose}>{t('app.images.add.tile')}</button></li>}
      </ul>
    </section>}

    {page.canAdd && <form ref={form} className="files-card listing-tools" onSubmit={send} aria-label={t('app.images.upload.heading')}>
      <h2>{t('app.images.upload.heading')}</h2>
      <label>{t('app.images.upload.file')} <input ref={chooser} className={field} type="file" name="file" accept="image/png,image/jpeg"
        onChange={event => setFile(event.target.files?.[0] ?? null)} /></label>
      <label>{t('app.images.upload.kind')} <select className={field} name="kind" defaultValue="MOCKUP">
        <option value="MOCKUP">{t('app.images.kind.mockup')}</option>
        <option value="DESIGN">{t('app.images.kind.design')}</option>
      </select></label>
      {page.aiDeclaration && <label>{t('app.images.ai.label')} <select className={field} name="containsAiPerson" defaultValue="">{choices}</select></label>}
      <button type="submit" className="primary" data-primary="true" disabled={upload.isPending}>{t('app.images.upload.submit')}</button>
    </form>}
    {page.takedowns && (page.takedowns.canRecord || page.takedowns.entries.length > 0) && <TakedownsBlock t={t} takedowns={page.takedowns} busy={takedowns.isPending}
      pictures={page.items.map(item => ({ id: item.id, label: item.kindLabel, design: item.kind === 'DESIGN', elsewhere: item.elsewhere }))}
      record={report => { setSaid(null); takedowns.mutate({ path: '', body: report }); }}
      undo={entry => { setSaid(null); takedowns.mutate({ path: '/' + encodeURIComponent(entry) + '/undo', body: {} }); }} />}
    </div>
    </div>
  </div>;
}
