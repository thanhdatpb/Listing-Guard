import { useRef, type ReactNode } from 'react';
import { Button, Checkbox } from 'react-aria-components';
import { ActionButton, type Action } from './action';
import { Tabs } from './Tabs';
import { Skeleton } from './Skeleton';

export type IndexRow = { id: string; title: string; subtitle: string; image?: string; attention?: string; action: Action };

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
  page: { index: number; count: number; onChange: (index: number) => void };
  loading?: boolean;
  empty: ReactNode;
  text: { select: string; selected: (count: number) => string; attention: string; actions: string; previous: string; next: string; loading: string };
};

export function IndexTable(props: IndexTableProps) {
  const rowButtons = useRef(new Map<string, HTMLButtonElement>());
  const { rows, page, text } = props;
  return <section aria-label={props.label} className="grid min-w-0 grid-cols-1 gap-3">
    <Tabs label={props.label} selected={props.status} onSelect={props.onStatus}
      items={props.statuses.map(status => ({ ...status, content: <>
        {props.filters}
        {props.selected.size > 0 && <div className="my-2 flex flex-wrap items-center gap-2 rounded-md bg-brand-subtle p-2">
          <span role="status">{text.selected(props.selected.size)}</span>
          {props.bulkActions.slice(0, 3).map(action => <ActionButton key={action.label} action={action} />)}
        </div>}
        {props.loading ? <div className="my-3"><Skeleton label={text.loading} /></div>
          : rows.length === 0 ? props.empty : <>
            <p className="my-2 font-mono text-ink-muted">J ↓ · K ↑ · Enter ↵ · X ✓</p>
            <div className="max-w-full overflow-x-auto rounded-lg border border-border">
              <table className="w-full min-w-[36rem] text-left" aria-label={props.label}>
                <thead><tr>
                  <th scope="col" className="p-3">{text.select}</th><th scope="col">{props.label}</th>
                  <th scope="col">{text.attention}</th><th scope="col">{text.actions}</th>
                </tr></thead>
                <tbody>{rows.map((row, index) => <tr key={row.id} className="border-t border-border" onKeyDown={event => {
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
                  <td className="p-3"><Checkbox aria-label={`${text.select} ${row.title}`} isSelected={props.selected.has(row.id)}
                    onChange={() => props.onToggle(row.id)} className="inline-flex size-7 items-center justify-center rounded border border-ink-muted data-[selected]:bg-brand data-[selected]:text-on-brand data-[focus-visible]:outline-2 data-[focus-visible]:outline-brand data-[focus-visible]:outline-offset-2">
                    <span aria-hidden="true">{props.selected.has(row.id) ? '✓' : ''}</span>
                  </Checkbox></td>
                  <th scope="row" className="py-3 pr-3"><span className="flex items-center gap-2">
                    {row.image && <img src={row.image} alt="" className="size-10 rounded object-cover" />}
                    <span>{row.title}<span className="block font-normal text-ink-muted">{row.subtitle}</span></span>
                  </span></th>
                  <td className="pr-3">{row.attention && <span className="rounded-full bg-warning-subtle px-2 py-1 text-warning">△ {row.attention}</span>}</td>
                  <td className="pr-3"><Button ref={node => {
                    if (node) rowButtons.current.set(row.id, node);
                    else rowButtons.current.delete(row.id);
                  }} onPress={row.action.run} aria-keyshortcuts="J K Enter X" aria-label={`${row.action.label} ${row.title}`} className="rounded border border-border p-2">{row.action.label}</Button></td>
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
