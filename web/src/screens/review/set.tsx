import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { lazy, Suspense, useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ReviewCell, ReviewDecision, ReviewGridRow, ReviewSaid, ReviewSet, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, post } from '../shared';
import type { Envelope } from '../shared';
import { Modal, refusal, Writing } from './parts';
import { Side } from './side';
import '../files.css';
import './review.css';

/** A set may be too big for one answer: the parts are read one after the other, so nothing is approved that was not on the page. */
async function read(address: string, from: URLSearchParams, signal: AbortSignal): Promise<ReviewSet> {
  const part = (start: number) => {
    const query = new URLSearchParams(from);
    if (start) query.set('from', String(start));
    return request<Envelope<ReviewSet>>(address + (query.size ? '?' + query : ''), { signal }).then(body => body.data);
  };
  const set = await part(0);
  let next = set.next;
  while (next) {
    const more = await part(next);
    set.grid.push(...more.grid);
    next = more.next;
  }
  return set;
}

const DesignPanel = lazy(() => import('../design/panel'));

type Target = { row: string; column: string | null };
type Open =
  | { kind: 'cell'; target: Target; label: string }
  // what is approved is what was on the page when the box was opened
  | { kind: 'approve'; round: string; seen: Record<string, string> }
  | { kind: 'changes'; round: string }
  | { kind: 'keys' };

const cellId = (row: string, column: string | null) => column ? 'cell-' + row + '-' + column : 'row-' + row;

