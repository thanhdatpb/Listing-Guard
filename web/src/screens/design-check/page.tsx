import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { DesignCheckAnswer, DesignCheckCandidates, DesignCheckPage, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { MarkedPicture, MarkNumber } from '../../ui/MarkedPicture';
import { ObjectQuestions, SeenObject } from '../../ui/PictureObjects';
import { Skeleton } from '../../ui/Skeleton';
import { TakedownsBlock } from '../../ui/Takedowns';
import { UsptoStatus, useUsptoPolling } from '../../ui/UsptoCheck';
import { fill, get, post } from '../shared';
import { Caveat } from './index';
import { chosen, keeping, neighbours, useDesignChecks } from './list';
import '../files.css';
import '../listing/listing.css';
import './design-check.css';

type Task = DesignCheckPage['tasks'][number];
type Reason = Task['reasons'][number];

/** The element of the thing to do that has this number: the number on the picture leads to it. */
const target = (number: number) => 'design-task-' + number;

/**
 * The result of one design check (ADR-111, ADR-123): the picture with numbered marks on the left, and on the right what is to fix, to answer and to look at with the
 * same numbers. What has no problem is folded in one line. The server counts, orders and words all of it, and says why the result cannot be "Ổn" when the picture
 * was not read in full. A lead or an owner may attach the design to a listing of its project; the listing is still audited on its own.
 */
export default function DesignCheckResult({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const client = useQueryClient();
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const base = '/design-checks/' + encodeURIComponent(id);
  const uspto = useUsptoPolling();
  const level = chosen(useSearchParams()[0]);
  const list = useDesignChecks(false);
  const view = useQuery({
    queryKey: ['design-check', id],
    queryFn: ({ signal }) => get<DesignCheckPage>(base, signal),
    refetchOnWindowFocus: false,
    retry: false,
    // while the picture waits for the reading job, ask again for about two minutes
    refetchInterval: query => query.state.data?.pending && query.state.dataUpdateCount < 24 ? 5000
      : uspto(query.queryHash, query.state.data?.tasks.some(task => task.reasons.some(reason => reason.uspto?.pending))),
  });
  const again = () => client.invalidateQueries({ queryKey: ['design-check', id] });
  const answered = async (answer: DesignCheckAnswer) => {
    setSaid({ text: answer.notice, error: answer.outcome !== 'DONE' });
    if (answer.outcome === 'DONE') {
      await again();
      await client.invalidateQueries({ queryKey: ['design-checks'] });
    }
  };
  const act = useMutation({
    mutationFn: (change: { path: string; body?: object }) => post<DesignCheckAnswer>(base + change.path, change.body ?? {}, csrf),
    onMutate: () => setSaid(null),
    onSuccess: answered,
    onError: () => setSaid({ text: t('app.designcheck.failed'), error: true }),
  });

  // the way back, to the one before and to the one after keep to what the person chose in the list
  const { previous, next } = neighbours(list.data?.items ?? [], id, level);
  const step = (row: typeof next, word: string) => row && <Link to={keeping('/design-check/' + encodeURIComponent(row.id), level)} aria-label={word + ': ' + row.name}>{word}</Link>;
  const back = <nav className="design-check-steps" aria-label={t('app.designcheck.steps')}>
    <Link to={keeping('/design-check', level)}>{t('app.designcheck.back')}</Link>{step(previous, t('app.designcheck.previous'))}{step(next, t('app.designcheck.next'))}
  </nav>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files design-check">{back}<h1>{t('app.designcheck.title')}</h1>
      <section className="state"><p>{t('app.designcheck.missing')}</p></section></div>;
  }
  if (view.error && !view.data) {
    return <div className="files design-check">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const page = view.data;
  if (!page) return <div className="files design-check">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const picture = '/app-api' + base + '/file';
  const marketplace = page.marketplace === 'ETSY' ? 'Etsy' : 'Amazon';
  const seen = page.objects;
  const answer = (code: string, answers: Record<string, boolean>) => act.mutate({ path: '/objects/' + encodeURIComponent(code), body: { answers } });
  const object = (code: string | null | undefined) => seen?.objects.find(one => one.code === code);
  const reason = (line: Reason) => <ReasonLine key={line.source + line.message} t={t} csrf={csrf} reason={line} path={base + '/uspto-check'} changed={() => { void again(); }} />;
  const button = (path: string, word: string) => <button type="button" className="btn btn-small" disabled={act.isPending} onClick={() => act.mutate({ path })}>{word}</button>;

  return <div className="files design-check" aria-busy={view.isFetching}>
    {back}
    <div className="page-head"><div>
      <div className="editor-title"><h1>{page.name}</h1> <span className="listing-chip design-check-level" data-risk={page.level}>{page.levelLabel}</span></div>
      <p className="files-note">{page.project} · {fill(t('app.designcheck.facts'), page.width, page.height, page.kilobytes, marketplace)}</p>
    </div></div>
    <Caveat t={t} objects={seen != null} />
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}

    <div className="design-check-cols">
      <figure className="files-card design-check-picture">
        <MarkedPicture src={picture} alt={fill(t('app.designcheck.picture_alt'), page.name)} width={page.width} height={page.height} marks={page.marks} target={target} />
        <figcaption><a href={picture} target="_blank" rel="noopener noreferrer">{t('app.designcheck.picture_open')}</a></figcaption>
      </figure>
      <div className="design-check-words">
        <section className="files-card" aria-labelledby="design-check-todo">
          <h2 id="design-check-todo">{page.heading}</h2>
          {page.notes.map(note => <p key={note} className="files-warn">{note}</p>)}
          {seen && page.tasks.some(task => task.question) && <p className="files-note">{seen.note}</p>}
          {page.tasks.length > 0 && <ol className="design-tasks">{page.tasks.map(task => {
            const asked = object(task.object);
            return <li key={task.kind + (task.object ?? task.title)} id={target(task.number)} tabIndex={-1} className="design-task" data-risk={task.level}>
              <h3><MarkNumber number={task.number} level={task.level} /> <span className="listing-chip" data-risk={task.level}>{task.levelLabel}</span>
                {task.kind === 'WORDS' ? <q>{task.title}</q> : <span>{task.title}</span>}</h3>
              {task.where && <p className="files-note">{task.where}</p>}
              <ul className="design-reasons">{task.reasons.map(reason)}</ul>
              {asked && <ObjectQuestions key={asked.answeredAt} t={t} object={asked} busy={act.isPending} answer={answers => answer(asked.code, answers)} />}
              {task.kind === 'LIKE' && page.takenDown?.href && <p><Link to={page.takenDown.href}>{t('app.takedown.open')}</Link></p>}
            </li>;
          })}</ol>}
          <details className="design-check-clear">
            <summary>{page.clear.label}</summary>
            <h3>{t('app.designcheck.read.heading')}</h3>
            <p className={page.readFull ? 'files-note' : 'files-warn'}>{page.readLabel}</p>
            {page.lines.length > 0
              ? <ul className="design-check-lines">{page.lines.map((line, at) => <li key={at}>{line.text}
                {line.unsure && <span className="files-note"> ({t('app.designcheck.read.unsure')})</span>}</li>)}</ul>
              : page.readFull && <p className="files-note">{t('app.designcheck.read.none')}</p>}
            <h3>{t('app.designcheck.typed.heading')}</h3>
            {page.typedText ? <pre className="design-check-typed">{page.typedText}</pre> : <p className="files-note">{t('app.designcheck.typed.none')}</p>}
            {page.clear.notes.length > 0 && <><h3>{t('app.designcheck.clear.noted')}</h3><ul className="design-reasons">{page.clear.notes.map(reason)}</ul></>}
            {seen && <><h3>{t('app.objects.title')}</h3>
              <p className={seen.status === 'DONE' ? 'files-note' : 'files-warn'}>{seen.note}</p>
              {seen.logoNote && <p className="files-note">{seen.logoNote}</p>}
              {page.clear.objects.length > 0 && <ul className="picture-object-list">{page.clear.objects.map(code => {
                const fine = object(code);
                return fine && <SeenObject key={code + fine.answeredAt} t={t} object={fine} busy={act.isPending} answer={answers => answer(code, answers)} />;
              })}</ul>}</>}
          </details>
          <p className="files-note">{fill(t('app.designcheck.checked_at'), page.checkedAt)}{page.uploader && <> · {fill(t('app.designcheck.by'), page.uploader)}</>}</p>
          {(page.canRecheck || page.canReadAgain || seen?.canLookAgain) && <div className="files-actions">
            {page.canRecheck && button('/check', t('app.designcheck.recheck'))}
            {page.canReadAgain && button('/read', t('app.designcheck.read.again'))}
            {seen?.canLookAgain && button('/look', t('app.objects.again'))}
          </div>}
        </section>

        {page.canAttach && <Attach t={t} base={base} csrf={csrf} said={setSaid} />}
        {page.takedowns && (page.takedowns.canRecord || page.takedowns.entries.length > 0) && <TakedownsBlock t={t} takedowns={page.takedowns} busy={act.isPending}
          record={report => act.mutate({ path: '/takedowns', body: report })}
          undo={entry => act.mutate({ path: '/takedowns/' + encodeURIComponent(entry) + '/undo' })} />}
      </div>
    </div>
  </div>;
}

/** Why something is to do, by one source: what it says, who says it and how old that is, its page of the USPTO, and what to do instead. */
function ReasonLine({ t, csrf, reason, path, changed }: { t: Translate; csrf: string; reason: Reason; path: string; changed: () => void }) {
  return <li>
    <p>{reason.message}</p>
    <p className="files-note">{[reason.source, reason.date].filter(Boolean).join(' · ')}
      {reason.link && <> · <a href={reason.link} target="_blank" rel="noopener noreferrer">{t('app.objects.logo.link')}</a></>}</p>
    {reason.suggestion && <p>{t('app.objects.fix')}: {reason.suggestion}</p>}
    {reason.uspto && <UsptoStatus t={t} csrf={csrf} filing={reason.uspto} path={path} changed={changed} />}
  </li>;
}

/** A lead or an owner keeps the design on a listing of its project, found by its SKU. */
function Attach({ t, base, csrf, said }: { t: Translate; base: string; csrf: string; said: (words: { text: string; error: boolean } | null) => void }) {
  const [sku, setSku] = useState('');
  const [found, setFound] = useState<DesignCheckCandidates | null>(null);
  const [attached, setAttached] = useState('');
  const onError = () => said({ text: t('app.designcheck.failed'), error: true });
  const search = useMutation({
    mutationFn: (value: string) => get<DesignCheckCandidates>(base + '/listings?' + new URLSearchParams({ sku: value }), new AbortController().signal),
    onSuccess: setFound, onError,
  });
  const attach = useMutation({
    mutationFn: (listingId: string) => post<DesignCheckAnswer>(base + '/attach', { listingId }, csrf),
    onSuccess: answer => {
      said({ text: answer.notice, error: answer.outcome !== 'DONE' });
      if (answer.outcome === 'DONE' && answer.listingId) setAttached(answer.listingId);
    },
    onError,
  });
  const find = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    said(null);
    setAttached('');
    search.mutate(sku.trim());
  };
  return <section className="files-card" aria-labelledby="design-check-attach">
    <h2 id="design-check-attach">{t('app.designcheck.attach.heading')}</h2>
    <p className="files-note">{t('app.designcheck.attach.text')}</p>
    <form className="files-actions" onSubmit={find} role="search">
      <label className="files-field">{t('app.designcheck.attach.sku')}
        <input type="text" name="sku" required value={sku} onChange={event => setSku(event.target.value)} autoComplete="off" />
      </label>
      <button type="submit" className="btn" disabled={search.isPending || !sku.trim()}>{t('app.designcheck.attach.find')}</button>
    </form>
    {found && (found.items.length === 0 ? <p className="files-note">{t('app.designcheck.attach.none')}</p>
      : <ul className="design-check-candidates">{found.items.map(item => <li key={item.listingId}>
        <span><strong>{item.sku}</strong> · {item.account} · {item.marketplace}</span>
        {attached === item.listingId
          ? <Link to={'/listings/' + encodeURIComponent(item.listingId)}>{t('app.designcheck.attach.open')}</Link>
          : <button type="button" className="btn btn-small" disabled={attach.isPending} onClick={() => { said(null); attach.mutate(item.listingId); }}>
            {t('app.designcheck.attach.submit')}</button>}
      </li>)}</ul>)}
  </section>;
}
