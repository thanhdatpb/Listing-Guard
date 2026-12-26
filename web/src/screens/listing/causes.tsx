import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { Link } from 'react-router';
import { ApiError } from '../../api/client';
import type { DesignAnswer, ListingActionResult, ListingAnswer, ListingCause, ListingCauseAction, ListingCauseKeep, ListingCausePlace, ListingCauses, ListingEditBody,
  ListingOperated, ListingOperationBody, Translate } from '../../api/client';
import { DESIGN, useTyped } from '../../drafts';
import type { Typed } from '../../drafts';
import { usePolling } from '../../ui/polling';
import { fill, get, post } from '../shared';

type Change = ListingOperated['changes'][number];
type Said = { text: string; error: boolean } | null;

/** What the panel needs of the grid, or of the fields, it stands beside. */
export type Beside = {
  /** The cause whose rows are the only ones shown, '' for every row. */
  only: string;
  narrow: (cause: { id: string; title: string; rows: string[] } | null) => void;
  /** Goes to a cell, or to what was found in the whole row when there is no column. */
  goTo: (row: string, column: string | null, start: number | null, end: number | null) => void;
  /** The text typed and not saved, as a test of it is sent. */
  edit: () => ListingEditBody;
  /** Puts the values into the cells as typed text: nothing is saved by it. */
  put: (changes: Change[]) => void;
  label: (column: string) => string;
  /** The check the list waited for has ended. */
  checked: () => void;
};

/** How many of the things that are left are shown before somebody asks for the rest. */
const FIRST = 5;
/** How much of the text around a change is shown with it. */
const AROUND = 30;

/** Whether the panel stands open: as the person left it, else open where there is room for it beside the content. In memory only. */
let left: boolean | null = null;
const roomy = () => window.matchMedia?.('(min-width: 1100px)').matches ?? true;
/** The last reason given for a cause: when the text changes the reason is asked for again, and it is mostly the same. In memory only. */
const reasons = new Map<string, { verdict: string; note: string }>();

const gone = (error: unknown) => error instanceof ApiError && (error.status === 403 || error.status === 404);

/**
 * The part of a text a change is about, in whole words, with a little of what stands around it: a description shown twice in full would hide the one word that differs.
 */
export function difference(before: string, after: string) {
  const most = Math.min(before.length, after.length);
  let start = 0;
  while (start < most && before[start] === after[start]) start++;
  let end = 0;
  while (end < most - start && before[before.length - 1 - end] === after[after.length - 1 - end]) end++;
  while (start > 0 && !/\s/.test(before[start - 1])) start--;
  while (end > 0 && !/\s/.test(before[before.length - end])) end--;
  const head = before.slice(0, start);
  const tail = before.slice(before.length - end);
  return {
    head: head.length > AROUND ? '…' + head.slice(-AROUND).replace(/^\S*/, '') : head,
    before: before.slice(start, before.length - end), after: after.slice(start, after.length - end),
    tail: tail.length > AROUND ? tail.slice(0, AROUND).replace(/\S*$/, '') + '…' : tail,
  };
}

/** What would change in one cell: the words that go and the words that come. */
function Changed({ change, label, t }: { change: Change; label: string; t: Translate }) {
  const part = difference(change.before, change.after);
  const text = (whole: string, words: ReactNode) => whole.trim() === '' ? <span className="files-note">{t('app.causes.blank')}</span> : <>{part.head}{words}{part.tail}</>;
  return <li>
    <b>{[change.sku, label].filter(Boolean).join(' · ')}</b>
    <dl>
      <div><dt>{t('app.listing.ops.before')}</dt><dd>{text(change.before, part.before && <del>{part.before}</del>)}</dd></div>
      <div><dt>{t('app.listing.ops.after')}</dt><dd>{text(change.after, part.after && <ins>{part.after}</ins>)}</dd></div>
    </dl>
  </li>;
}

type FormProps = { t: Translate; csrf: string; id: string; cause: ListingCause; action: ListingCauseAction; close: () => void };