export default function ReviewSetScreen({ t, csrf, investigationOnly = false }: { t: Translate; csrf: string; investigationOnly?: boolean }) {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const location = useLocation();
  const client = useQueryClient();
  const row = params.get('row') ?? '';
  const all = params.get('all') === '1';
  const query = new URLSearchParams(Object.entries({ row, all: all ? 'true' : '' }).filter(([, value]) => value));
  const view = useQuery({
    queryKey: ['review', 'set', id, row, all],
    queryFn: ({ signal }) => read('/review/' + encodeURIComponent(id), query, signal),
    // the page changes only when the reviewer changes it: what they read stays what they read
    refetchOnWindowFocus: false,
    retry: false,
  });
  const set = view.data;

  // any row of a set names its page: the address becomes the one of the set, with that row in view
  useEffect(() => {
    if (set && set.id !== id) {
      const next = new URLSearchParams(params);
      next.set('row', id);
      navigate({ pathname: '/review/' + set.id, search: next.toString() }, { replace: true });
    }
  }, [set, id, params, navigate]);

  const arrived = (location.state as { said?: string } | null)?.said;
  const [said, setSaid] = useState<{ done: boolean; text: string } | null>(arrived ? { done: true, text: arrived } : null);
  const [blockers, setBlockers] = useState<string[]>([]);
  const [open, setOpen] = useState<Open | null>(null);
  const [filter, setFilter] = useState('');
  const [current, setCurrent] = useState(row);
  const [outlined, setOutlined] = useState('');
  const target = useRef<Target | null>(null);
  const grid = useRef<HTMLTableElement>(null);
  const search = useRef<HTMLInputElement>(null);

  const refresh = () => {
    void client.invalidateQueries({ queryKey: ['review'] });
    void client.invalidateQueries({ queryKey: ['nav'] });
  };
  const failed = (error: unknown) => {
    setOpen(null);
    setSaid({ done: false, text: refusal(error, t) });
    if (error instanceof ApiError && error.status === 409) refresh();
  };
  const write = useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) => post<ReviewSaid>('/review/' + set?.id + path, body, csrf),
    onSuccess: result => {
      setOpen(null);
      setSaid({ done: true, text: result.message ?? '' });
      refresh();
    },
    onError: failed,
  });
  const act = (path: string, body: unknown) => write.mutateAsync({ path, body });
  const decide = useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) => post<ReviewDecision>('/review/' + set?.id + path, body, csrf),
    onSuccess: result => {
      setOpen(null);
      if (!result.done) {
        setSaid(null);
        setBlockers(result.blockers);
        return;
      }
      setBlockers([]);
      refresh();
      navigate(result.next ? '/review/' + result.next : '/review', { state: { said: result.message } });
    },
    onError: failed,
  });

  const goTo = (rowId: string, column: string | null) => {
    const element = document.getElementById(cellId(rowId, column)) ?? document.getElementById(cellId(rowId, null));
    setCurrent(rowId);
    if (!element) {
      // a row that is not in the grid (approved, nothing changed): the server is asked to put it there
      const next = new URLSearchParams(params);
      next.set('row', rowId);
      setParams(next, { replace: true });
      return;
    }
    element.scrollIntoView?.({ block: 'center', inline: 'center' });
    (element.querySelector<HTMLElement>('button') ?? element).focus({ preventScroll: true });
    setOutlined(element.id);
    target.current = { row: rowId, column };
  };

  const label = (place: Target) => {
    const sku = set?.grid.find(line => line.id === place.row)?.sku ?? '';
    const header = set?.columns.find(column => column.key === place.column)?.header;
    return header ? fill(t('app.review.cell.place'), sku, header) : sku;
  };
  const comment = (place: Target) => setOpen({ kind: 'cell', target: place, label: label(place) });

  const waiting = !!set?.round;
  const blocked = (set?.blockedRows.length ?? 0) > 0;
  const mayApprove = !investigationOnly && !!set && waiting && !set.own && set.unapproved > 0 && (!blocked || set.canOpenGate) && !view.isFetching && !decide.isPending;
  const maySendBack = !!set && waiting && !set.own && !decide.isPending;
  const startApprove = () => {
    if (!mayApprove || !set) return;
    const seen: Record<string, string> = {};
    set.grid.forEach(line => { if (line.hash) seen[line.id] = line.hash; });
    setOpen({ kind: 'approve', round: set.round, seen });
  };
  const startChanges = () => { if (maySendBack && set) setOpen({ kind: 'changes', round: set.round }); };

  // The keys of the console's review: j and k move between rows, c writes about the cell that has the focus, a and r open the two decisions,
  // / goes to the filter of rows and ? lists them. Never while somebody types, never over a box. Escape leaves a field.
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey) return;
      const at = event.target;
      if (at instanceof HTMLElement && (at.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(at.tagName))) {
        if (event.key === 'Escape') at.blur();
        return;
      }
      if (document.querySelector('dialog[open]')) return;
      if (event.key === 'j' || event.key === 'k') {
        const lines = [...grid.current?.querySelectorAll<HTMLElement>('tr[data-row]') ?? []];
        if (!lines.length) return;
        const now = lines.findIndex(line => line.contains(document.activeElement));
        const next = lines[now < 0 ? 0 : Math.min(lines.length - 1, Math.max(0, now + (event.key === 'j' ? 1 : -1)))];
        next.focus({ preventScroll: true });
        next.scrollIntoView?.({ block: 'nearest' });
        const rowId = next.dataset.row ?? '';
        setCurrent(rowId);
        target.current = { row: rowId, column: null };
      } else if (event.key === 'c') {
        if (!target.current) return;
        comment(target.current);
      } else if (event.key === 'a') startApprove();
      else if (event.key === 'r') startChanges();
      else if (event.key === 'n') { if (!set?.nextSet) return; navigate('/review/' + set.nextSet); }
      else if (event.key === '/') search.current?.focus();
      else if (event.key === '?') setOpen({ kind: 'keys' });
      else return;
      event.preventDefault();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  });

  const back = <Link to="/review">{t('app.review.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.review.title')}</h1><section className="state"><p>{t('app.review.set.missing')}</p>
      <Link className="primary" data-primary="true" to="/review">{t('app.review.back')}</Link></section></div>;
  }
  if (view.error && !set) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  if (!set) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const wanted = filter.trim().toLocaleLowerCase();
  const listed = set.rows.filter(line => !wanted || line.sku.toLocaleLowerCase().includes(wanted));
  const groups = [...new Set(listed.map(line => line.group))];
  const toggle = () => {
    const next = new URLSearchParams(params);
    if (all) next.delete('all');
    else next.set('all', '1');
    setParams(next, { replace: true });
  };

  return <div className="files review" aria-busy={view.isFetching || write.isPending || decide.isPending}>
    {back}
    <header className="review-head">
      <h1>{set.sku}</h1>
      <p>{set.title}</p>
      <p className="files-note">{[set.account, set.brand, set.marketplace].filter(Boolean).join(' · ')} · <span className="review-chip">{set.status}</span>
        {waiting && <> {fill(t('app.review.sent'), set.sentBy, set.sentAt)}</>}</p>
      <div className="files-actions">
        <a href={set.setHref}>{t('app.review.set.open')}</a>
        <button type="button" className={button} aria-pressed={all} onClick={toggle}>{t('app.review.columns.all')}</button>
        <button type="button" className={button} onClick={() => setOpen({ kind: 'keys' })}>{t('app.review.keys')}</button>
      </div>
    </header>

    {said && <p className={said.done ? 'files-note' : 'files-error'} role={said.done ? 'status' : 'alert'}>{said.text}</p>}
    {!waiting && <p className="files-warn">{t('app.review.not_waiting')}</p>}
    {set.own && waiting && <p className="files-warn">{t('app.review.own')}</p>}
    {blocked && <div className="files-warn">
      <p>{set.canOpenGate ? t('app.review.gate.lead') : t('app.review.gate.blocked')}</p>
      <ul>{(blockers.length ? blockers : set.blockedRows).map(line => <li key={line}>{line}</li>)}</ul>
    </div>}
    {!blocked && blockers.length > 0 && <div className="files-error" role="alert"><ul>{blockers.map(line => <li key={line}>{line}</li>)}</ul></div>}

    <div className="review-layout">
      <nav className="review-rows files-card" aria-label={t('app.review.rows')}>
        <label className="files-field">{t('app.review.rows.filter')}
          <input ref={search} type="search" value={filter} onChange={event => setFilter(event.target.value)} />
        </label>
        {groups.map(group => <div key={group}>
          <h2>{listed.find(line => line.group === group)?.groupLabel}</h2>
          <ul>{listed.filter(line => line.group === group).map(line => <li key={line.id}>
            <button type="button" aria-current={current === line.id ? 'true' : undefined} onClick={() => goTo(line.id, null)}>{line.sku}</button>
            {line.errors > 0 && <span className="review-chip review-chip-danger">{fill(t('app.review.row.errors'), line.errors)}</span>}
            {line.warnings > 0 && <span className="review-chip">{fill(t('app.review.row.warnings'), line.warnings)}</span>}
            {line.comments > 0 && <span className="review-chip">{fill(t('app.review.row.comments'), line.comments)}</span>}
          </li>)}</ul>
        </div>)}
      </nav>

      <section className="files-card review-grid">
        {set.grid.length === 0 ? <p className="files-note">{t('app.review.grid.empty')}</p>
          : <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.review.grid')}>
            <table ref={grid}>
              <thead><tr><th scope="col">{t('app.review.col.row')}</th>
                {set.columns.map(column => <th scope="col" key={column.key} className={column.longText ? 'review-long' : undefined}>{column.header}</th>)}</tr></thead>
              <tbody>{set.grid.map(line => <Row key={line.id} line={line} set={set} current={current === line.id} outlined={outlined}
                onFocus={column => { target.current = { row: line.id, column }; }} comment={comment} t={t} />)}</tbody>
            </table>
          </div>}
      </section>

      <Side set={set} busy={write.isPending} act={act} goTo={goTo} t={t} />
    </div>

    <Suspense fallback={null}><DesignPanel key={set.id} id={set.id} csrf={csrf} t={t} open onChanged={refresh} /></Suspense>

    <div className="review-bar" role="toolbar" aria-label={t('app.review.actions')} tabIndex={-1} data-actionbar>
      <span>{fill(t('app.review.bar.count'), set.unapproved, set.fresh, set.changed)} · {fill(t('app.review.bar.comments'), set.newComments)}</span>
      {!investigationOnly && <button type="button" className="primary" data-primary="true" disabled={!mayApprove} onClick={startApprove}>
        {fill(t('app.review.approve'), set.unapproved)}</button>}
      <button type="button" className={button} disabled={!maySendBack} onClick={startChanges}>{t('app.review.changes')}</button>
      {set.nextSet
        ? <Link to={'/review/' + set.nextSet}>{t('app.review.next')}</Link>
        : <span className="files-note">{t('app.review.next.none')}</span>}
    </div>

    {open?.kind === 'cell' && <Modal title={t('app.review.cell.title')} onClose={() => setOpen(null)}>
      <p>{open.label}</p>
      <Writing label={t('app.review.comment.body')} send={t('app.review.comment.send')} sentences={set.sentences} required busy={write.isPending}
        onSend={body => act('/comments', { listing: open.target.row, column: open.target.column, body })} onCancel={() => setOpen(null)} t={t} />
    </Modal>}
    {open?.kind === 'approve' && <Approve set={set} busy={decide.isPending} onCancel={() => setOpen(null)} t={t}
      onApprove={(gate, reason) => decide.mutate({ path: '/approve', body: { round: open.round, seen: open.seen, open: gate, reason } })} />}
    {open?.kind === 'changes' && <Modal title={t('app.review.changes')} onClose={() => setOpen(null)}>
      <p>{fill(t('app.review.changes.text'), set.newComments)}</p>
      <Writing label={set.newComments === 0 ? t('app.review.changes.required') : t('app.review.changes.optional')} send={t('app.review.changes')}
        sentences={set.sentences} required={set.newComments === 0} busy={decide.isPending} onCancel={() => setOpen(null)} t={t}
        onSend={note => { decide.mutate({ path: '/changes', body: { round: open.round, note } }); }} />
    </Modal>}
    {open?.kind === 'keys' && <Modal title={t('app.review.keys')} onClose={() => setOpen(null)}>
      <dl className="review-keys">
        <div><dt><kbd>j</kbd></dt><dd>{t('app.review.key.next')}</dd></div>
        <div><dt><kbd>k</kbd></dt><dd>{t('app.review.key.previous')}</dd></div>
        <div><dt><kbd>c</kbd></dt><dd>{t('app.review.key.comment')}</dd></div>
        {!investigationOnly && <div><dt><kbd>a</kbd></dt><dd>{t('app.review.key.approve')}</dd></div>}
        <div><dt><kbd>n</kbd></dt><dd>{t('app.review.key.nextset')}</dd></div>
        <div><dt><kbd>r</kbd></dt><dd>{t('app.review.changes')}</dd></div>
        <div><dt><kbd>/</kbd></dt><dd>{t('app.review.rows.filter')}</dd></div>
        <div><dt><kbd>?</kbd></dt><dd>{t('app.review.keys')}</dd></div>
      </dl>
      <button type="button" className={button} onClick={() => setOpen(null)}>{t('app.review.close')}</button>
    </Modal>}
  </div>;
}

