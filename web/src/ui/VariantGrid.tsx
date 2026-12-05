import { useMemo, useRef, useState } from 'react';
import { type ColumnDef, type TableFeatures, useTable } from '@tanstack/react-table';
import { Button, Input } from 'react-aria-components';

type Span = { start: number; end: number };
type Cell = { value: string; override?: boolean; highlights?: readonly Span[] };
export type Variant = { sku: string; cells: Record<string, Cell> };
export type VariantEdit = { sku: string; column: string; value: string };

// Excel quotes a cell containing a line break, a tab, or a double quote.
function clipboardRows(text: string): string[][] {
  const rows: string[][] = [[]];
  let cell = '';
  let quoted = false;
  const newline = '\n';
  const input = text.replace(/\r\n?/g, newline).replace(/\n$/, '');
  for (let i = 0; i < input.length; i++) {
    const character = input[i];
    if (character === '"' && (quoted || cell === '')) {
      if (quoted && input[i + 1] === '"') {
        cell += '"';
        i++;
      } else {
        quoted = !quoted;
      }
    } else if (!quoted && (character === '\t' || character === newline)) {
      rows[rows.length - 1].push(cell);
      cell = '';
      if (character === newline) rows.push([]);
    } else {
      cell += character;
    }
  }
  rows[rows.length - 1].push(cell);
  return rows;
}

function Highlighted({ cell }: { cell: Cell }) {
  const ranges = [...(cell.highlights ?? [])].sort((a, b) => a.start - b.start);
  let position = 0;
  const parts = ranges.flatMap(({ start, end }) => {
    start = Math.max(position, start);
    end = Math.min(cell.value.length, end);
    if (start >= end) return [];
    const before = cell.value.slice(position, start);
    position = end;
    return [before, <mark key={start} className="bg-warning-subtle text-warning">{cell.value.slice(start, end)}</mark>];
  });
  return <>{parts}{cell.value.slice(position)}</>;
}

export function VariantGrid({ label, columns, rows, overrideLabel, onEdits }: {
  label: string; columns: readonly { id: string; label: string }[]; rows: Variant[];
  overrideLabel: string; onEdits: (edits: VariantEdit[]) => void;
}) {
  const definitions = useMemo<ColumnDef<TableFeatures, Variant>[]>(() => [
    { id: 'sku', accessorKey: 'sku', header: 'SKU' },
    ...columns.map(column => ({ id: column.id, header: column.label, accessorFn: (row: Variant) => row.cells[column.id]?.value })),
  ], [columns]);
  const table = useTable({ data: rows, columns: definitions, getRowId: row => row.sku, features: {} });
  const buttons = useRef(new Map<string, HTMLButtonElement>());
  const [editing, setEditing] = useState<{ id: string; value: string }>();

  return <div className="max-w-full overflow-x-auto rounded-lg border border-border">
    <table className="w-full border-collapse text-left" aria-label={label}>
      <thead>{table.getHeaderGroups().map(group => <tr key={group.id}>{group.headers.map(header =>
        <th key={header.id} scope="col" className={`p-2 ${header.column.id === 'sku' ? 'sticky left-0 z-10 bg-surface-1' : 'min-w-40'}`}>
          <table.FlexRender header={header} />
        </th>)}</tr>)}</thead>
      <tbody>{table.getRowModel().rows.map((row, y) => <tr key={row.id}>
        <th scope="row" className="sticky left-0 z-10 border-t border-border bg-surface-1 p-2">{row.original.sku}</th>
        {row.getAllCells().slice(1).map((entry, x) => {
          const column = columns[x];
          const cell = row.original.cells[column.id] ?? { value: '' };
          const id = entry.id;
          const cellLabel = `${row.original.sku} · ${column.label}`;
          const edit = editing?.id === id ? editing : undefined;
          const focus = (nextY: number, nextX: number) => {
            const target = table.getRowModel().rows[nextY]?.getAllCells()[nextX + 1];
            if (target && nextX >= 0) buttons.current.get(target.id)?.focus();
          };
          const commit = (value: string) => {
            if (value !== cell.value) onEdits([{ sku: row.original.sku, column: column.id, value }]);
            setEditing(undefined);
          };
          return <td key={id} className="border border-border align-top" onPaste={event => {
            const text = event.clipboardData.getData('text/plain');
            if (edit && !/[\r\n\t]/.test(text)) return;
            event.preventDefault();
            const edits = clipboardRows(text).flatMap((line, dy) =>
              line.flatMap((value, dx) => {
                const variant = rows[y + dy];
                const field = columns[x + dx];
                return variant && field ? [{ sku: variant.sku, column: field.id, value }] : [];
              }));
            if (edits.length) onEdits(edits);
            setEditing(undefined);
          }}>
            {edit ? <Input autoFocus aria-label={cellLabel} value={edit.value} className="w-full bg-surface-1 p-2"
              onChange={event => setEditing({ id, value: event.target.value })}
              onBlur={() => commit(edit.value)}
              onKeyDown={event => {
                if (event.key === 'Enter' || event.key === 'Escape') {
                  event.preventDefault();
                  if (event.key === 'Enter') commit(edit.value);
                  else setEditing(undefined);
                  requestAnimationFrame(() => buttons.current.get(id)?.focus());
                }
              }} />
              : <Button ref={element => {
                if (element) buttons.current.set(id, element);
                else buttons.current.delete(id);
              }} className="min-h-10 w-full whitespace-pre-wrap p-2 text-left"
              aria-label={[cellLabel, cell.value, cell.override && overrideLabel].filter(Boolean).join(' · ')}
              onPress={() => setEditing({ id, value: cell.value })}
              onKeyDown={event => {
                const offsets: Record<string, [number, number]> = { ArrowUp: [-1, 0], ArrowDown: [1, 0], ArrowLeft: [0, -1], ArrowRight: [0, 1] };
                const offset = offsets[event.key];
                if (offset) {
                  event.preventDefault();
                  focus(y + offset[0], x + offset[1]);
                }
              }}>
                <Highlighted cell={cell} />{cell.override && <span className="ml-2 rounded bg-brand-subtle px-1 text-brand-text">{overrideLabel}</span>}
              </Button>}
          </td>;
        })}
      </tr>)}</tbody>
    </table>
  </div>;
}
