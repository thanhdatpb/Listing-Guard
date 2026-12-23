import { useEffect, useRef, useState } from 'react';
import AmazonPreviewPage from './pages/AmazonPreviewPage';
import EtsyPreviewPage from './pages/EtsyPreviewPage';
import { read } from './protocol';
import type { Ready, Shown } from './protocol';
import { PreviewWords } from './words';

/** The layouts of the server as the numbers the Studio gives them. */
const CASES: Record<string, number> = { CLOTHING: 1, HOME_VERTICAL: 2, HOME_HORIZONTAL: 3 };

/** A link or a form of the marketplace's page leads nowhere, whichever way it is used. */
const stay = (event: Event) => {
  if (event.type === 'submit' || (event.target as Element).closest('a')) event.preventDefault();
};

/** The product page inside the frame: it draws the listing that the page around it sends, and nothing before that. */
export function Frame() {
  const [shown, setShown] = useState<Shown | null>(null);

  useEffect(() => {
    const listen = (event: MessageEvent) => {
      // the page opened by itself has no page around it to listen to
      const message = window.parent === window ? null : read<Shown>(event, window.parent, 'listing-preview-show');
      if (message) setShown(message);
    };
    const guarded = ['click', 'auxclick', 'submit'];
    window.addEventListener('message', listen);
    guarded.forEach(type => document.addEventListener(type, stay, true));
    window.parent.postMessage({ kind: 'listing-preview-ready' } satisfies Ready, window.location.origin);
    return () => {
      window.removeEventListener('message', listen);
      guarded.forEach(type => document.removeEventListener(type, stay, true));
    };
  }, []);

  const focus = shown?.focus ?? null;
  const reached = useRef(0);
  useEffect(() => {
    if (!focus) reached.current = 0;
    if (!focus || focus.turn === reached.current) return;
    // the title is in the page twice, for a wide and for a narrow screen, and only one of them is drawn
    const mark = [...document.querySelectorAll(`[data-issues~="${focus.issue}"]`)].find(found => found.getClientRects().length > 0);
    // not marked yet: the marks were off, and they are switched on by a message after the one that asks for the issue
    if (!mark) return;
    reached.current = focus.turn;
    mark.scrollIntoView({ block: 'center', behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
  }, [focus]);

  if (!shown) return null;
  const { preview, layout, marks } = shown;
  const { product, variants } = preview;
  const images = preview.pictures.map(picture => picture.url);
  const words = {
    labels: preview.labels,
    marks: marks ? preview.marks : [],
    messages: Object.fromEntries(preview.issues.map(found => [found.number, found.message])),
    focus: focus?.issue ?? null,
  };
  // another row is another product: its page starts with its first picture
  return <PreviewWords value={words}>
    {preview.marketplace === 'ETSY'
      ? <EtsyPreviewPage key={preview.row} product={product} images={images} variants={variants} />
      : <AmazonPreviewPage key={preview.row} product={product} images={images} variants={variants} caseType={CASES[layout ?? ''] ?? 1} />}
  </PreviewWords>;
}
