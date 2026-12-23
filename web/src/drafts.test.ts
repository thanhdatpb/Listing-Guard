import { afterEach, expect, it, vi } from 'vitest';
import type { ListingConflictRow, ListingPage } from './api/client';
import { DESIGN, discard, editBody, forget, keepOver, sending, typeText, written } from './drafts';

const page = (rows: { id: string; version: number; title: string; bullet?: string; design?: string }[]) => ({
  id: 'set', columns: [{ key: 'title' }, { key: 'bullet' }],
  rows: rows.map(row => ({ id: row.id, version: row.version, designText: row.design ?? '', cells: [{ value: row.title }, { value: row.bullet ?? '' }] })),
}) as unknown as ListingPage;
const opened = page([{ id: 'p', version: 1, title: 'Mug' }, { id: 'c1', version: 4, title: 'Red mug', bullet: 'Warm' }]);
const type = (on: ListingPage, row: string, column: string, text: string) => {
  const line = on.rows.find(one => one.id === row)!;
  typeText(on, line, column, column === DESIGN ? line.designText : line.cells[on.columns.findIndex(one => one.key === column)].value, text);
};

afterEach(discard);

it('sends only what differs from what is stored, with the version of its row', () => {
  type(opened, 'c1', 'title', 'Blue mug');
  type(opened, 'c1', DESIGN, 'HELLO');
  type(opened, 'p', 'title', 'Cup');
  // the stored text typed again is no change
  type(opened, 'p', 'title', 'Mug');
  expect(editBody(opened)).toEqual({ rows: [{ id: 'c1', version: 4, values: { title: 'Blue mug', [DESIGN]: 'HELLO' } }] });
});

it('follows a new version of the row while the text under it stayed the same, and keeps the old one when somebody changed that text', () => {
  type(opened, 'c1', 'title', 'Blue mug');
  // the person gave the listing to somebody, or another person changed another cell
  expect(editBody(page([{ id: 'c1', version: 5, title: 'Red mug', bullet: 'Hot' }])).rows[0].version).toBe(5);
  // another person changed the cell that is typed into: the server is to answer with the conflict
  const theirs = page([{ id: 'c1', version: 6, title: 'Green mug' }]);
  expect(editBody(theirs).rows[0].version).toBe(4);
  // typing on does not take their text for the one that was there
  type(theirs, 'c1', 'title', 'Blue mug, large');
  expect(editBody(theirs).rows[0].version).toBe(4);
  // the person saw both and keeps their own
  const shown = (text: string) => [{ id: 'c1', sku: 'C1', cells: [{ key: 'title', theirs: text }] }] as unknown as ListingConflictRow[];
  keepOver(theirs, shown('Green mug'));
  expect(editBody(theirs)).toEqual({ rows: [{ id: 'c1', version: 6, values: { title: 'Blue mug, large' } }] });
  // a third text was stored before they answered: they did not see it, so the server is to say so again
  const third = page([{ id: 'c1', version: 7, title: 'Black mug' }]);
  keepOver(third, shown('Green mug'));
  expect(editBody(third).rows[0].version).toBe(4);
  keepOver(third, shown('Black mug'));
  expect(editBody(third).rows[0].version).toBe(7);
});

it('forgets what was written and keeps what was typed in the meantime', () => {
  type(opened, 'c1', 'title', 'Blue mug');
  type(opened, 'c1', 'bullet', 'Hot');
  const sent = editBody(opened);
  type(opened, 'c1', 'title', 'Blue mug, large');
  written(sent);
  const after = page([{ id: 'c1', version: 5, title: 'Blue mug', bullet: 'Hot' }]);
  expect(editBody(after)).toEqual({ rows: [{ id: 'c1', version: 5, values: { title: 'Blue mug, large' } }] });
  written(editBody(after));
  expect(editBody(after)).toEqual({ rows: [] });
});

it('keeps the stored text typed again while a save with another text is on its way', () => {
  type(opened, 'c1', 'title', 'Blue mug');
  const edit = editBody(opened);
  sending(edit);
  type(opened, 'c1', 'title', 'Red mug');
  const after = page([{ id: 'c1', version: 5, title: 'Blue mug', bullet: 'Warm' }]);
  written(edit, after);
  expect(editBody(after)).toEqual({ rows: [{ id: 'c1', version: 5, values: { title: 'Red mug' } }] });

  // the save wrote nothing: the text is the stored one, so there is no change
  discard();
  type(opened, 'c1', 'title', 'Blue mug');
  sending(editBody(opened));
  type(opened, 'c1', 'title', 'Red mug');
  written({ rows: [] });
  expect(editBody(opened)).toEqual({ rows: [] });
});

it('typing on over a text the server keeps without its outer spaces is no conflict with oneself', () => {
  type(opened, 'c1', DESIGN, 'HELLO ');
  const edit = editBody(opened);
  sending(edit);
  type(opened, 'c1', DESIGN, 'HELLO WORLD');
  const after = page([{ id: 'c1', version: 5, title: 'Red mug', bullet: 'Warm', design: 'HELLO' }]);
  written(edit, after);
  expect(editBody(after)).toEqual({ rows: [{ id: 'c1', version: 5, values: { [DESIGN]: 'HELLO WORLD' } }] });
});

it('lets go of the text of a row that is not in the set any more, and of nothing else', () => {
  type(opened, 'c1', 'title', 'Blue mug');
  type(opened, 'p', 'title', 'Cup');
  expect(forget(opened)).toBe(false);
  const left = page([{ id: 'p', version: 1, title: 'Mug' }]);
  expect(forget(left)).toBe(true);
  expect(editBody(left)).toEqual({ rows: [{ id: 'p', version: 1, values: { title: 'Cup' } }] });
  expect(forget({ ...left, id: 'other' } as ListingPage)).toBe(false);
});

it('holds the text of one listing, in memory only', () => {
  const kept = vi.spyOn(Storage.prototype, 'setItem');
  type(opened, 'c1', 'title', 'Blue mug');
  const other = { ...page([{ id: 'x', version: 1, title: 'Cap' }]), id: 'x' } as ListingPage;
  type(other, 'x', 'title', 'Red cap');
  expect(editBody(other).rows.map(row => row.id)).toEqual(['x']);
  expect(kept).not.toHaveBeenCalled();
  expect(document.cookie).toBe('');
});
