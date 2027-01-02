import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import { request } from '../../api/client';
import type { DesignCheckAnswer, DesignCheckPage, Translate } from '../../api/client';
import type { components } from '../../api/app-api';
import { ErrorState } from '../../ui/ErrorState';
import { MarkedPicture, MarkNumber } from '../../ui/MarkedPicture';
import { ObjectQuestions, SeenObject } from '../../ui/PictureObjects';
import { Skeleton } from '../../ui/Skeleton';
import { TakedownsBlock } from '../../ui/Takedowns';
import { usePolling } from '../../ui/polling';
import { UsptoStatus } from '../../ui/UsptoCheck';
import { fill, get, post } from '../shared';
import { Attach, outdated } from './attach';
import type { Said } from './attach';
import { ConfirmText, Give, GiveBack, History, Place, Reason, Revise, Versions } from './handoff';
import { Caveat } from './index';
import { chosen, keeping, neighbours, useDesignChecks } from './list';
import '../files.css';
import '../listing/listing.css';
import './design-check.css';

type Task = DesignCheckPage['tasks'][number];
type Line = Task['reasons'][number];

/** The longest text a person types about a picture: the server says it in the list, which stands beside the page. */
const TEXT_MAX = 2000;

/** The element of the thing to do that has this number: the number on the picture leads to it. */
const target = (number: number) => 'design-task-' + number;

/**
 * The result of one design check (ADR-111, ADR-123): the picture with numbered marks on the left, and on the right what is to fix, to answer and to look at with the
 * same numbers. What has no problem is folded in one line. The server counts, orders and words all of it, and says why the result cannot be "Ổn" when the picture
 * was not read in full. A lead or an owner may attach the design to a listing of its project; the listing is still audited on its own.
 *
 * <p>Between a designer and a seller (ADR-124) the page also has the versions of the design, the reasons why something to look at stays, and giving it on: what is
 * still to do before, whom it can go to, and for the seller who has it a new listing, a listing that is there already, or the way back with a note.
 */
