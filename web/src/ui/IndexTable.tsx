import { useRef, type ReactNode } from 'react';
import { ActionButton, type Action } from './action';
import { Tabs } from './Tabs';
import { Skeleton } from './Skeleton';

export type IndexRow = {
  id: string; title: string; subtitle: string; image?: string; attention?: ReactNode; action: Action;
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
  /** A line under the filters, such as how the rows are ordered. */
  note?: ReactNode;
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
  return <section aria-label={props.label} className="grid min-w-0 grid-cols-1 gap-3">
    <Tabs label={props.label} selected={props.status} onSelect={props.onStatus}
      items={props.statuses.map(status => ({ ...status, content: <>
        {props.filters}
        {props.selected.size > 0 && <div data-actionbar tabIndex={-1} className="my-2 flex flex-wrap items-center gap-2 rounded-md bg-brand-subtle p-2">
          <span role="status">{text.selected(props.selected.size)}</span>
          {props.bulkActions.slice(0, 3).map(action => <ActionButton key={action.label} action={action} />)}
        </div>}
        {props.loading ? <div className="my-3"><Skeleton label={text.loading} /></div>
          : rows.length === 0 ? props.empty : <>
            <p className="my-2 flex flex-wrap gap-x-4 text-ink-muted"><span className="font-mono">{text.keys ?? 'J ↓ · K ↑ · Enter ↵ · X ✓'}</span>{props.note}</p>
            <div className="max-w-full overflow-x-auto rounded-lg border border-border">
              {/* the roles are written out: a narrow screen draws each row as a card, which would otherwise take the table's meaning away */}
              <table role="table" className="index-table w-full text-left" aria-label={props.label}>
                <thead role="rowgroup"><tr role="row">
                  <th role="columnheader" scope="col" className="p-3" data-label={props.onToggleAll ? text.selectAll ?? text.select : undefined}>{props.onToggleAll
                    ? <Check label={text.selectAll ?? text.select} checked={props.allSelected} onChange={props.onToggleAll} /> : text.select}</th>
                  <th role="columnheader" scope="col">{props.label}</th>
                  {props.columns?.map(column => <th role="columnheader" scope="col" key={column.id}>{column.label}</th>)}
                  <th role="columnheader" scope="col">{text.attention}</th><th role="columnheader" scope="col">{text.actions}</th>
                </tr></thead>
                <tbody role="rowgroup">{rows.map((row, index) => <tr role="row" key={row.id} className="border-t border-border" onKeyDown={event => {
                  if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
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
                  <td role="cell" className="p-3"><Check label={`${text.select} ${row.title}`} checked={props.selected.has(row.id)} onChange={() => props.onToggle(row.id)} /></td>
                  <th role="rowheader" scope="row" className="py-3 pr-3"><span className="flex items-center gap-2">
                    {row.image ? <img src={row.image} alt="" className="size-10 rounded object-cover" />
                      : props.thumbs && <span aria-hidden="true" className="index-thumb size-10 shrink-0 rounded bg-surface-0" />}
                    <span>{row.title}<span className="block font-normal text-ink-muted">{row.subtitle}</span></span>
                  </span></th>
                  {props.columns?.map(column => <td role="cell" data-label={column.label} className="pr-3" key={column.id}>{row.cells?.[column.id]}</td>)}
                  <td role="cell" className="pr-3">{typeof row.attention === 'string'
                    ? row.attention && <span className="rounded-full bg-warning-subtle px-2 py-1 text-warning">△ {row.attention}</span> : row.attention}</td>
                  <td role="cell" className="pr-3"><button type="button" ref={node => {
                    if (node) rowButtons.current.set(row.id, node);
                    else rowButtons.current.delete(row.id);
                  }} onClick={row.action.run} aria-keyshortcuts="J K Enter X" aria-label={`${row.action.label} ${row.title}`} className="rounded border border-border p-2">{row.action.label}</button></td>
                </tr>)}</tbody>
              </table>
            </div>
          </>}
        {page.count > 1 && <div className="mt-3 flex flex-wrap items-center gap-2">
          {page.index > 0 && <ActionButton action={{ label: text.previous, run: () => page.onChange(page.index - 1) }} />}
          <span>{page.index + 1} / {page.count}</span>
          {page.index + 1 < page.count && <ActionButton action={{ label: text.next, run: () => page.onChange(page.index + 1) }} />}
        </div>}
      </> }))} />
  </section>;
}
