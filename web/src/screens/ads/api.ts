import type { components } from '../../api/app-api';
import { ApiError, request, send } from '../../api/client';
import type { Envelope } from '../shared';

type Schemas = components['schemas'];
export type Account = Schemas['AdsSpAccount'];
export type Setup = Schemas['AdsSpSetup'];
export type Policy = Schemas['AdsSpPolicy'];
export type Product = Setup['product'];
export type Limits = Schemas['AdsSpLimits'];
export type Row = Schemas['AdsSpRow'];
export type Entity = Row['entity'];
export type Draft = Schemas['AdsSpDraft'];
export type Batch = Schemas['AdsSpBatch'];
export type BatchLine = Schemas['AdsSpBatchLine'];
export type Finding = Schemas['AdsSpFindingView'];
export type Validation = Schemas['AdsSpValidationView'];
export type Filled = Schemas['AdsSpFilled'];
export type SkuPage = Schemas['AdsSpSkuPage'];
export type Preview = Schemas['AdsSpPreview'];
export type Upload = Schemas['AdsSpUploadResult'];
export type BidLevel = Policy['suggestedBidLevel'];

export const accountPath = (account: string) => '/ads/accounts/' + account;

/** Sponsored Products is what the server takes when no product is named, so its addresses stay as they were. */
export const productQuery = (product: Product) => (product === 'SP' ? '' : '?product=' + product);

export const read = <T,>(path: string, signal?: AbortSignal) => request<Envelope<T>>(path, { signal }).then(body => body.data);

export const write = <T,>(path: string, method: 'POST' | 'PUT', body: unknown, csrf: string) => request<Envelope<T>>(path, {
  method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
}, csrf).then(answer => answer.data);

export const upload = <T,>(path: string, form: FormData, csrf: string) =>
  send(path, { method: 'POST', body: form }, csrf).then(async response => (await response.json() as Envelope<T>).data);

/** The words of a refusal as the server wrote them; a failure without words has none and the caller says that it failed. */
export const reason = (error: unknown) => (error instanceof ApiError ? error.detail : '');