function Row({ line, set, current, outlined, onFocus, comment, t }: {
  line: ReviewGridRow; set: ReviewSet; current: boolean; outlined: string;
  onFocus: (column: string | null) => void; comment: (target: Target) => void; t: Translate;
}) {
  const note = (column: string | null, header: string) => <button type="button" className="review-note"
    aria-label={column ? fill(t('app.review.cell.write'), line.sku, header) : fill(t('app.review.row.write'), line.sku)}
    onClick={() => comment({ row: line.id, column })}>{t('app.review.write')}</button>;
  const value = (cell: ReviewCell) => cell.before != null
    ? <><del>{cell.before}</del> <ins>{cell.value}</ins></>
    : <span>{cell.value}</span>;
  return <tr data-row={line.id} tabIndex={-1} aria-current={current ? 'true' : undefined}>
    <th scope="row" id={cellId(line.id, null)} tabIndex={-1} className={outlined === cellId(line.id, null) ? 'review-target' : undefined}>
      <span>{line.sku}</span>
      <span className="review-chip">{line.groupLabel}</span>
      <span className="files-note review-basis">{line.basis}</span>
      {note(null, '')}
    </th>
    {set.columns.map((column, index) => {
      const cell = line.cells[index];
      const at = cellId(line.id, column.key);
      return <td key={column.key} id={at} data-mark={cell?.mark ?? undefined} onFocus={() => onFocus(column.key)} onClick={() => onFocus(column.key)}
        className={[cell?.before != null ? 'review-diff' : '', outlined === at ? 'review-target' : ''].filter(Boolean).join(' ') || undefined}>
        {cell && value(cell)}
        {cell?.markLabel && <span className="review-chip">{cell.markLabel}</span>}
        {note(column.key, column.header)}
      </td>;
    })}
  </tr>;
}

