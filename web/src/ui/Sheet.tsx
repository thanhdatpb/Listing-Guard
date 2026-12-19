import { useId, useLayoutEffect, useRef } from 'react';
import type { ReactNode } from 'react';
import './sheet.css';

/**
 * A side panel over the page, open while it is rendered. The native modal dialog keeps the focus inside, Escape closes, and the focus goes back where it was.
 * No library: the listing screen is in the first download's budget (ADR-083).
 */
export function Sheet({ title, close, onClose, children }: { title: string; close: string; onClose: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const heading = useId();
  useLayoutEffect(() => {
    const element = dialog.current;
    const before = document.activeElement;
    if (!element) return;
    if (typeof element.showModal === 'function') element.showModal();
    else element.setAttribute('open', '');
    element.querySelector('button')?.focus();
    return () => {
      element.close?.();
      if (before instanceof HTMLElement && before.isConnected) before.focus();
    };
  }, []);
  return <dialog ref={dialog} className="sheet" aria-labelledby={heading} onCancel={event => { event.preventDefault(); onClose(); }}>
    <div className="sheet-head">
      <h2 id={heading}>{title}</h2>
      <button type="button" className="btn btn-small" onClick={onClose}>{close}</button>
    </div>
    {/* the body scrolls; with the keyboard too, when nothing in it takes the focus */}
    <div className="sheet-body" tabIndex={0} role="group" aria-labelledby={heading}>{children}</div>
  </dialog>;
}
