import { useQuery } from '@tanstack/react-query';
import type { DesignCheckList } from '../../api/client';
import { get } from '../shared';

type Row = DesignCheckList['items'][number];

/** Whether a choice of the list (ALL, a level or UNFINISHED) shows this check; a word that is no choice shows everything. */
export const shows = (code: string, row: Row) => code === 'UNFINISHED' ? row.unfinished : !['FIX', 'WATCH', 'OK'].includes(code) || row.level === code;

/** An address of the design check that keeps the choice the person made in the list. */
export const keeping = (path: string, code: string) => ['FIX', 'WATCH', 'OK', 'UNFINISHED'].includes(code) ? path + '?' + new URLSearchParams({ level: code }) : path;

/** The checks the person sees, shared by the list and by the way from one result to the next. */
export const useDesignChecks = (polling: boolean) => useQuery({
  queryKey: ['design-checks'],
  queryFn: ({ signal }) => get<DesignCheckList>('/design-checks', signal),
  refetchOnWindowFocus: false,
  retry: false,
  // beside a result the list only says what comes before and after it: one a minute old will do
  staleTime: polling ? 0 : 60_000,
  // while a picture waits for a job, ask again: often for two minutes, then for a quarter of an hour now and then (twenty designs take a while to read)
  refetchInterval: query => polling && query.state.data?.pending ? query.state.dataUpdateCount < 24 ? 5000 : query.state.dataUpdateCount < 84 ? 15_000 : false : false,
});

/** The checks before and after this one among those the choice shows. The one a person is on counts by its place, also when it left the choice meanwhile. */
export function neighbours(rows: readonly Row[], id: string, code: string): { previous?: Row; next?: Row } {
  const at = rows.findIndex(row => row.id === id);
  if (at < 0) return {};
  return { previous: rows.slice(0, at).filter(row => shows(code, row)).at(-1), next: rows.slice(at + 1).find(row => shows(code, row)) };
}
