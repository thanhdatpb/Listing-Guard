import type { ListingPreview } from '../api/client';

/*
 * What the tab "Xem trước" and the frame inside it say to each other (ADR-121). The frame asks the server for no data: it says that it is there and draws what
 * the page around it sends. Each side takes a message only from the other one.
 */

/** The address of the frame. The server lets only a page of the application hold it. */
export const FRAME_ADDRESS = '/app/preview-frame';

/** The frame is there and has nothing to draw yet. */
export type Ready = { kind: 'listing-preview-ready' };

/** What to draw. `focus` is the issue to scroll to; `turn` counts the requests, so that the same issue can be asked for again. */
export type Shown = {
  kind: 'listing-preview-show';
  preview: ListingPreview;
  layout: string | null;
  marks: boolean;
  focus: { issue: number; turn: number } | null;
};

/** The data of a message of that kind from this origin and from that very window, else null. */
export function read<M extends Ready | Shown>(event: MessageEvent, sender: Window | null | undefined, kind: M['kind']): M | null {
  if (event.origin !== window.location.origin || !sender || event.source !== sender) return null;
  return (event.data as M | null)?.kind === kind ? event.data as M : null;
}
