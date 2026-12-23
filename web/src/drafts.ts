import { useSyncExternalStore } from 'react';
import type { ListingConflictRow, ListingEditBody, ListingPage, ListingPageRow } from './api/client';

/** The key the text printed on the product is typed and pointed at under: it is no column of the template (ADR-105). */
export const DESIGN = '@design';

type Cells = Record<string, string>;
export type Typed = Record<string, Cells>;

/**
 * The text typed on "Nội dung" of one listing or set and not saved yet. `typed` holds, by row and column, only what differs from what is stored; `over` the stored
 * text each cell was typed over, with the version its row had then; `sent` what a save on its way holds. It lives in memory, above the routes: a change of tab keeps
 * it, a reload of the page does not, and nothing of it is ever put into the storage of the browser.
 */
type Draft = { members: string[]; typed: Typed; over: Record<string, { version: number; cells: Cells }>; sent: Typed };

const NOTHING: Typed = {};
let draft: Draft | null = null;
const listeners = new Set<() => void>();

const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
};
const put = (next: Draft) => {
  draft = Object.keys(next.typed).length > 0 ? next : null;
  listeners.forEach(listener => listener());
};

/** The listings the unsaved text belongs to, null when there is none: the same array at every key that is typed, so the shell is not drawn again for each. */
export const useUnsaved = () => useSyncExternalStore(subscribe, () => draft?.members ?? null);

/** What is typed on the page of this listing. */
export const useTyped = (id: string) => useSyncExternalStore(subscribe, () => draft?.members.includes(id) ? draft.typed : NOTHING);

export const discard = () => put({ members: [], typed: {}, over: {}, sent: {} });

/** The text a column of a row has on the page; undefined for a column the page does not show. */
const stored = (page: ListingPage, row: ListingPageRow, column: string) =>
  column === DESIGN ? row.designText : row.cells[page.columns.findIndex(one => one.key === column)]?.value;

function without(cells: Cells | undefined, column: string): Cells {
  const rest = { ...cells };
  delete rest[column];
  return rest;
}

/** Keeps what was typed in a cell; the stored text typed again is no change, unless a save on its way is about to put another text there. */
export function typeText(page: ListingPage, row: ListingPageRow, column: string, before: string, text: string) {
  const current = draft?.members.includes(page.id) ? draft : { members: [page.id, ...page.rows.map(line => line.id)], typed: {}, over: {}, sent: {} };
  const over = current.over[row.id] ?? { version: row.version, cells: {} };
  const cells = without(current.typed[row.id], column);
  const under = { version: over.version, cells: without(over.cells, column) };
  if (text !== before || column in (current.sent[row.id] ?? {})) {
    cells[column] = text;
    under.cells[column] = over.cells[column] ?? before;
  }
  const typed = { ...current.typed, [row.id]: cells };
  const all = { ...current.over, [row.id]: under };
  if (Object.keys(cells).length === 0) {
    delete typed[row.id];
    delete all[row.id];
  }
  put({ ...current, typed, over: all });
}

/**
 * What a save or a test sends. A row goes with the version it has now, unless the text under one of its typed cells is not the text it was typed over: somebody else
 * changed it, so it goes with the version it was typed on and the server answers with the conflict.
 */
export function editBody(page: ListingPage | undefined): ListingEditBody {
  const { typed, over } = draft ?? { typed: NOTHING, over: {} as Draft['over'] };
  return {
    rows: Object.entries(typed).map(([id, values]) => {
      const row = page?.rows.find(line => line.id === id);
      const same = page && row && Object.keys(values).every(column => stored(page, row, column) === over[id].cells[column]);
      return { id, version: same ? row.version : over[id].version, values };
    }),
  };
}

/** The rows of the page are not those of the draft any more when one was removed: its text goes, since there is nothing left to save it to. True when some went. */
export function forget(page: ListingPage) {
  if (!draft?.members.includes(page.id)) return false;
  const typed = Object.fromEntries(Object.entries(draft.typed).filter(([id]) => page.rows.some(row => row.id === id)));
  const gone = Object.keys(typed).length < Object.keys(draft.typed).length;
  if (gone) put({ ...draft, typed });
  return gone;
}

/** A save is on its way with this. */
export function sending(edit: ListingEditBody) {
  if (draft) draft = { ...draft, sent: Object.fromEntries(edit.rows.map(row => [row.id, row.values])) };
}

/** Puts another text under the typed cells, and lets go of the cells that say the same as it. */
function rebase(under: (row: string, column: string, before: string) => string, written: Typed = {}) {
  if (!draft) return;
  const { members, typed, over } = draft;
  const next: Draft = { members, typed: {}, over: {}, sent: {} };
  for (const [id, cells] of Object.entries(typed)) {
    const below = Object.fromEntries(Object.keys(cells).map(column => [column, under(id, column, over[id].cells[column])]));
    const left = Object.keys(cells).filter(column => cells[column] !== below[column] && cells[column] !== written[id]?.[column]);
    if (left.length === 0) continue;
    next.typed[id] = Object.fromEntries(left.map(column => [column, cells[column]]));
    next.over[id] = { version: over[id].version, cells: Object.fromEntries(left.map(column => [column, below[column]])) };
  }
  put(next);
}

/** The text of a cell on this page. */
const textOn = (page: ListingPage | undefined, id: string, column: string) => {
  const row = page?.rows.find(line => line.id === id);
  return page && row && stored(page, row, column);
};
const plain = (text: string | undefined) => text?.replace(/\r\n?/g, '\n').trim();

/**
 * After a save, with the page as it was read again: what was written is not typed any more, and what was typed in a cell in the meantime stands over the text that was
 * written, in the form the server keeps it in. A save that wrote nothing is one without rows.
 */
export function written(edit: ListingEditBody, page?: ListingPage) {
  const values: Typed = Object.fromEntries(edit.rows.map(row => [row.id, row.values]));
  rebase((id, column, before) => {
    const sent = values[id]?.[column];
    const now = textOn(page, id, column);
    return sent === undefined ? before : plain(now) === plain(sent) ? now! : sent;
  }, values);
}

/**
 * After a conflict the person keeps their own text: it stands over the text the conflict showed them. When a third text is stored by now, the next save goes with the
 * version it was typed on and says so again.
 */
export function keepOver(page: ListingPage, shown: ListingConflictRow[]) {
  forget(page);
  rebase((id, column) => {
    const theirs = shown.find(row => row.id === id)?.cells.find(cell => cell.key === column)?.theirs;
    const now = textOn(page, id, column) ?? '';
    return theirs === undefined || plain(theirs) === plain(now) ? now : theirs;
  });
}
