import { useQueries, useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { ListingFinding, ListingFindings, ListingPage, ListingPageColumn, ListingPageRow, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill } from '../shared';
import type { Envelope } from '../shared';
import '../files.css';
import './listing.css';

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

function Cell({ row, column, index, spans }: { row: ListingPageRow; column: ListingPageColumn; index: number; spans: Span[] }) {
  const cell = row.cells[index];
  return <td id={cellId(row.id, column.key)} tabIndex={-1} data-mark={cell.mark ?? undefined} title={cell.markLabel ?? undefined}
    className={column.multiline ? 'listing-long' : undefined}>
    {spans.length > 0 ? <Marked value={cell.value} spans={spans} /> : cell.value}
  </td>;
}

function Findings({ findings, columns, goTo, t }: { findings: ListingFindings; columns: ListingPageColumn[]; goTo: (column: string) => void; t: Translate }) {
  const label = (key: string | null | undefined) => columns.find(column => column.key === key)?.label;
  return <div className="listing-findings">
    <p className="files-note">
      <Risk risk={findings.risk} /> {findings.checkedAt && fill(t('app.listing.findings.checked'), findings.checkedAt)}
      {findings.checkedAt && !findings.trademarkRan && <> · {t('app.listing.findings.trademark.notrun')}</>}
    </p>
    {findings.stale && <p className="files-warn">{t('app.listing.findings.stale')}</p>}
    {!findings.stale && !findings.checkedAt && <p className="files-warn">{t('app.listing.findings.never')}</p>}
    {findings.checkedAt && findings.total === 0 && <p className="files-note">{t('app.listing.findings.none')}</p>}
    {findings.groups.map(group => <section key={group.field || 'general'} aria-label={group.label}>
      <h3>{group.label}{group.template && <> · {t('app.listing.findings.template')}</>}</h3>
      <ul>{group.findings.map((finding: ListingFinding, index) => <li key={index} data-severity={finding.severity}>
        <span className="listing-chip" data-severity={finding.severity}>{finding.level}</span> {finding.message}
        {finding.mark && <> <q>{finding.mark}</q></>}
        {finding.suggestion && <span className="listing-suggestion">{fill(t('app.listing.findings.suggestion'), finding.suggestion)}</span>}
        <span className="files-note"> {finding.source}</span>
        {group.column && <> <button type="button" className="listing-link" onClick={() => goTo(group.column ?? '')}>
          {fill(t('app.listing.findings.goto'), label(group.column) ?? group.column)}</button></>}
      </li>)}</ul>
    </section>)}
  </div>;
}

export default function ListingScreen({ t }: { t: Translate }) {
  const { id = '' } = useParams();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const view = useQuery({
    queryKey: ['listing', id],
    queryFn: ({ signal }) => get<ListingPage>('/listings/' + encodeURIComponent(id), signal),
    // what a person reads is what the page was when they opened it: a check that ends meanwhile does not move the text under them
    refetchOnWindowFocus: false,
    retry: false,
  });
  const page = view.data;
  const [rule, setRule] = useState('');
  const [open, setOpen] = useState<string[]>([]);
  const [outlined, setOutlined] = useState('');

  // any listing of a set names its page: the address becomes the one of the set, with that row in view
  useEffect(() => {
    if (page && page.id !== id) navigate({ pathname: '/listings/' + page.id, search: page.focus ? '?row=' + page.focus : '' }, { replace: true });
  }, [page, id, navigate]);
  const focus = params.get('row') ?? page?.focus ?? '';
  useEffect(() => {
    if (page && focus) document.getElementById('row-' + focus)?.scrollIntoView?.({ block: 'center' });
  }, [page, focus]);

  const single = page?.kind === 'SINGLE';
  // the findings of a listing that stands alone are the page: they are read at once; those of a row of a set when the row is opened
  const shown = useMemo(() => single && page ? page.rows.map(row => row.id) : open, [single, page, open]);
  const results = useQueries({
    queries: shown.map(rowId => ({
      queryKey: ['listing', 'findings', id, rowId],
      queryFn: ({ signal }: { signal: AbortSignal }) => get<ListingFindings>('/listings/' + encodeURIComponent(id) + '/findings/' + rowId, signal),
      refetchOnWindowFocus: false,
      retry: false,
    })),
  });
  const spans = useMemo<Spans>(() => {
    const found: Spans = {};
    results.forEach((result, index) => {
      for (const group of result.data?.groups ?? []) {
        for (const finding of group.findings) {
          if (group.column && finding.start != null && finding.end != null) {
            ((found[shown[index]] ??= {})[group.column] ??= []).push({ start: finding.start, end: finding.end, severity: finding.severity });
          }
        }
      }
    });
    return found;
  }, [results, shown]);

  const goTo = (rowId: string, column: string) => {
    const element = document.getElementById(cellId(rowId, column));
    if (!element) return;
    element.scrollIntoView?.({ block: 'center', inline: 'center' });
    element.focus({ preventScroll: true });
    setOutlined(element.id);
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
  const rows = rule ? page.rows.filter(row => row.rules.includes(rule)) : page.rows;
  const toggle = (rowId: string) => setOpen(current => current.includes(rowId) ? current.filter(item => item !== rowId) : [...current, rowId]);
  const counts = page.head;
  const only = page.rows[0];

  return <div className="files listing" aria-busy={view.isFetching}>
    {back}
    <header className="listing-head">
      <h1>{page.sku}</h1>
      <p>{page.title}</p>
      <p className="files-note">{[header.account, header.marketplace, header.project, header.brand].filter(Boolean).join(' · ')}</p>
      <p className="files-note">
        <span className="listing-chip">{header.status.label}</span> <Risk risk={page.risk} />
        {' · '}{header.owner ? fill(t('app.listing.owner'), header.owner) : t('app.listing.owner.none')}
        {' · '}{fill(t('app.listing.updated'), header.updatedLabel)}{header.lastChange && <> · {header.lastChange}</>}
      </p>
      <div className="files-actions">
        {page.can.export && <a className={button} href={page.links.export + '?member=' + page.id}>{t('app.listing.export')}</a>}
        <a className={button} href={page.links.classic}>{t('app.listing.edit.classic')}</a>
      </div>
    </header>

    {page.gate.active && page.gate.lines.length > 0 && <div className="files-warn">
      <p>{fill(t('app.listing.gate'), page.gate.lines.length)}</p>
      <ul>{page.gate.lines.map(line => <li key={line.id}>{line.sku}: {line.reasons.join(', ')}{line.opened && <> · {t('app.listing.gate.opened')}</>}</li>)}</ul>
    </div>}
    {header.divergent && <p className="files-warn">{t('app.listing.divergent')}</p>}
    {!single && <p className="files-note">{fill(t('app.listing.head'), counts.children, counts.ok, counts.watch, counts.fix, counts.unchecked)}</p>}

    {page.rules.length > 0 && <section className="files-card" aria-label={t('app.listing.rules')}>
      <h2>{t('app.listing.rules')}</h2>
      <ul className="listing-rules">{page.rules.map(line => <li key={line.id}>
        <button type="button" className="listing-rule" aria-pressed={rule === line.id} data-severity={line.severity}
          onClick={() => setRule(rule === line.id ? '' : line.id)}>
          <span className="listing-chip" data-severity={line.severity}>{line.levelLabel}</span> {line.message}
          {!single && <span className="files-note"> {fill(t('app.listing.rules.rows'), line.rows)}</span>}
        </button>
      </li>)}</ul>
      {rule && <button type="button" className={button} onClick={() => setRule('')}>{t('app.listing.rules.all')}</button>}
    </section>}

    {single && only ? <section className="files-card" aria-label={t('app.listing.fields')}>
      <h2>{t('app.listing.fields')}</h2>
      <dl className="listing-fields">{page.columns.map((column, index) => {
        const cell = only.cells[index];
        const id = cellId(only.id, column.key);
        const marked = spans[only.id]?.[column.key] ?? [];
        return <div key={column.key}>
          <dt>{column.label}{column.required && <> <span className="listing-chip" title={column.requiredTip ?? undefined}>{t('app.listing.required')}</span></>}</dt>
          <dd id={id} tabIndex={-1} data-mark={cell.mark ?? undefined} title={cell.markLabel ?? undefined} data-outlined={outlined === id || undefined}>
            {marked.length > 0 ? <Marked value={cell.value} spans={marked} /> : cell.value || <span className="files-note">—</span>}
          </dd>
        </div>;
      })}</dl>
    </section> : <div className="files-card listing-grid">
      <div className="files-scroll" tabIndex={0} role="region" aria-label={t('app.listing.grid')}>
        <table>
          <thead><tr><th scope="col">{t('app.listing.col.row')}</th>
            {page.columns.map(column => <th scope="col" key={column.key} className={column.multiline ? 'listing-long' : undefined}>
              {column.label}{column.required && <> <span className="listing-chip" title={column.requiredTip ?? undefined}>{t('app.listing.required')}</span></>}
            </th>)}</tr></thead>
          <tbody>{rows.map(row => <tr key={row.id} id={'row-' + row.id} data-focus={focus === row.id || undefined}>
            <th scope="row">
              <span className="listing-sku">{row.sku}</span>{row.parent && <> <span className="listing-chip">{t('app.listing.row.parent')}</span></>}
              <span className="listing-row-chips"><span className="listing-chip">{row.status.label}</span> <Risk risk={row.risk} /></span>
              {row.stale && <span className="files-note">{t('app.listing.row.stale')}</span>}
              {row.needsExport && <span className="files-note">{t('app.listing.row.reexport')}</span>}
              {row.otherTemplate && <span className="files-note">{t('app.listing.row.othertemplate')}</span>}
              <button type="button" className="listing-link" aria-expanded={open.includes(row.id)} onClick={() => toggle(row.id)}>
                {open.includes(row.id) ? t('app.listing.findings.hide') : t('app.listing.findings.show')}</button>
            </th>
            {page.columns.map((column, index) => <Cell key={column.key} row={row} column={column} index={index} spans={spans[row.id]?.[column.key] ?? []} />)}
          </tr>)}</tbody>
        </table>
      </div>
      {rows.length === 0 && <p className="files-note">{t('app.listing.grid.empty')}</p>}
    </div>}

    {shown.map((rowId, index) => {
      const row = page.rows.find(line => line.id === rowId);
      const result = results[index];
      if (!row) return null;
      return <section key={rowId} className="files-card" aria-label={fill(t('app.listing.findings.title'), row.sku)} aria-busy={result.isFetching}>
        <h2>{fill(t('app.listing.findings.title'), row.sku)}</h2>
        {result.isLoading && <Skeleton label={t('app.web.loading')} />}
        {result.error && <p className="files-error" role="alert">{t('app.web.failed')}</p>}
        {result.data && <Findings findings={result.data} columns={page.columns} goTo={column => goTo(rowId, column)} t={t} />}
      </section>;
    })}
  </div>;
}
