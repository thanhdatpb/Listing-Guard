import type { components } from './app-api';

export type Frame = components['schemas']['Frame'];
export type Messages = components['schemas']['Messages'];
export type Nav = components['schemas']['Nav'];
export type ListingIndex = components['schemas']['ListingIndexView'];
export type ListingActionResult = components['schemas']['ListingActionResult'];
export type TrademarkData = components['schemas']['TrademarkData'];
export type TrademarkMark = components['schemas']['TrademarkMark'];
export type TrademarkRow = components['schemas']['TrademarkRow'];
export type TrademarkReportResult = components['schemas']['TrademarkReportResult'];
export type KeywordContext = components['schemas']['KeywordCheckContext'];
export type KeywordResult = components['schemas']['KeywordCheckResult'];
export type KeywordLine = components['schemas']['KeywordCheckLine'];
export type SearchHit = components['schemas']['SearchHit'];

export class ApiError extends Error {
  /** {@code code} is the stable word of the RFC 7807 problem (for example `too-many-phrases`), empty when the answer had none. */
  constructor(readonly status: number, readonly code = '') {
    super(`HTTP ${status}`);
  }
}

export function loginAddress(location: Pick<Location, 'pathname' | 'search' | 'hash'>) {
  return '/login?' + new URLSearchParams({ next: location.pathname + location.search + location.hash });
}

export async function request<T>(path: string, options: RequestInit = {}, csrf?: string): Promise<T> {
  const method = options.method?.toUpperCase() ?? 'GET';
  const headers = new Headers(options.headers);
  headers.set('Accept', 'application/json, application/problem+json');
  if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(method)) {
    if (!csrf) throw new Error('Missing app CSRF token');
    headers.set('X-XSRF-TOKEN', csrf);
  }
  const response = await fetch('/app-api' + path, { ...options, credentials: 'same-origin', headers });
  if (response.status === 401) window.location.assign(loginAddress(window.location));
  if (!response.ok) {
    const problem = await response.json().then((body: { code?: unknown }) => body, () => ({} as { code?: unknown }));
    throw new ApiError(response.status, typeof problem.code === 'string' ? problem.code : '');
  }
  return response.status === 204 ? undefined as T : await response.json() as T;
}

export function translator(messages: Record<string, string>) {
  return (key: string) => {
    const value = messages[key];
    if (value !== undefined) return value;
    console.warn(`Missing app message: ${key}`);
    return key;
  };
}

export type Translate = ReturnType<typeof translator>;
