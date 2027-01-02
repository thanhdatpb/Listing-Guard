import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import type { Query } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { lazy, Suspense, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import { DESIGN, discard, editBody, forget, keepOver, sending, typeText, useTyped, written } from '../../drafts';
import type { ListingAnswer, ListingChecked, ListingCheckedRow, ListingConflictRow, ListingEditBody, ListingFinding, ListingFindings, ListingOperated, ListingOperationBody, ListingPage, ListingPageColumn, ListingPageRow, ListingSaved, Translate, UsptoCheck } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { usePolling } from '../../ui/polling';
import { UsptoStatus } from '../../ui/UsptoCheck';
import { button, fill, post } from '../shared';
import type { Envelope } from '../shared';
import '../files.css';
import { CausesPanel } from './causes';
import type { Beside } from './causes';
import { CellEditor, Conflict, Market } from './edit';
import { Tracking } from './tracking';
import { EditorHead } from './head';
import ReviewPanelView from './review';
import { neighbours } from './neighbours';
import { Columns, Delete, Operations, Owner, Status, Stop } from './tools';
import type { Move } from './tools';
import './listing.css';

const DesignPanel = lazy(() => import('../design/panel'));
const Copilot = lazy(() => import('./copilot'));

type Span = { start: number; end: number; severity: string };
type Spans = Record<string, Record<string, Span[]>>;

const get = <T,>(path: string, signal: AbortSignal) => request<Envelope<T>>(path, { signal }).then(body => body.data);

/** The three words of the product, and the two for what was not fully checked: a chip that never says "Ổn" of what was not checked. */
function Risk({ risk }: { risk: { code: string; label: string } }) {
  return <span className="listing-chip" data-risk={risk.code}>{risk.label}</span>;
}

/** The text of a cell with the places the open findings point at marked. */
function Marked({ value, spans }: { value: string; spans: Span[] }) {
  const ranges = [...spans].sort((a, b) => a.start - b.start);
  const parts: (string | { text: string; severity: string })[] = [];
  let position = 0;
  for (const { start, end, severity } of ranges) {
    const from = Math.max(position, start);
    const to = Math.min(value.length, end);
    if (from >= to) continue;
    parts.push(value.slice(position, from), { text: value.slice(from, to), severity });
    position = to;
  }
  parts.push(value.slice(position));
  return <>{parts.map((part, index) => typeof part === 'string' ? part
    : <mark key={index} data-severity={part.severity}>{part.text}</mark>)}</>;
}

const cellId = (row: string, column: string) => 'cell-' + row + '-' + column;

/** What was found in a row, under the panel of what is left to do. */
const foundId = (row: string) => 'found-' + row;

const DESIGN_MAX = 2000;

function Cell({ row, shown, column, index, spans, edit }: {
  row: ListingPageRow; shown: ListingPageRow; column: ListingPageColumn; index: number; spans: Span[];
  edit: ((row: ListingPageRow, column: ListingPageColumn, stored: string) => ReactNode) | null;
}) {
  const stored = row.cells[index];
  const cell = shown.cells[index] ?? stored;
  const editing = stored.editable && edit !== null;
  return <td id={cellId(row.id, column.key) + (editing ? '-cell' : '')} tabIndex={-1} data-mark={cell.mark ?? undefined} title={cell.markLabel ?? undefined}
    className={column.multiline ? 'listing-long' : undefined}>
    {editing ? edit(row, column, stored.value) : spans.length > 0 ? <Marked value={stored.value} spans={spans} /> : stored.value}
  </td>;
}

/** The printed text in the grid of a set: typed into like a long cell, marked where a finding points when it is only read. */
function DesignCell({ row, spans, edit }: { row: ListingPageRow; spans: Span[]; edit: ((row: ListingPageRow) => ReactNode) | null }) {
  const editing = row.editable && edit !== null;
  return <td id={cellId(row.id, DESIGN) + (editing ? '-cell' : '')} tabIndex={-1} className="listing-long">
    {editing ? edit(row) : spans.length > 0 ? <Marked value={row.designText} spans={spans} /> : row.designText}
  </td>;
}

function Findings({ pictures, findings, columns, goTo, filing, draft, t }: {
  pictures: string; findings: ListingFindings; columns: ListingPageColumn[]; goTo: (column: string, start: number | null, end: number | null) => void;
  filing: (known: UsptoCheck) => ReactNode; draft: boolean; t: Translate;
}) {
  const label = (key: string | null | undefined) => columns.find(column => column.key === key)?.label;
  return <div className="listing-findings">
    {draft && <p className="files-note">{t('app.listing.draft')}</p>}
    <p className="files-note">
      <Risk risk={findings.risk} /> {findings.checkedAt && fill(t('app.listing.findings.checked'), findings.checkedAt)}
      {findings.checkedAt && !findings.trademarkRan && <> · {t('app.listing.findings.trademark.notrun')}</>}
    </p>
    {findings.classes && <p className="files-note">{findings.classes}</p>}
    {findings.stale && <p className="files-warn">{t('app.listing.findings.stale')}</p>}
    {!findings.stale && !findings.checkedAt && <p className="files-warn">{t('app.listing.findings.never')}</p>}
    {findings.checkedAt && findings.total === 0 && <p className="files-note">{t('app.listing.findings.none')}</p>}
    {findings.groups.map(group => <section key={group.field || 'general'} aria-label={group.label}>
      <h3>{group.label}{group.template && <> · {t('app.listing.findings.template')}</>}</h3>
      <ul>{group.findings.map((finding: ListingFinding, index) => <li key={index} data-severity={finding.severity}>
        <span className="listing-chip" data-severity={finding.severity}>{finding.level}</span> {finding.mark ? <><q>{finding.mark}</q>
          <details><summary>{t('app.causes.details')}</summary>{finding.message}
            {finding.suggestion && <span className="listing-suggestion">{finding.suggestion}</span>}
          </details></> : <>{finding.message}
          {finding.suggestion && <span className="listing-suggestion">{fill(t('app.listing.findings.suggestion'), finding.suggestion)}</span>}</>}
        <span className="files-note" title={finding.rule}> {finding.source}</span>
        {finding.image && <> <Link className="listing-link" to={pictures}>{t('app.listing.findings.image')}</Link></>}
        {group.column && <> <button type="button" className="listing-link" onClick={() => goTo(group.column ?? '', finding.start ?? null, finding.end ?? null)}>
          {fill(t('app.listing.findings.goto'), label(group.column) ?? group.column)}</button></>}
        {finding.uspto && filing(finding.uspto)}
      </li>)}</ul>
    </section>)}
  </div>;
}

export default function ListingScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const { id = '' } = useParams();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const view = useQuery({
    queryKey: ['listing', id],
    queryFn: ({ signal }) => get<ListingPage>('/listings/' + encodeURIComponent(id), signal),
    // what a person reads is what the page was when they opened it: a check that ends meanwhile does not move the text under them
    refetchOnWindowFocus: false,
    retry: false,
  });
  const page = view.data;
  // the cause whose rows are the only ones shown
  const [narrowed, setNarrowed] = useState<{ id: string; title: string; rows: string[] } | null>(null);
  // where the panel leads to, until it is drawn: its row may be left out, its column not in the grid; `at` is how new the page is it was looked up on
  const [aim, setAim] = useState<{ row: string; column: string | null; start: number | null; end: number | null; at: number } | null>(null);
  const [open, setOpen] = useState<string[]>([]);
  const [outlined, setOutlined] = useState('');
  // what was typed (only what differs from what is stored) is kept above the tabs of the listing; the tests of it and what the last save or test said are not
  const typed = useTyped(page?.id ?? id);
  const [checked, setChecked] = useState<Record<string, ListingCheckedRow>>({});
  // a page that was left after a write (children added) says what was done
  const arrived = (useLocation().state as { notice?: string } | null)?.notice;
  const [said, setSaid] = useState<{ text: string; error: boolean } | null>(() => arrived ? { text: arrived, error: false } : null);
  const [picked, setPicked] = useState<string[]>([]);
  const [conflict, setConflict] = useState<ListingConflictRow[] | null>(null);
  const [wide, setWide] = useState<{ row: string; column: string } | null>(null);
  const [preview, setPreview] = useState<ListingOperated | null>(null);

  // a row that somebody removed meanwhile takes its unsaved text along, and the page says so
  useEffect(() => {
    if (page?.id === id && forget(page)) setSaid({ text: t('app.listing.edit.gone'), error: true });
  }, [page, id, t]);
  // any listing of a set names its page: the address becomes the one of the set, with that row, or the one the address names, in view
  const focus = params.get('row') ?? page?.focus ?? '';
  useEffect(() => {
    if (page && page.id !== id) navigate({ pathname: '/listings/' + page.id, search: focus && '?row=' + focus }, { replace: true });
  }, [page, id, focus, navigate]);
  useEffect(() => {
    if (page && focus) document.getElementById('row-' + focus)?.scrollIntoView?.({ block: 'center' });
  }, [page, focus]);

  const single = page?.kind === 'SINGLE';
  // the findings of a listing that stands alone are the page: they are read at once; those of a row of a set when the row is opened
  const shown = useMemo(() => single && page ? page.rows.map(row => row.id) : open, [single, page, open]);
  const uspto = usePolling();
  const findingsPath = (rowId: string) => '/listings/' + encodeURIComponent(id) + '/findings/' + rowId;
  const results = useQueries({
    queries: shown.map(rowId => ({
      queryKey: ['listing', 'findings', id, rowId],
      queryFn: ({ signal }: { signal: AbortSignal }) => get<ListingFindings>(findingsPath(rowId), signal),
      refetchOnWindowFocus: false,
      refetchInterval: (query: Query<ListingFindings>) => uspto(query.queryHash,
        query.state.data?.groups.some(group => group.findings.some(finding => finding.uspto?.pending))),
      retry: false,
    })),
  });
  // a row that was tested has the findings of the test; the others the ones stored
  const findingsOf = useMemo(() => shown.map((rowId, index) => ({ draft: Boolean(checked[rowId]?.findings), data: checked[rowId]?.findings ?? results[index].data })), [shown, results, checked]);
  const spans = useMemo<Spans>(() => {
    const found: Spans = {};
    findingsOf.forEach((entry, index) => {
      for (const group of entry.data?.groups ?? []) {
        for (const finding of group.findings) {
          if (group.column && finding.start != null && finding.end != null) {
            ((found[shown[index]] ??= {})[group.column] ??= []).push({ start: finding.start, end: finding.end, severity: finding.severity });
          }
        }
      }
    });
    return found;
  }, [findingsOf, shown]);

  // ---- what the person typed
  const dirtyRows = Object.keys(typed);
  const dirty = dirtyRows.length > 0;
  const body = () => editBody(page);
  const type = (row: ListingPageRow, column: string, stored: string, text: string, on = page) => {
    if (on) typeText(on, row, column, stored, text);
    // the places a test pointed at moved with the text: the test of this row is not a test of the text any more
    setChecked(current => {
      if (!(row.id in current)) return current;
      const next = { ...current };
      delete next[row.id];
      return next;
    });
  };

  const refresh = async () => {
    await client.invalidateQueries({ queryKey: ['listing', id] });
    await client.invalidateQueries({ queryKey: ['listing', 'findings', id] });
    // a save may end when the person is on "Xem trước" already
    void client.invalidateQueries({ queryKey: ['listing', 'preview', id] });
    void client.invalidateQueries({ queryKey: ['listing', 'causes', id] });
    void client.invalidateQueries({ queryKey: ['nav'] });
  };
  const refusal = () => setSaid({ text: t('app.listing.edit.failed'), error: true });
  const at = (action: string) => '/listings/' + encodeURIComponent(id) + '/' + action;
  // what a change of status, of who is responsible or of the columns said: the page is read again whatever it was, so a conflict shows what is there now
  const answered = async (result: ListingAnswer) => {
    setSaid({ text: result.notice, error: result.outcome !== 'DONE' });
    await refresh();
  };
  const acknowledge = useMutation({ mutationFn: (rowId: string) => post<ListingAnswer>(at('findings/' + rowId + '/acknowledge'), {}, csrf), onSuccess: answered, onError: refusal });
  const status = useMutation({ mutationFn: (move: Move) => post<ListingAnswer>(at('status'), move, csrf), onSuccess: answered, onError: refusal });
  const owner = useMutation({
    mutationFn: (person: string) => post<ListingAnswer>(at('owner'), { owner: person, version: page?.rows[0]?.version ?? 0 }, csrf),
    onSuccess: answered, onError: refusal,
  });
  const remove = useMutation({
    mutationFn: () => post<ListingAnswer>(at('delete'), { version: page?.rows[0]?.version ?? 0 }, csrf),
    onSuccess: async result => {
      if (result.outcome === 'DONE') {
        navigate('/listings', { state: { notice: result.notice } });
        return;
      }
      await answered(result);
    },
    onError: refusal,
  });
  const columns = useMutation({ mutationFn: (keys: string[]) => post<ListingAnswer>(at('columns'), { columns: keys }, csrf), onSuccess: answered, onError: refusal });
  const stop = useMutation({
    mutationFn: (to: 'stop' | 'resume') => post<ListingAnswer>(at('stop'), { children: picked, to }, csrf),
    onSuccess: async result => {
      if (result.outcome === 'DONE') setPicked([]);
      await answered(result);
    },
    onError: refusal,
  });
  const operate = useMutation({
    mutationFn: (what: Omit<ListingOperationBody, 'edit'>) => post<ListingOperated>(at('operation'), { ...what, edit: body() }, csrf),
    onSuccess: result => setPreview(result),
    onError: refusal,
  });
  // the values of a preview go into the grid as typed text: nothing is written until a save, and a test or a save treat them as any other
  const putInGrid = () => {
    if (!preview || !page) return;
    for (const change of preview.changes) {
      const row = page.rows.find(line => line.id === change.row);
      const index = page.columns.findIndex(column => column.key === change.column);
      if (row && index >= 0) type(row, change.column, row.cells[index].value, change.after);
    }
    setSaid({ text: fill(t('app.listing.ops.applied'), preview.changes.length), error: false });
    setPreview(null);
  };
  const save = useMutation({
    mutationFn: (edit: ListingEditBody) => post<ListingSaved>('/listings/' + encodeURIComponent(id) + '/save', edit, csrf),
    onMutate: sending,
    onSuccess: async (result, edit) => {
      const refused = result.outcome === 'CONFLICT' || result.outcome === 'REJECTED';
      setSaid({ text: result.notice, error: refused });
      setConflict(result.outcome === 'CONFLICT' ? result.conflict : null);
      if (refused) {
        written({ rows: [] });
        return;
      }
      // the page is read again before the typed text goes, so a cell never shows the old text between the two
      await refresh();
      written(edit, client.getQueryData<ListingPage>(['listing', id]));
      setChecked({});
    },
    onError: () => {
      written({ rows: [] });
      refusal();
    },
  });
  const check = useMutation({
    mutationFn: (edit: ListingEditBody) => post<ListingChecked>('/listings/' + encodeURIComponent(id) + '/check', edit, csrf),
    onSuccess: result => {
      if (result.outcome === 'CHECKED') {
        setChecked(current => ({ ...current, ...Object.fromEntries(result.rows.map(row => [row.row.id, row])) }));
        const rows = result.rows.filter(row => !row.valid);
        setSaid(rows.length > 0 ? { text: rows.map(row => fill(t('app.listing.draft.invalid'), row.row.sku, row.error ?? '')).join(' '), error: true } : null);
        setOpen(current => [...new Set([...current, ...result.rows.map(row => row.row.id)])]);
      } else {
        setSaid({ text: result.notice, error: result.outcome !== 'NOTHING' });
      }
    },
    onError: refusal,
  });
  const market = useMutation({
    mutationFn: (value: { itemId: string; storeName: string; liveStatus: string }) =>
      post<ListingSaved>('/listings/' + encodeURIComponent(id) + '/marketplace', { version: page?.rows[0]?.version ?? 0, ...value }, csrf),
    onSuccess: async result => {
      setSaid({ text: result.notice, error: result.outcome !== 'SAVED' });
      if (result.outcome === 'SAVED') await refresh();
    },
    onError: refusal,
  });
  const saveNow = () => { if (dirty && !save.isPending) save.mutate(body()); };
  const saveKey = useRef(saveNow);
  saveKey.current = saveNow;
  // Ctrl/Cmd+S saves
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
        event.preventDefault();
        saveKey.current();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);
  // j and k open the listing after and before this one in the list the person came from; never while somebody types, never over unsaved text
  const walk = useRef<(key: string) => void>(() => undefined);
  walk.current = key => {
    const around = neighbours(page?.id ?? id);
    const to = key === 'j' ? around?.next : around?.previous;
    if (to && !dirty) navigate('/listings/' + to);
  };
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey || (event.key !== 'j' && event.key !== 'k')) return;
      const at = event.target;
      if (at instanceof HTMLElement && (at.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(at.tagName))) return;
      if (document.querySelector('dialog[open]')) return;
      walk.current(event.key);
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, []);

  // leaving a cell tests what was typed: the test writes nothing
  const testOnBlur = () => {
    if (dirty && page?.can.check && !check.isPending) check.mutate(body());
  };

  const goTo = (rowId: string, column: string | null, start: number | null = null, end: number | null = null) => {
    const element = document.getElementById(column === null ? foundId(rowId) : cellId(rowId, column));
    if (!element) return false;
    element.scrollIntoView?.({ block: 'center', inline: 'center' });
    element.focus({ preventScroll: true });
    // the text of a cell that is typed into is marked by selecting the place the finding points at, when the text is still the one that was checked
    if (start !== null && end !== null && (element instanceof HTMLInputElement || element instanceof HTMLTextAreaElement) && !(column && typed[rowId]?.[column])) {
      element.setSelectionRange(start, end);
    }
    setOutlined(element.id);
    return true;
  };
  useEffect(() => {
    // a place that is not drawn on a page as new as that is let go: it must not take the focus later, while the person types
    if (aim && (goTo(aim.row, aim.column, aim.start, aim.end) || view.dataUpdatedAt >= aim.at)) setAim(null);
  }, [aim, view.dataUpdatedAt]);

  /** The page with these columns in the grid: the ones the person did not choose are added to their choice, as with "Cột của lưới". */
  const withColumns = async (keys: string[]) => {
    const hidden = page?.choices.filter(choice => !choice.shown && keys.includes(choice.key)).map(choice => choice.key) ?? [];
    if (page && hidden.length > 0) {
      await post<ListingAnswer>(at('columns'), { columns: [...page.choices.filter(choice => choice.shown && !choice.fixed).map(choice => choice.key), ...hidden] }, csrf);
      await client.invalidateQueries({ queryKey: ['listing', id] });
    }
    return client.getQueryData<ListingPage>(['listing', id]) ?? page;
  };
  /** Goes to a place that may not be drawn yet: a column that is not in the grid comes into it, and what has no cell is read under the findings of its row. */
  const lead = (now: ListingPage | undefined, row: string, column: string | null, start: number | null = null, end: number | null = null) => {
    if (!now?.rows.some(line => line.id === row)) return;
    const cell = column === DESIGN || now.columns.some(one => one.key === column) ? column : null;
    setNarrowed(current => current?.rows.includes(row) ? current : null);
    if (cell === null) setOpen(current => current.includes(row) ? current : [...current, row]);
    setAim({ row, column: cell, start, end, at: client.getQueryState(['listing', id])?.dataUpdatedAt ?? 0 });
  };
  const beside: Beside = {
    only: narrowed?.id ?? '',
    narrow: setNarrowed,
    goTo: (row, column, start, end) => { void withColumns(column ? [column] : []).then(now => lead(now, row, column, start, end), refusal); },
    edit: body,
    put: changes => {
      // a person sees every cell they are about to save: when a column cannot come into the grid, nothing is put into it
      void withColumns(changes.map(change => change.column)).then(now => {
        const cells = changes.flatMap(change => {
          const row = now?.rows.find(line => line.id === change.row);
          const cell = row?.cells[now?.columns.findIndex(column => column.key === change.column) ?? -1];
          return row && cell ? [{ row, change, stored: cell.value }] : [];
        });
        if (cells.length === 0) {
          refusal();
          return;
        }
        cells.forEach(({ row, change, stored }) => type(row, change.column, stored, change.after, now));
        setSaid({ text: fill(t('app.listing.ops.applied'), cells.length), error: false });
        lead(now, cells[0].change.row, cells[0].change.column);
      }, refusal);
    },
    label: column => page?.columns.find(one => one.key === column)?.label ?? page?.choices.find(one => one.key === column)?.label ?? column,
    checked: () => {
      if (dirty) return;
      void client.invalidateQueries({ queryKey: ['listing', id] });
      void client.invalidateQueries({ queryKey: ['listing', 'findings', id] });
    },
  };

  const back = <Link to="/listings">{t('app.listing.back')}</Link>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.listings.title')}</h1><section className="state"><p>{t('app.listing.missing')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.listing.back')}</Link></section></div>;
  }
  if (view.error && !page) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  if (!page) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  const header = page.header;
  const rows = narrowed ? page.rows.filter(row => narrowed.rows.includes(row.id)) : page.rows;
  const toggle = (rowId: string) => setOpen(current => current.includes(rowId) ? current.filter(item => item !== rowId) : [...current, rowId]);
  const counts = page.head;
  const only = page.rows[0];
  const canEdit = page.can.edit;
  const shownRow = (row: ListingPageRow) => checked[row.id]?.row ?? row;
  const design: ListingPageColumn = { key: DESIGN, label: t('app.listing.design.label'), target: 'design_text', multiline: true, extra: false,
    required: false, requiredTip: '', options: [], mode: 'chars', limit: DESIGN_MAX };
  // the printed text is shown right after the title, or first when the template has no title column
  const designAt = page.columns.findIndex(column => column.key === page.titleColumn) + 1;
  const label = (row: ListingPageRow, column: ListingPageColumn) => column.label + ' (' + row.sku + ')';
  const editor = canEdit ? (row: ListingPageRow, column: ListingPageColumn, stored: string) => {
    const value = typed[row.id]?.[column.key] ?? stored;
    return <CellEditor id={cellId(row.id, column.key)} value={value} column={column} label={label(row, column)} t={t}
      long={column.multiline || value.includes('\n')} onChange={text => type(row, column.key, stored, text)} onBlur={testOnBlur}
      onExpand={() => setWide({ row: row.id, column: column.key })} />;
  } : null;
  const designEditor = editor ? (row: ListingPageRow) => <>
    {editor(row, design, row.designText)}
    <p className="files-note">{t('app.listing.design.help')}</p>
  </> : null;
  const designField = only && <div key={DESIGN}>
    <dt>{design.label}</dt>
    <dd id={cellId(only.id, DESIGN) + (canEdit && only.editable ? '-cell' : '')} tabIndex={-1} data-outlined={outlined === cellId(only.id, DESIGN) || undefined}>
      {only.editable && designEditor ? designEditor(only)
        : spans[only.id]?.[DESIGN] ? <Marked value={only.designText} spans={spans[only.id][DESIGN]} /> : only.designText || <span className="files-note">—</span>}
    </dd>
  </div>;
  const wideRow = wide ? page.rows.find(row => row.id === wide.row) : undefined;
  const wideColumn = wide ? page.columns.find(column => column.key === wide.column) : undefined;
  const wideStored = wideRow && wideColumn ? wideRow.cells[page.columns.indexOf(wideColumn)].value : '';

  return <div className="files listing editor" aria-busy={view.isFetching}>
    <EditorHead t={t} id={page.id} page={page} tab="content"
      actions={canEdit ? <div className="page-actions" role="group" aria-label={t('app.listing.edit.bar')}>
        <span className={dirty ? 'text-warning' : 'text-success'}>{dirty ? fill(t('app.listing.edit.dirty'), dirtyRows.length) : fill(t('app.listing.saved'), header.updatedLabel)}</span>
        {dirty && page.can.check && <button type="button" className={button} disabled={check.isPending} onClick={() => check.mutate(body())}>
          {check.isPending ? t('app.listing.edit.checking') : t('app.listing.edit.check')}</button>}
        {dirty && <button type="button" className="btn btn-quiet" disabled={save.isPending} onClick={() => { discard(); setChecked({}); setConflict(null); setSaid(null); }}>
          {t('app.listing.edit.discard')}</button>}
        <button type="button" className="primary" data-primary="true" disabled={!dirty || save.isPending} onClick={saveNow}>
          {save.isPending ? t('app.listing.edit.saving') : t('app.listing.edit.save')}</button>
      </div> : <span className="files-note">{fill(t('app.listing.updated'), header.updatedLabel)}</span>}
      more={<>
        {page.can.add && <Link className="btn btn-small btn-quiet" to={'/listings/' + page.id + '/add-children'}>{t('app.listing.children.open')}</Link>}
        {page.can.customize && <Link className="btn btn-small btn-quiet" to={'/listings/' + page.id + '/customize'}>{t('app.listing.customize.open')}</Link>}
        {page.can.export && <a className="btn btn-small btn-quiet" href={page.links.export + '?member=' + page.id}>{t('app.listing.export')}</a>}
        <Link className="btn btn-small btn-quiet" to={'/listings/clone?ids=' + page.id + (page.kind === 'SET' ? '&family=1' : '')}>{t('app.listing.clone.open')}</Link>
      </>} />
    {page.gate.active && page.gate.lines.length > 0 && <div className="editor-band">
      <p>{fill(t('app.listing.gate'), page.gate.lines.length)}</p>
      <ul>{page.gate.lines.map(line => <li key={line.id}>{line.sku}: {line.reasons.join(', ')}{line.opened && <> · {t('app.listing.gate.opened')}</>}</li>)}</ul>
    </div>}

    <div className="editor-cols">
    <CausesPanel t={t} csrf={csrf} id={page.id} beside={beside} />
    <div className="editor-main">
    {!canEdit && <p className="files-note">{t('app.listing.edit.readonly')}</p>}
    {page.head.pending > 0 && <p className="files-note">{fill(t('app.listing.pending'), page.head.pending)} <Link to={page.links.changes.replace(/^\/app/, '')}>{t('app.listing.pending.open')}</Link></p>}
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}
    {conflict && <Conflict rows={conflict} t={t}
      onTake={() => { discard(); setChecked({}); setConflict(null); setSaid(null); void refresh(); }}
      onKeep={() => { setConflict(null); setSaid(null); void refresh().then(() => {
        const now = client.getQueryData<ListingPage>(['listing', page.id]);
        if (now) keepOver(now, conflict);
      }); }} />}

    {header.divergent && <p className="files-warn">{t('app.listing.divergent')}</p>}

    {single && only ? <section className="files-card" aria-label={t('app.listing.fields')}>
      <h2>{t('app.listing.fields')}</h2>
      <dl className="listing-fields">{(() => { const fields = page.columns.map((column, index) => {
        const cell = shownRow(only).cells[index] ?? only.cells[index];
        const stored = only.cells[index];
        const id = cellId(only.id, column.key);
        const marked = spans[only.id]?.[column.key] ?? [];
        const editing = canEdit && stored.editable;
        return <div key={column.key}>
          <dt>{column.label}{column.required && <> <span className="listing-chip" title={column.requiredTip ?? undefined}>{t('app.listing.required')}</span></>}</dt>
          <dd id={editing ? id + '-cell' : id} tabIndex={-1} data-mark={cell.mark ?? undefined} title={cell.markLabel ?? undefined} data-outlined={outlined === id || undefined}>
            {editing && editor ? editor(only, column, stored.value)
              : marked.length > 0 ? <Marked value={stored.value} spans={marked} /> : stored.value || <span className="files-note">—</span>}
          </dd>
        </div>;
      }); fields.splice(designAt, 0, designField); return fields; })()}</dl>
    </section> : <div className="files-card listing-grid">
      <div>
        <h2>{t('app.listing.variants.title')} <span className="tab-count">{counts.children}</span></h2>
        <p className="files-note">{fill(t('app.listing.head'), counts.children, counts.ok, counts.watch, counts.fix, counts.unchecked)}</p>
        {narrowed && <p>{fill(t('app.causes.rows.some'), rows.length, page.rows.length, narrowed.title)} <button type="button" className="listing-link"
          onClick={() => setNarrowed(null)}>{t('app.causes.rows.all')}</button></p>}
      </div>
      <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.listing.grid')}>
        <table>
          <thead><tr><th scope="col">{t('app.listing.col.row')}</th>
            {[...page.columns.slice(0, designAt), design, ...page.columns.slice(designAt)].map(column => <th scope="col" key={column.key} className={column.multiline ? 'listing-long' : undefined}>
              {column.label}{column.required && <> <span className="listing-chip" title={column.requiredTip ?? undefined}>{t('app.listing.required')}</span></>}
            </th>)}</tr></thead>
          <tbody>{rows.map(row => {
            const current = shownRow(row);
            return <tr key={row.id} id={'row-' + row.id} data-focus={focus === row.id || undefined} data-draft={checked[row.id] ? 'true' : undefined}>
              <th scope="row">
                {page.can.stop && !row.parent && <input type="checkbox" checked={picked.includes(row.id)} aria-label={fill(t('app.listing.stop.row'), row.sku)}
                  onChange={() => setPicked(current => current.includes(row.id) ? current.filter(item => item !== row.id) : [...current, row.id])} />}
                <span className="listing-sku">{row.sku}</span>{row.parent && <> <span className="listing-chip">{t('app.listing.row.parent')}</span></>}
                {row.added && <> <span className="listing-chip">{t('app.listing.row.added')}</span></>}
                {row.stopped && <> <span className="listing-chip">{t('app.listing.row.stopped')}</span></>}
                <span className="listing-row-chips"><span className="listing-chip">{row.status.label}</span> <Risk risk={current.risk} /></span>
                {row.stale && !checked[row.id] && <span className="files-note">{t('app.listing.row.stale')}</span>}
                {row.needsExport && <span className="files-note">{t('app.listing.row.reexport')}</span>}
                {row.otherTemplate && <span className="files-note">{t('app.listing.row.othertemplate')}</span>}
                {typed[row.id] && <span className="files-note">{t('app.listing.row.unsaved')}</span>}
                <button type="button" className="listing-link" aria-expanded={open.includes(row.id)} onClick={() => toggle(row.id)}>
                  {open.includes(row.id) ? t('app.listing.findings.hide') : t('app.listing.findings.show')}</button>
              </th>
              {(() => { const cells = page.columns.map((column, index) => <Cell key={column.key} row={row} shown={current} column={column} index={index}
                spans={spans[row.id]?.[column.key] ?? []} edit={editor} />);
                cells.splice(designAt, 0, <DesignCell key={DESIGN} row={row} spans={spans[row.id]?.[DESIGN] ?? []} edit={designEditor} />);
                return cells; })()}
            </tr>;
          })}</tbody>
        </table>
      </div>
    </div>}

    {(page.can.status || (page.can.owner && page.owners.length > 0)) && <div className="listing-tools">
      {page.can.status && <Status page={page} busy={status.isPending} dirty={dirty} t={t} onMove={move => status.mutate(move)} />}
      {page.can.owner && page.owners.length > 0 && <Owner key={page.header.ownerId ?? ''} page={page} busy={owner.isPending} t={t} onSave={person => owner.mutate(person)} />}
    </div>}
    {single && page.can.delete && <Delete busy={remove.isPending} dirty={dirty} t={t} onDelete={() => remove.mutate()} />}
    {!single && page.choices.length > 0 && <Columns key={page.choices.map(choice => choice.shown ? choice.key : '').join('|')} page={page} busy={columns.isPending} t={t}
      onSave={keys => columns.mutate(keys)} />}
    {!single && page.can.stop && <Stop count={picked.length} busy={stop.isPending} dirty={dirty} t={t} onStop={to => stop.mutate(to)} />}
    {!single && canEdit && page.rows.length > 1 && <Operations page={page} busy={operate.isPending} preview={preview} t={t}
      onPreview={what => operate.mutate(what)} onApply={putInGrid} onCancel={() => setPreview(null)} />}

    {wide && wideRow && wideColumn && editor && <aside className="listing-wide" aria-label={fill(t('app.listing.edit.expanded'), wideColumn.label, wideRow.sku)}
      onKeyDown={event => { if (event.key === 'Escape') setWide(null); }}>
      <h2>{fill(t('app.listing.edit.expanded'), wideColumn.label, wideRow.sku)}</h2>
      <textarea autoFocus aria-label={label(wideRow, wideColumn)} className="listing-wide-text" rows={14}
        value={typed[wide.row]?.[wide.column] ?? wideStored} onChange={event => type(wideRow, wide.column, wideStored, event.target.value)} onBlur={testOnBlur} />
      <button type="button" className={button} onClick={() => setWide(null)}>{t('app.listing.edit.close')}</button>
    </aside>}

    {single && page.marketplace && only && <Market key={only.version} market={page.marketplace} editable={canEdit} busy={market.isPending} t={t}
      onSave={value => market.mutate(value)} />}

    <Tracking id={id} t={t} />

    </div>
    <aside className="editor-side" aria-label={t('app.listing.check.title')}>
    {shown.map((rowId, index) => {
      const row = page.rows.find(line => line.id === rowId);
      const result = results[index];
      const entry = findingsOf[index];
      if (!row) return null;
      return <section key={rowId} id={foundId(rowId)} tabIndex={-1} className="files-card" aria-label={fill(t('app.listing.findings.title'), row.sku)} aria-busy={result.isFetching}
        data-outlined={outlined === foundId(rowId) || undefined}>
        <h2>{fill(t('app.listing.findings.title'), row.sku)}</h2>
        {!entry.draft && result.isLoading && <Skeleton label={t('app.web.loading')} />}
        {!entry.draft && result.error && <p className="files-error" role="alert">{t('app.web.failed')}</p>}
        {entry.data && <Findings pictures={'/listings/' + page.id + '/images' + (single ? '' : '?row=' + rowId)} findings={entry.data} columns={[...page.columns, design]} draft={entry.draft} t={t}
          goTo={(column, start, end) => lead(page, rowId, column, start, end)}
          filing={known => <UsptoStatus t={t} csrf={csrf} filing={known} path={findingsPath(rowId) + '/uspto-check'}
            changed={() => { void client.invalidateQueries({ queryKey: ['listing', 'findings', id] }); }} />} />}
        {!entry.draft && entry.data?.newRisk && <p className="files-warn">{t('app.listing.findings.new')} {row.editable && <button type="button" className={button} disabled={acknowledge.isPending}
          onClick={() => acknowledge.mutate(rowId)}>{t('app.listing.ack')}</button>}</p>}
        {page.can.copilot && <Suspense fallback={null}><Copilot key={rowId + ':' + row.version} id={page.id} rowId={rowId} sku={row.sku} version={row.version} csrf={csrf}
          t={t} dirty={dirty} /></Suspense>}
      </section>;
    })}
    <Suspense fallback={null}><DesignPanel key={page.id} id={page.id} csrf={csrf} t={t} stamp={view.dataUpdatedAt}
      onChanged={() => { void refresh(); }} /></Suspense>
    <ReviewPanelView id={page.id} csrf={csrf} t={t} dirty={dirty} onChanged={() => { void refresh(); }} />
      {canEdit && <p className="files-note editor-keys">{t('app.listing.edit.keys')}</p>}
    </aside>
    </div>
  </div>;
}
