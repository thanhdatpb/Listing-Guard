const KEY = 'lg.list.ids';

/** The listings the list showed when a person opened one: j and k on the page of a listing walk this page of the list, in its order. */
export function remember(ids: readonly string[]) {
  try {
    sessionStorage.setItem(KEY, JSON.stringify(ids));
  } catch {
    // storage may be off: the keys then do nothing
  }
}

/** The listing before and after {@code id} in what the list showed; null where the list was not seen or {@code id} is not in it. */
export function neighbours(id: string): { previous: string | null; next: string | null } | null {
  try {
    const ids = JSON.parse(sessionStorage.getItem(KEY) ?? '[]') as unknown;
    if (!Array.isArray(ids)) return null;
    const at = ids.indexOf(id);
    if (at < 0) return null;
    return { previous: (ids[at - 1] as string | undefined) ?? null, next: (ids[at + 1] as string | undefined) ?? null };
  } catch {
    return null;
  }
}
