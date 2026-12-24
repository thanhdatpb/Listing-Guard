import { useRef, type ReactNode } from 'react';
import { ActionButton, type Action } from './action';
import { Tabs } from './Tabs';
import { Skeleton } from './Skeleton';

export type IndexRow = {
  id: string; title: string; subtitle: string;
  /** Drawn in place of the title, and under the subtitle. */
  heading?: ReactNode; extra?: ReactNode;
  image?: string; attention?: ReactNode; action: Action;
  /** The cells of the extra columns, by column id. */
  cells?: Readonly<Record<string, ReactNode>>;
};

type IndexTableProps = {
  label: string;
  statuses: readonly { id: string; label: string; count: number }[];
  status: string;
  onStatus: (id: string) => void;
  filters: ReactNode;
  rows: readonly IndexRow[];
  selected: ReadonlySet<string>;
  onToggle: (id: string) => void;
  bulkActions: readonly Action[];
  /** Columns between the listing and what needs attention. */
  columns?: readonly { id: string; label: string }[];
  /** Draw a place for the small image of each row, whether the row has one or not. */
  thumbs?: boolean;
  allSelected?: boolean;
  onToggleAll?: () => void;
  /** The column the "needs attention" cell follows; without it, after every column. */
  attentionAfter?: string;
  /** A line under the table, at the left of the keyboard hint. */
  footer?: ReactNode;
  /** What stands at the right end of the row of tabs, such as another way to see the same rows. */
  end?: ReactNode;
  page: { index: number; count: number; onChange: (index: number) => void };
  loading?: boolean;
  empty: ReactNode;
  text: {
    select: string; selected: (count: number) => string; attention: string; actions: string; previous: string; next: string; loading: string;
    selectAll?: string; keys?: string;
  };
};

// Native controls: the first screen (shell + Listing) stays under 120 KB gzip (ADR-083).
function Check({ label, checked, onChange }: { label: string; checked?: boolean; onChange: () => void }) {
  return <input type="checkbox" aria-label={label} checked={checked ?? false} onChange={onChange}
    className="size-6 cursor-pointer accent-brand focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand" />;
}

export function IndexTable(props: IndexTableProps) {
  const rowButtons = useRef(new Map<string, HTMLButtonElement>());
  const { rows, page, text } = props;
  const columns = props.columns ?? [];
  const at = props.attentionAfter ? columns.findIndex(column => column.id === props.attentionAfter) + 1 : columns.length;
  const attention = (row: IndexRow) => typeof row.attention === 'string'
    ? row.attention && <span className="pill pill-warning">△ {row.attention}</span> : row.attention;
  return <section aria-label={props.label} className="panel table-panel">
    <Tabs label={props.label} selected={props.status} onSelect={props.onStatus} end={props.end}
      items={props.statuses.map(status => ({ ...status, content: <>
        {props.filters}
        {props.selected.size > 0 && <div data-actionbar tabIndex={-1} className="table-bulk flex flex-wrap items-center gap-2 bg-brand-subtle">
          <span role="status">{text.selected(props.selected.size)}</span>
          {props.bulkActions.map(action => <ActionButton key={action.label} action={action} />)}
        </div>}
        {props.loading ? <div className="my-3"><Skeleton label={text.loading} /></div>
          : rows.length === 0 ? props.empty : <>
            <div className="relative max-w-full overflow-x-auto">
              {/* the roles are written out: a narrow screen draws each row as a card, which would otherwise take the table's meaning away */}
              <table role="table" className="index-table w-full text-left" aria-label={props.label}>
                <thead role="rowgroup"><tr role="row">
                  <th role="columnheader" scope="col" data-label={props.onToggleAll ? text.selectAll ?? text.select : undefined}>{props.onToggleAll
                    ? <Check label={text.selectAll ?? text.select} checked={props.allSelected} onChange={props.onToggleAll} /> : text.select}</th>
                  <th role="columnheader" scope="col">{props.label}</th>
                  {columns.slice(0, at).map(column => <th role="columnheader" scope="col" key={column.id}>{column.label}</th>)}
                  <th role="columnheader" scope="col">{text.attention}</th>
                  {columns.slice(at).map(column => <th role="columnheader" scope="col" key={column.id}>{column.label}</th>)}
                  <th role="columnheader" scope="col">{text.actions}</th>
                </tr></thead>
                <tbody role="rowgroup">{rows.map((row, index) => <tr role="row" key={row.id} className="border-t border-border" onKeyDown={event => {
                  if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
                  // a letter typed in a field of the row is text, not a shortcut
                  if (event.target instanceof HTMLInputElement && event.target.type !== 'checkbox') return;
                  const key = event.key.toLowerCase();
                  if (key === 'x') {
                    event.preventDefault();
                    props.onToggle(row.id);
                  } else if (key === 'j' || key === 'k') {
                    event.preventDefault();
                    const next = rows[index + (key === 'j' ? 1 : -1)];
                    if (next) rowButtons.current.get(next.id)?.focus();
                  } else if (key === 'enter' && event.target !== rowButtons.current.get(row.id)) {
                    event.preventDefault();
                    row.action.run();
                  }
                }}>
                  <td role="cell"><Check label={`${text.select} ${row.title}`} checked={props.selected.has(row.id)} onChange={() => props.onToggle(row.id)} /></td>
                  <th role="rowheader" scope="row"><span className="flex items-center gap-4">
                    {row.image ? <img src={row.image} alt="" className="h-12 w-10 rounded object-cover" />
                      : props.thumbs && <span aria-hidden="true" className="index-thumb h-12 w-10 shrink-0 rounded bg-border" />}
                    <span className="min-w-0">{row.heading ?? row.title}<span className="block font-normal text-ink-muted">{row.subtitle}</span>{row.extra}</span>
                  </span></th>
                  {columns.slice(0, at).map(column => <td role="cell" data-label={column.label} key={column.id}>{row.cells?.[column.id]}</td>)}
                  <td role="cell">{attention(row)}</td>
                  {columns.slice(at).map(column => <td role="cell" data-label={column.label} key={column.id}>{row.cells?.[column.id]}</td>)}
                  <td role="cell" className="table-action"><button type="button" ref={node => {
                    if (node) rowButtons.current.set(row.id, node);
                    else rowButtons.current.delete(row.id);
                  }} onClick={row.action.run} aria-keyshortcuts="J K Enter X" aria-label={`${row.action.label} ${row.title}`} className="btn btn-small">{row.action.label}</button></td>
                </tr>)}</tbody>
              </table>
            </div>
          </>}
        {rows.length > 0 && <div className="table-foot">
          <div className="flex flex-wrap items-center gap-3">{props.footer}</div>
          <p className="m-0 font-mono">{text.keys ?? 'J ↓ · K ↑ · Enter ↵ · X ✓'}</p>
        </div>}
        {page.count > 1 && <div className="table-foot table-pages">
          {page.index > 0 && <ActionButton action={{ label: text.previous, run: () => page.onChange(page.index - 1) }} />}
          <span>{page.index + 1} / {page.count}</span>
          {page.index + 1 < page.count && <ActionButton action={{ label: text.next, run: () => page.onChange(page.index + 1) }} />}
        </div>}
      </> }))} />
  </section>;
}
