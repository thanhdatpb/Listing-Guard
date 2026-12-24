import { useQuery } from '@tanstack/react-query';
import type { DesignCheckList } from '../../api/client';
import { get } from '../shared';

export type Row = DesignCheckList['items'][number];

/**
 * Where a design stands (ADR-123): something to fix, something to answer or to look at, still at work, nothing left, or with a seller (ADR-124); and for the seller,
 * just given to them, or used in a listing.
 */
const STEPS = ['FIX', 'ANSWER', 'CHECKING', 'OK', 'GIVEN', 'RECEIVED', 'USED'];
/** The words of the list before it counted steps (ADR-120): an address somebody kept still leads to the same designs, or nearly. */
const BEFORE: Record<string, string> = { WATCH: 'ANSWER', UNFINISHED: 'CHECKING' };

/** The choice of the list an address names; a word that is no choice stands for all of them. One the person does not have shows nothing, so the list asks. */
export const chosen = (params: URLSearchParams) => {
  const word = params.get('level') ?? '';
  const code = BEFORE[word] ?? word;
  return STEPS.includes(code) ? code : 'ALL';
};

/** Whether a choice of the list shows this check. */
export const shows = (code: string, row: Row) => !STEPS.includes(code) || row.step === code;

/** An address of the design check that keeps the choice the person made in the list. */
export const keeping = (path: string, code: string) => STEPS.includes(code) ? path + '?' + new URLSearchParams({ level: code }) : path;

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