/** A mark replaced in every text, or a missing column filled: the server says what would change, and the person puts it into the grid. */
function ChangeForm({ t, csrf, id, cause, action, beside, typed, close, put, refused }: FormProps & {
  beside: Beside; typed: Typed; put: (changes: Change[]) => void; refused: (notice: string) => void;
}) {
  const [value, setValue] = useState(action.value ?? '');
  // what would change was worked out over the text that was typed then: over another text it says nothing any more
  const [answer, setAnswer] = useState<{ found: ListingOperated; over: Typed } | null>(null);
  const [failed, setFailed] = useState(false);
  const preview = useMutation({
    mutationFn: async (over: Typed) => {
      const body: ListingOperationBody = { op: action.code === 'FILL' ? 'fill' : 'replace', cause: cause.id, column: null, value, template: '', row: '', edit: beside.edit() };
      return { found: await post<ListingOperated>('/listings/' + encodeURIComponent(id) + '/operation', body, csrf), over };
    },
    onMutate: () => setFailed(false),
    onSuccess: worked => { if (worked.found.outcome === 'REJECTED') refused(worked.found.notice); else setAnswer(worked); },
    onError: () => setFailed(true),
  });
  const found = answer && answer.over === typed ? answer.found : null;
  const ready = found !== null && found.changes.length > 0;
  const submit = (event: FormEvent) => {
    event.preventDefault();
    preview.mutate(typed);
  };
  return <form className="cause-form" onSubmit={submit}>
    <label>{action.code === 'FILL' ? t('app.listing.ops.value') : t('app.causes.with')}
      <input autoFocus type="text" value={value} maxLength={action.max ?? undefined} onChange={event => { setValue(event.target.value); setAnswer(null); }} />
    </label>
    {action.hint && <p className="files-note">{action.hint}</p>}
    <p role="status">{found?.notice}</p>
    {failed && <p role="alert" className="files-error">{t('app.listing.edit.failed')}</p>}
    {ready && <div className="cause-changes" tabIndex={0} role="region" aria-label={t('app.listing.ops.result')}>
      <ul>{found.changes.slice(0, found.limit).map(change => <Changed key={change.row + change.column} change={change} label={beside.label(change.column)} t={t} />)}</ul>
      {found.changes.length > found.limit && <p className="files-note">{fill(t('app.listing.ops.more'), found.changes.length - found.limit)}</p>}
    </div>}
    {found && found.problems.length > 0 && <ul className="files-warn">{found.problems.map((problem, index) => <li key={index}>{problem.sku && <b>{problem.sku}: </b>}{problem.text}</li>)}</ul>}
    <div className="files-actions">
      <button type="submit" className={ready ? 'btn btn-small btn-quiet' : 'btn btn-small'} disabled={preview.isPending}>{t('app.listing.ops.preview')}</button>
      {ready && <button type="button" className="btn btn-small" onClick={() => put(found.changes)}>{t('app.listing.ops.apply')}</button>}
      <button type="button" className="btn btn-small btn-quiet" onClick={close}>{t('app.listing.ops.cancel')}</button>
    </div>
  </form>;
}

/** "Nên xem" left as it is, with a reason: whether the machine was wrong or right, and why it stays. It is of the text that is saved, so nothing of it may be typed over. */
function KeepForm({ t, csrf, id, cause, action, verdicts, unsaved, close, done, refused }: FormProps & {
  verdicts: ListingCauses['verdicts']; unsaved: boolean; done: (notice: string) => void; refused: (notice: string) => void;
}) {
  const known = reasons.get(id + ' ' + cause.id);
  const [verdict, setVerdict] = useState(known?.verdict ?? '');
  const [note, setNote] = useState(known?.note ?? '');
  const [failed, setFailed] = useState('');
  const keep = useMutation({
    mutationFn: () => post<ListingAnswer>('/listings/' + encodeURIComponent(id) + '/causes/keep', { cause: cause.id, verdict, note } satisfies ListingCauseKeep, csrf),
    onMutate: () => setFailed(''),
    onSuccess: answer => {
      if (answer.outcome === 'DONE') {
        reasons.set(id + ' ' + cause.id, { verdict, note });
        done(answer.notice);
      } else if (answer.outcome === 'CONFLICT') refused(answer.notice);
      else setFailed(answer.notice);
    },
    onError: () => setFailed(t('app.listing.edit.failed')),
  });
  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (verdict && note.trim() && !unsaved) keep.mutate();
  };
  return <form className="cause-form" onSubmit={submit}>
    <fieldset>
      <legend>{t('app.causes.keep.question')}</legend>
      {verdicts.map((choice, index) => <label key={choice.code} className="files-check">
        <input type="radio" name="verdict" required autoFocus={known ? known.verdict === choice.code : index === 0} value={choice.code} checked={verdict === choice.code} onChange={() => setVerdict(choice.code)} />
        {choice.label}</label>)}
    </fieldset>
    <label>{t('app.causes.keep.reason')}
      <textarea rows={2} required maxLength={action.max ?? undefined} value={note} onChange={event => setNote(event.target.value)} />
    </label>
    {action.hint && <p className="files-note">{action.hint}</p>}
    {unsaved && <p className="files-warn">{t('app.causes.keep.first')}</p>}
    {failed && <p role="alert" className="files-error">{failed}</p>}
    <div className="files-actions">
      <button type="submit" className="btn btn-small" disabled={keep.isPending || unsaved || !verdict || !note.trim()}>{t('app.causes.keep.save')}</button>
      <button type="button" className="btn btn-small btn-quiet" onClick={close}>{t('app.listing.ops.cancel')}</button>
    </div>
  </form>;
}

