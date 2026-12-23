import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { DesignCheckAnswer, DesignCheckCandidates, DesignCheckPage, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { PictureObjectsBlock } from '../../ui/PictureObjects';
import { Skeleton } from '../../ui/Skeleton';
import { TakedownsBlock, TakenDownNote } from '../../ui/Takedowns';
import { UsptoStatus, useUsptoPolling } from '../../ui/UsptoCheck';
import { fill, get, post } from '../shared';
import { Caveat } from './index';
import { keeping, neighbours, useDesignChecks } from './list';
import '../files.css';
import '../listing/listing.css';
import './design-check.css';

/** The three levels of the app, worst first; a level the server does not know is shown as "Nên xem". */
const RISKS = ['FIX', 'WATCH', 'OK'];

/**
 * The result of one design check (ADR-111): the picture, the text read from it and the text typed, the findings in the three levels of the app, and why the
 * result cannot be "Ổn" when the picture was not read in full. A lead or an owner may attach the design to a listing of its project; the listing is still
 * audited on its own.
 */
export default function DesignCheckResult({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const client = useQueryClient();
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(null);
  const [sku, setSku] = useState('');
  const [found, setFound] = useState<DesignCheckCandidates | null>(null);
  const [attached, setAttached] = useState('');
  const base = '/design-checks/' + encodeURIComponent(id);
  const uspto = useUsptoPolling();
  const level = useSearchParams()[0].get('level') ?? '';
  const list = useDesignChecks(false);
  const view = useQuery({
    queryKey: ['design-check', id],
    queryFn: ({ signal }) => get<DesignCheckPage>(base, signal),
    refetchOnWindowFocus: false,
    retry: false,
    // while the picture waits for the reading job, ask again for about two minutes
    refetchInterval: query => query.state.data?.pending && query.state.dataUpdateCount < 24 ? 5000
      : uspto(query.queryHash, query.state.data?.groups.some(group => group.findings.some(finding => finding.uspto?.pending))),
  });
  const answered = async (answer: DesignCheckAnswer) => {
    setSaid({ text: answer.notice, error: answer.outcome !== 'DONE' });
    if (answer.outcome === 'DONE') {
      await client.invalidateQueries({ queryKey: ['design-check', id] });
      await client.invalidateQueries({ queryKey: ['design-checks'] });
    }
  };
  const failed = () => setSaid({ text: t('app.designcheck.failed'), error: true });
  const act = useMutation({
    mutationFn: (action: 'check' | 'read') => post<DesignCheckAnswer>(base + '/' + action, {}, csrf),
    onSuccess: answered,
    onError: failed,
  });
  const objects = useMutation({
    mutationFn: (change: { path: string; body: object }) => post<DesignCheckAnswer>(base + change.path, change.body, csrf),
    onSuccess: answered,
    onError: failed,
  });
  const search = useMutation({
    mutationFn: (value: string) => get<DesignCheckCandidates>(base + '/listings?' + new URLSearchParams({ sku: value }), new AbortController().signal),
    onSuccess: setFound,
    onError: failed,
  });
  const attach = useMutation({
    mutationFn: (listingId: string) => post<DesignCheckAnswer>(base + '/attach', { listingId }, csrf),
    onSuccess: async answer => {
      await answered(answer);
      if (answer.outcome === 'DONE' && answer.listingId) setAttached(answer.listingId);
    },
    onError: failed,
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
  const find = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSaid(null);
    setAttached('');
    search.mutate(sku.trim());
  };
  const groups = [...page.groups].sort((a, b) => RISKS.indexOf(a.level) - RISKS.indexOf(b.level));

  return <div className="files design-check" aria-busy={view.isFetching}>
    {back}
    <div className="page-head">
      <h1>{page.name}</h1>
      <p className="files-note">{page.project} · {fill(t('app.designcheck.facts'), page.width, page.height, page.kilobytes, marketplace)}</p>
    </div>
    <Caveat t={t} objects={page.objects != null} />
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}

    <section className="files-card design-check-verdict" aria-labelledby="design-check-verdict">
      <h2 id="design-check-verdict">{t('app.designcheck.verdict')}</h2>
      <p><span className="listing-chip design-check-level" data-risk={page.level}>{page.levelLabel}</span></p>
      {page.takenDown && <TakenDownNote t={t} match={page.takenDown} />}
      {page.notes.map(note => <p key={note} className="files-warn">{note}</p>)}
      <p className="files-note">{fill(t('app.designcheck.checked_at'), page.checkedAt)}{page.uploader && <> · {fill(t('app.designcheck.by'), page.uploader)}</>}</p>
      {page.canRecheck && <div className="files-actions">
        <button type="button" className="btn" disabled={act.isPending} onClick={() => { setSaid(null); act.mutate('check'); }}>{t('app.designcheck.recheck')}</button>
      </div>}
    </section>

    <div className="design-check-cols">
      <figure className="files-card design-check-picture">
        <a href={picture} target="_blank" rel="noopener noreferrer" aria-label={t('app.designcheck.picture_open')}>
          <img src={picture} alt={fill(t('app.designcheck.picture_alt'), page.name)} width={page.width} height={page.height} /></a>
      </figure>
      <div className="design-check-texts">
        <section className="files-card" aria-labelledby="design-check-read">
          <h2 id="design-check-read">{t('app.designcheck.read.heading')}</h2>
          <p className={page.readFull ? 'files-note' : 'files-warn'}>{page.readLabel}</p>
          {page.lines.length > 0
            ? <ul className="design-check-lines">{page.lines.map((line, at) => <li key={at}>{line.text}
              {line.unsure && <span className="files-note"> ({t('app.designcheck.read.unsure')})</span>}</li>)}</ul>
            : page.readFull && <p className="files-note">{t('app.designcheck.read.none')}</p>}
          {page.canReadAgain && <div className="files-actions">
            <button type="button" className="btn btn-small" disabled={act.isPending} onClick={() => { setSaid(null); act.mutate('read'); }}>{t('app.designcheck.read.again')}</button>
          </div>}
        </section>
        <section className="files-card" aria-labelledby="design-check-typed">
          <h2 id="design-check-typed">{t('app.designcheck.typed.heading')}</h2>
          {page.typedText ? <pre className="design-check-typed">{page.typedText}</pre> : <p className="files-note">{t('app.designcheck.typed.none')}</p>}
        </section>
      </div>
    </div>

    {page.objects && <section className="files-card" aria-label={t('app.objects.title')}>
      <PictureObjectsBlock t={t} seen={page.objects} busy={objects.isPending}
        answer={(code, answers) => { setSaid(null); objects.mutate({ path: '/objects/' + encodeURIComponent(code), body: { answers } }); }}
        again={() => { setSaid(null); objects.mutate({ path: '/look', body: {} }); }} />
    </section>}

    <section className="files-card" aria-labelledby="design-check-findings">
      <h2 id="design-check-findings">{t('app.designcheck.findings.heading')}</h2>
      {groups.map(group => <div key={group.level} className="design-check-group">
        <h3><span className="listing-chip" data-risk={group.level}>{group.label}</span> <span className="tab-count">{group.findings.length}</span></h3>
        {group.findings.length === 0 ? <p className="files-note">{t('app.designcheck.findings.none')}</p>
          : <ul className="listing-rules">{group.findings.map((finding, at) => <li key={at} className="listing-rule"
            data-severity={group.level === 'FIX' ? 'severe' : group.level === 'WATCH' ? 'caution' : undefined}>
            <span>{finding.message}</span>
            {finding.mark && <> <q>{finding.mark}</q></>}
            <span className="files-note"> · {finding.where} · {finding.source}</span>
            {finding.suggestion && <p className="files-note">{finding.suggestion}</p>}
            {finding.uspto && <UsptoStatus t={t} csrf={csrf} filing={finding.uspto} path={base + '/uspto-check'}
              changed={() => { void client.invalidateQueries({ queryKey: ['design-check', id] }); }} />}
          </li>)}</ul>}
      </div>)}
    </section>

    {page.takedowns && (page.takedowns.canRecord || page.takedowns.entries.length > 0) && <TakedownsBlock t={t} takedowns={page.takedowns} busy={objects.isPending}
      record={report => { setSaid(null); objects.mutate({ path: '/takedowns', body: report }); }}
      undo={entry => { setSaid(null); objects.mutate({ path: '/takedowns/' + encodeURIComponent(entry) + '/undo', body: {} }); }} />}

    {page.canAttach && <section className="files-card" aria-labelledby="design-check-attach">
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
            : <button type="button" className="btn btn-small" disabled={attach.isPending} onClick={() => { setSaid(null); attach.mutate(item.listingId); }}>
              {t('app.designcheck.attach.submit')}</button>}
        </li>)}</ul>)}
    </section>}
  </div>;
}
