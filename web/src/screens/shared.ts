import { request } from '../api/client';

/** What the screens of the app have in common: the text filler, the small helpers for links, and the way to post and to copy a sheet. */
export const fill = (text: string, ...values: (string | number)[]) => values.reduce<string>((result, value, index) => result.replace(`{${index}}`, String(value)), text);
export const go = (href: string) => () => window.location.assign(href);
export const button = 'rounded-md px-3 py-2 border border-border';
export const field = 'min-h-9 min-w-0 rounded-md border border-border bg-surface-0 px-2 py-1';

export type Envelope<T> = { data: T };

export const get = <T,>(path: string, signal: AbortSignal) => request<Envelope<T>>(path, { signal }).then(body => body.data);

export const post = <T,>(path: string, body: unknown, csrf: string) => request<Envelope<T>>(path, {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
}, csrf).then(result => result.data);

/** Fetches the text of a sheet from the server and puts it on the clipboard; the answer is how many rows were copied (the header is not one). */
export async function copySheet(address: string): Promise<number> {
  const response = await fetch(address, { credentials: 'same-origin' });
  if (!response.ok) throw new Error(String(response.status));
  const body = await response.text();
  await navigator.clipboard.writeText(body);
  return Math.max(0, body.split('\n').filter(Boolean).length - 1);
}
