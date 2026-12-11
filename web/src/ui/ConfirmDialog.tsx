import { useId, useLayoutEffect, useRef } from 'react';
import { ActionButton } from './action';

/**
 * Asks before something that cannot be taken back. Rendered only while the question is open. The native dialog keeps the focus inside and Escape cancels; the
 * focus starts on "cancel" and goes back where it was when the dialog goes.
 */
export function ConfirmDialog({ title, detail, confirm, cancel, onConfirm, onCancel, danger = false }: {
  title: string; detail: string; confirm: string; cancel: string; onConfirm: () => void; onCancel: () => void; danger?: boolean;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const base = useId();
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
  return <dialog ref={dialog} className="confirm" aria-labelledby={base + 't'} aria-describedby={base + 'd'}
    onCancel={event => { event.preventDefault(); onCancel(); }}>
    <h2 id={base + 't'}>{title}</h2>
    <p id={base + 'd'}>{detail}</p>
    <div className="flex flex-wrap justify-end gap-2">
      <ActionButton action={{ label: cancel, run: onCancel }} />
      <ActionButton action={{ label: confirm, run: onConfirm }} kind={danger ? 'danger' : 'primary'} />
    </div>
  </dialog>;
}