/** Something printed on the product: its design goes back to the designer, with what to change (ADR-124). */
function AskForm({ t, csrf, action, close, done, refused }: FormProps & { done: (notice: string) => void; refused: (notice: string) => void }) {
  const [note, setNote] = useState(action.value ?? '');
  const [failed, setFailed] = useState(false);
  const ask = useMutation({
    mutationFn: () => post<DesignAnswer>('/design-checks/' + encodeURIComponent(action.design ?? '') + '/return', { note }, csrf),
    onMutate: () => setFailed(false),
    onSuccess: answer => (answer.outcome === 'DONE' ? done : refused)(answer.notice),
    onError: () => setFailed(true),
  });
  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (note.trim()) ask.mutate();
  };
  return <form className="cause-form" onSubmit={submit}>
    {action.hint && <p className="files-note">{action.hint}</p>}
    <label>{t('app.designcheck.return.note')}
      <textarea autoFocus rows={3} required maxLength={action.max ?? undefined} value={note} onChange={event => setNote(event.target.value)} />
    </label>
    {failed && <p role="alert" className="files-error">{t('app.listing.edit.failed')}</p>}
    <div className="files-actions">
      <button type="submit" className="btn btn-small" disabled={ask.isPending || !note.trim()}>{t('app.designcheck.return.submit')}</button>
      <button type="button" className="btn btn-small btn-quiet" onClick={close}>{t('app.listing.ops.cancel')}</button>
    </div>
  </form>;
}

const FORMS = ['REPLACE', 'FILL', 'KEEP', 'ASK'];

/**
 * "Còn n việc trước khi gửi duyệt" (ADR-125): one card for each cause of the whole listing or set, the worst first, with every place it stands in, where it comes from
 * and the one step that helps most. What was found, the words, the order and what may be done are the server's. Nothing here saves a text: a change goes into the grid
 * as typed text. On "Ảnh" there is no grid ({@code beside} is missing), so what stands in a text leads to the tab it is on.
 */