function Approve({ set, busy, onApprove, onCancel, t }: {
  set: ReviewSet; busy: boolean; onApprove: (open: boolean, reason: string) => void; onCancel: () => void; t: Translate;
}) {
  const [gate, setGate] = useState(false);
  const [reason, setReason] = useState('');
  const blocked = set.blockedRows.length > 0;
  return <Modal title={t('app.review.approve.title')} onClose={onCancel}>
    <p>{fill(t('app.review.approve.text'), set.unapproved, set.sku)}</p>
    <p className="files-note">{t('app.review.approve.hint')}</p>
    <form className="review-form" onSubmit={event => { event.preventDefault(); onApprove(blocked && gate, reason.trim()); }}>
      {blocked && <>
        <ul>{set.blockedRows.map(line => <li key={line}>{line}</li>)}</ul>
        <label className="files-check"><input type="checkbox" checked={gate} onChange={event => setGate(event.target.checked)} />{t('app.review.gate.open')}</label>
        <label className="files-field">{t('app.review.gate.reason')}
          <textarea rows={2} maxLength={500} required={gate} value={reason} onChange={event => setReason(event.target.value)} />
        </label>
      </>}
      <div className="files-actions">
        <button type="button" className={button} onClick={onCancel}>{t('app.review.cancel')}</button>
        <button type="submit" className="primary" disabled={busy || (blocked && (!gate || !reason.trim()))}>{fill(t('app.review.approve'), set.unapproved)}</button>
      </div>
    </form>
  </Modal>;
}