export default function DesignCheckResult({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const client = useQueryClient();
  const navigate = useNavigate();
  const arrived = (useLocation().state as { notice?: string } | null)?.notice;
  const [said, setSaid] = useState<Said>(arrived ? { text: arrived, error: false } : null);
  const base = '/design-checks/' + encodeURIComponent(id);
  const uspto = usePolling();
  const level = chosen(useSearchParams()[0]);
  const list = useDesignChecks(false);
  const here = useRef(true);
  useEffect(() => {
    here.current = true;
    return () => { here.current = false; };
  }, []);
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
  // the lists of the designs, and the number of those that wait for the person in the menu
  const lists = async () => {
    await client.invalidateQueries({ queryKey: ['design-checks'] });
    void client.invalidateQueries({ queryKey: ['nav'] });
  };
  const act = useMutation({
    mutationFn: (change: { path: string; body?: object }) => post<DesignCheckAnswer>(base + change.path, change.body ?? {}, csrf),
    onMutate: () => setSaid(null),
    onSuccess: async (answer, change) => {
      if (answer.outcome === 'DONE' && change.path === '/return') {
        // the design went back to the designer, so there is no page of it any more for the seller
        if (here.current) await navigate('/design-check', { state: { notice: answer.notice } });
        await lists();
        return;
      }
      setSaid({ text: answer.notice, error: answer.outcome !== 'DONE' });
      // also when it was refused: somebody else may have done something with the design, and then the page must not offer what cannot be done
      await again();
      if (answer.outcome === 'DONE') await lists();
    },
    onError: async error => {
      setSaid({ text: t('app.designcheck.failed'), error: true });
      if (outdated(error)) await again();
    },
  });
  const run = (path: string, body?: object) => act.mutate({ path, body });

  // the way back, to the one before and to the one after keep to what the person chose in the list
  const { previous, next } = neighbours(list.data?.items ?? [], id, level);
  const step = (row: typeof next, word: string) => row && <Link to={keeping('/design-check/' + encodeURIComponent(row.id), level)} aria-label={word + ': ' + row.name}>{word}</Link>;
  const back = <nav className="design-check-steps" aria-label={t('app.designcheck.steps')}>
    <Link to={keeping('/design-check', level)}>{t('app.designcheck.back')}</Link>{step(previous, t('app.designcheck.previous'))}{step(next, t('app.designcheck.next'))}
  </nav>;
  if (outdated(view.error)) {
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
  const reason = (line: Line) => <ReasonLine key={line.source + line.message} t={t} csrf={csrf} reason={line} path={base + '/uspto-check'} changed={() => { void again(); }} />;
  const button = (path: string, word: string) => <button type="button" className="btn btn-small" disabled={act.isPending} onClick={() => run(path)}>{word}</button>;
  const { handoff } = page;
  const to = (version: string) => keeping('/design-check/' + encodeURIComponent(version), level);
  const kept = (keep: NonNullable<Task['keep']>, about: string) => <Reason key={keep.subject} t={t} keep={keep} about={about} may={handoff.canKeep} busy={act.isPending}
    max={handoff.noteMax} act={run} />;
  const textMax = list.data?.textMax ?? TEXT_MAX;

  return <div className="files design-check" aria-busy={view.isFetching}>
    {back}
    <div className="page-head"><div>
      <div className="editor-title"><h1>{page.name}{handoff.versions.length > 1 && <> · {handoff.label}</>}</h1>{' '}
        <span className="listing-chip design-check-level" data-risk={page.level}>{page.levelLabel}</span></div>
      <p className="files-note">{page.project} · {fill(t('app.designcheck.facts'), page.width, page.height, page.kilobytes, marketplace)}</p>
      {page.products && <p className="files-note">{page.products}</p>}
    </div></div>
    <Versions t={t} handoff={handoff} id={page.id} to={to} />
    <Place t={t} handoff={handoff} id={page.id} busy={act.isPending} act={run} to={to} />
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
              {task.keep && kept(task.keep, task.title)}
            </li>;
          })}</ol>}
          {(handoff.canKeep ? handoff.parts : handoff.parts.filter(part => part.reason)).length > 0 && <>
            <h3>{t('app.designcheck.keep.parts')}</h3>
            {handoff.canKeep && <p className="files-note">{t('app.designcheck.keep.parts.why')}</p>}
            <ul className="design-tasks">{handoff.parts.map(part => <li key={part.subject} className="design-task"><p>{part.label}</p>{kept(part, part.label ?? '')}</li>)}</ul>
          </>}
          {page.tasks.some(task => task.kind === 'WORDS') && <Evidence key={page.id} path={base + '/evidence'} t={t} csrf={csrf} />}
          <details className="design-check-clear">
            <summary>{page.clear.label}</summary>
            <h3>{t('app.designcheck.read.heading')}</h3>
            <p className={page.readFull ? 'files-note' : 'files-warn'}>{page.readLabel}</p>
            {page.lines.length > 0
              ? <ul className="design-check-lines">{page.lines.map((line, at) => <li key={at}>{line.text}
                {line.unsure && <span className="files-note"> ({t('app.designcheck.read.unsure')})</span>}</li>)}</ul>
              : page.readFull && <p className="files-note">{t('app.designcheck.read.none')}</p>}
            {(page.readFull || page.lines.length > 0) && <p className="files-note">{t('app.designcheck.read.missed')}</p>}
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

        {handoff.canConfirm && <ConfirmText key={(handoff.confirmed ?? '') + (page.typedText ?? '')} t={t} read={page.readFull} typed={page.typedText ?? ''} max={textMax} busy={act.isPending} act={run} />}
        {handoff.canGive && <Give key={handoff.sellers.length} t={t} handoff={handoff} busy={act.isPending} act={run} />}
        {!handoff.canGive && handoff.left && <p className="files-warn">{handoff.left}</p>}
        {(page.canAttach || handoff.canCreate) && <section className="files-card" aria-labelledby="design-check-attach">
          <h2 id="design-check-attach">{t(handoff.canCreate ? 'app.designcheck.do.use' : 'app.designcheck.attach.heading')}</h2>
          {handoff.canCreate && <>
            <div className="files-actions"><Link className="primary" data-primary="true" to={'/listings/new?' + new URLSearchParams({ design: page.id })}>
              {t('app.designcheck.create')}</Link></div>
            <h3>{t('app.designcheck.existing')}</h3>
          </>}
          {page.canAttach && <Attach t={t} id={page.id} csrf={csrf} said={setSaid} done={() => { void again().then(lists); }}
            changed={() => { void again(); }} />}
        </section>}
        {handoff.canReturn && <GiveBack t={t} max={handoff.noteMax} busy={act.isPending} act={run} />}
        {handoff.canRevise && <Revise t={t} id={page.id} csrf={csrf} open={handoff.state === 'RETURNED' || page.level === 'FIX'} typed={page.typedText ?? ''} max={textMax}
          said={setSaid} changed={() => { void again(); }} sent={answer => {
            void lists();
            // a large picture may take so long that the person is on another page by now
            if (here.current) void navigate(to(answer.id ?? ''), { state: { notice: answer.notice } });
          }} />}
        {page.takedowns && (page.takedowns.canRecord || page.takedowns.entries.length > 0) && <TakedownsBlock t={t} takedowns={page.takedowns} busy={act.isPending}
          record={report => act.mutate({ path: '/takedowns', body: report })}
          undo={entry => act.mutate({ path: '/takedowns/' + encodeURIComponent(entry) + '/undo' })} />}
        <History t={t} steps={handoff.steps} />
      </div>
    </div>
  </div>;
}