export function CausesPanel({ t, csrf, id, beside }: { t: Translate; csrf: string; id: string; beside?: Beside }) {
  const client = useQueryClient();
  const typed = useTyped(id);
  const poll = usePolling();
  const view = useQuery({
    queryKey: ['listing', 'causes', id],
    queryFn: ({ signal }) => get<ListingCauses>('/listings/' + encodeURIComponent(id) + '/causes', signal),
    refetchOnWindowFocus: false,
    refetchInterval: query => poll(query.queryHash, query.state.data?.pending),
    retry: false,
  });
  const [open, setOpen] = useState(() => left ?? roomy());
  const [all, setAll] = useState(false);
  const [said, setSaid] = useState<Said>(null);
  const [form, setForm] = useState<{ cause: string; code: string } | null>(null);
  // the cells a cause was dealt with in: its card says so while they are not saved
  const [given, setGiven] = useState<Record<string, [string, string][]>>({});
  const title = useRef<HTMLButtonElement>(null);
  const opener = useRef<HTMLButtonElement>(null);
  const waited = useRef(false);
  const data = view.data;

  useEffect(() => {
    if (!data) return;
    if (waited.current && !data.pending) beside?.checked();
    waited.current = data.pending;
    // the rows the grid is narrowed to are those of the cause as it is now
    if (beside?.only) {
      const cause = data.causes.find(one => one.id === beside.only);
      beside.narrow(cause ? { id: cause.id, title: cause.title, rows: cause.rows.map(row => data.rows[row]) } : null);
    }
  }, [data]);

  const again = () => client.invalidateQueries({ queryKey: ['listing', 'causes', id] });
  const close = () => {
    setForm(null);
    opener.current?.focus();
  };
  const refused = (notice: string) => {
    setSaid({ text: notice, error: true });
    setForm(null);
    void again();
  };
  // the card may be gone in a moment, so the focus goes to the title, which says how many are left
  const done = (notice: string) => {
    setSaid({ text: notice, error: false });
    setForm(null);
    title.current?.focus();
    void again();
  };
  const recheck = useMutation({
    mutationFn: () => post<ListingActionResult>('/listings/recheck', { ids: [id] }, csrf),
    onSuccess: async result => {
      setSaid(result.done > 0 ? { text: fill(t('app.listings.recheck.done'), result.done, result.rows), error: false }
        : { text: result.lines.map(line => line.text).join(' ') || t('app.listing.edit.failed'), error: true });
      await again();
    },
    onError: () => setSaid({ text: t('app.listing.edit.failed'), error: true }),
  });

  // listings that are not checked at all, or one that is not the person's to see: the page beside it says what there is to say
  if (gone(view.error)) return null;
  const unread = view.error && <p role="alert" className="files-error">{t('app.causes.failed')} <button type="button" className="listing-link" onClick={() => { void view.refetch(); }}>
    {t('app.web.retry')}</button></p>;
  if (!data) return <aside className="editor-causes" aria-busy={view.isFetching}>{unread || <h2 className="files-note">{t('app.web.loading')}</h2>}</aside>;

  const address = (place: ListingCausePlace) => {
    const query = new URLSearchParams(data.rows.length > 1 ? { row: data.rows[place.row] } : {});
    if (place.picture) query.set('picture', place.picture);
    const chosen = query.toString();
    return '/listings/' + encodeURIComponent(id) + (place.picture ? '/images' : '') + (chosen && '?' + chosen);
  };
  const lead = (place: ListingCausePlace) => beside?.goTo(data.rows[place.row], place.column, place.start, place.end);
  const where = (place: ListingCausePlace) => beside && !place.picture
    ? <button type="button" className="listing-link" onClick={() => lead(place)}>{place.label}</button>
    : <Link className="listing-link" to={address(place)}>{place.label}</Link>;
  const isTyped = (row: string, column: string) => typed[row]?.[column] !== undefined;
  // dealt with in the grid and not saved: the cells it was replaced in, else every text it stands in, when all of them are known
  const dealt = (cause: ListingCause) => {
    const cells = given[cause.id] ?? (cause.morePlaces ? [] : cause.places.filter(place => place.column && !place.picture && place.column !== DESIGN)
      .map((place): [string, string] => [data.rows[place.row], place.column ?? '']));
    return cells.length > 0 && cells.every(([row, column]) => isTyped(row, column));
  };

  const card = (cause: ListingCause, index: number) => {
    const name = 'cause-' + (cause.done ? 'done-' : '') + index;
    const text = cause.places.find(place => !place.picture);
    const picture = cause.places.find(place => place.picture);
    // without the grid there is one way to what stands in a text: the tab it is on
    const toContent = !beside && text && cause.actions.some(action => ['REPLACE', 'FILL', 'GOTO'].includes(action.code));
    const actions = cause.actions.filter(action => beside || !['REPLACE', 'FILL', 'GOTO'].includes(action.code));
    const run = (action: ListingCauseAction, look: string) => {
      const props = { className: look, 'aria-describedby': name };
      if (action.code === 'DESIGN') return <Link key={action.code} {...props} to={'/design-check/' + encodeURIComponent(action.design ?? '')}>{action.label}</Link>;
      if (action.code === 'PICTURE') return picture && <Link key={action.code} {...props} to={address(picture)}>{action.label}</Link>;
      if (action.code === 'GOTO') return text && <button key={action.code} type="button" {...props} onClick={() => lead(text)}>{action.label}</button>;
      const shown = form?.cause === cause.id && form.code === action.code;
      return <button key={action.code} type="button" {...props} aria-expanded={shown} onClick={event => {
        opener.current = event.currentTarget;
        setSaid(null);
        setForm(shown ? null : { cause: cause.id, code: action.code });
      }}>{action.label}</button>;
    };
    const asked = form?.cause === cause.id ? actions.find(action => action.code === form.code && FORMS.includes(action.code)) : undefined;
    const common = asked && { t, csrf, id, cause, action: asked, close };
    const ids = cause.rows.map(row => data.rows[row]);
    return <li key={cause.id} className="cause" data-level={cause.level}>
      <h3 id={name}><span className="listing-chip" data-risk={cause.level}>{cause.levelLabel}</span> {cause.title}</h3>
      {cause.state && <p className="files-note">{cause.state}</p>}
      {dealt(cause) && <p className="cause-typed">{t('app.causes.typed')}</p>}
      {cause.reasons[0]?.suggestion && <p>{cause.reasons[0].suggestion}</p>}
      {cause.reasons.length > 0 && <>
        <small className="files-note">{[cause.reasons[0].source, cause.reasons[0].date].filter(Boolean).join(' · ')}</small>
        <details>
          <summary>{t('app.causes.details')}</summary>
          <ul className="cause-why">{cause.reasons.map((reason, at) => <li key={at}>{reason.message}
            {at > 0 && reason.suggestion && reason.suggestion !== cause.reasons[0].suggestion && <span className="files-note"> {reason.suggestion}</span>}
            {at > 0 && <span className="files-note cause-source">{[reason.source, reason.date].filter(Boolean).join(' · ')}</span>}
            {reason.link && <> · <a className="listing-link" href={reason.link} target="_blank" rel="noopener noreferrer">{t('app.objects.logo.link')}</a></>}
          </li>)}</ul>
        </details>
      </>}
      {cause.kept.map((kept, at) => <p key={at} className="files-note">“{kept.text}” {kept.line}</p>)}
      <details className="cause-places">
        <summary>{cause.where}</summary>
        <ul>{cause.places.map((place, at) => <li key={at}>{where(place)}{place.text && <span className="files-note"> {place.text}</span>}</li>)}</ul>
        {cause.morePlaces && <p className="files-note">{cause.morePlaces}</p>}
        {beside && cause.rows.length > 1 && cause.rows.length < data.rows.length && <button type="button" className="btn btn-small btn-quiet" aria-pressed={beside.only === cause.id}
          onClick={() => beside.narrow(beside.only === cause.id ? null : { id: cause.id, title: cause.title, rows: ids })}>{t('app.causes.rows.only')}</button>}
      </details>
      {(actions.length > 0 || toContent) && <div className="files-actions">
        {actions.map((action, at) => run(action, at === 0 ? 'btn btn-small' : 'btn btn-small btn-quiet'))}
        {toContent && <Link className={actions.length === 0 ? 'btn btn-small' : 'btn btn-small btn-quiet'} aria-describedby={name} to={address(text)}>{t('app.causes.do.content')}</Link>}
      </div>}
      {common && <div onKeyDown={event => {
        if (event.key !== 'Escape') return;
        event.stopPropagation();
        close();
      }}>
        {asked.code === 'KEEP' ? <KeepForm {...common} verdicts={data.verdicts} unsaved={ids.some(row => typed[row] !== undefined)} done={done} refused={refused} />
          : asked.code === 'ASK' ? <AskForm {...common} refused={refused} done={notice => {
            done(notice);
            void client.invalidateQueries({ queryKey: ['design-checks'] });
            void client.invalidateQueries({ queryKey: ['design-check', asked.design] });
            void client.invalidateQueries({ queryKey: ['nav'] });
          }} />
            : beside && <ChangeForm key={asked.code} {...common} beside={beside} typed={typed} refused={refused} put={changes => {
              setGiven(current => ({ ...current, [cause.id]: changes.map(change => [change.row, change.column]) }));
              setForm(null);
              beside.put(changes);
            }} />}
      </div>}
    </li>;
  };

  const still = data.causes.filter(cause => !cause.done);
  const dealtWith = data.causes.filter(cause => cause.done);
  const rest = all ? 0 : Math.max(0, still.length - FIRST);
  return <aside className="editor-causes" aria-labelledby="causes-title" aria-busy={view.isFetching}>
    <h2 id="causes-title"><button ref={title} type="button" className="causes-fold" aria-expanded={open} aria-controls="causes-body" onClick={() => {
      left = !open;
      setOpen(!open);
    }}>{data.title}</button></h2>
    {unread}
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}
    <div id="causes-body" className="causes-body" hidden={!open}>
      {still.length > 0 && <ol className="causes">{still.slice(0, still.length - rest).map(card)}</ol>}
      {rest > 0 && <button type="button" className="btn btn-small" onClick={() => setAll(true)}>{fill(t('app.causes.list.more'), rest)}</button>}
      {data.more && <p className="files-note">{data.more}</p>}
      {dealtWith.length > 0 && <details className="causes-done"><summary>{fill(t('app.causes.list.done'), dealtWith.length)}</summary>
        <ol className="causes">{dealtWith.map(card)}</ol></details>}
      {data.notes.map(note => <p key={note} className="files-note">{note}</p>)}
      {data.canRecheck && <button type="button" className="btn btn-small" disabled={recheck.isPending} onClick={() => recheck.mutate()}>{t('app.listings.bulk.recheck')}</button>}
    </div>
  </aside>;
}