/** Why something is to do, by one source: what it says, who says it and how old that is, its page of the USPTO, and what to do instead. */
function ReasonLine({ t, csrf, reason, path, changed }: { t: Translate; csrf: string; reason: Line; path: string; changed: () => void }) {
  return <li>
    <p>{reason.message}</p>
    <p className="files-note">{[reason.source, reason.date].filter(Boolean).join(' · ')}
      {reason.link && <> · <a href={reason.link} target="_blank" rel="noopener noreferrer">{t('app.objects.logo.link')}</a></>}</p>
    {reason.suggestion && <p>{t('app.objects.fix')}: {reason.suggestion}</p>}
    {reason.uspto && <UsptoStatus t={t} csrf={csrf} filing={reason.uspto} path={path} changed={changed} />}
  </li>;
}

function Evidence({ path, t, csrf }: { path: string; t: Translate; csrf: string }) {
  type EvidenceView = components['schemas']['DesignEvidence'];
  const read = useMutation({
    mutationFn: (explain: boolean) => explain ? post<EvidenceView>(path, {}, csrf) : request<{ data: EvidenceView }>(path).then(answer => answer.data),
  });
  const evidence = read.data;
  const advisory = evidence?.hypotheses?.advisory;
  const status = read.isPending ? t('app.ai.pending') : read.isError ? t('app.ai.unavailable')
    : advisory?.status === 'AVAILABLE' ? t('app.ai.done')
    : advisory?.status === 'DISABLED' ? t('app.ai.disabled')
    : advisory?.status === 'BUDGET_EXHAUSTED' ? t('app.ai.limit')
    : advisory?.status === 'BUSY' ? t('app.ai.busy')
    : advisory?.status === 'ABSTAINED' || advisory?.status === 'NO_FINDINGS' || advisory?.status === 'NOT_NEEDED' ? t('app.ai.insufficient')
    : advisory ? t('app.ai.unavailable') : '';
  return <div>
    <div className="files-actions">
      <button type="button" className="btn btn-small" disabled={read.isPending} onClick={() => read.mutate(false)}>{t('app.ai.evidence')}</button>
      <button type="button" className="btn btn-small" disabled={read.isPending} onClick={() => read.mutate(true)}>{t('app.ai.context')}</button>
    </div>
    {status && <p className="files-note" role="status">{status}</p>}
    {evidence && <ul className="design-reasons">{evidence.findings.map(finding => <li key={finding.reference}>
      {finding.mark ?? finding.field} · {finding.source}
    </li>)}</ul>}
    {advisory?.explanations.map(explanation => <div key={explanation.finding.findingIndex}>
      <p>{explanation.contextExplanation} {explanation.productExplanation}</p>
      {explanation.actionPlan && <p>{explanation.actionPlan.review} {explanation.actionPlan.evidenceNeeded.join(' ')}</p>}
      <p>{explanation.recommendation}</p>
    </div>)}
  </div>;
}
