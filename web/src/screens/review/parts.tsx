import { useId, useLayoutEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { ApiError } from '../../api/client';
import type { ReviewOption, Translate } from '../../api/client';
import { button } from '../shared';

/** The words of a refusal as the server wrote them, else the general sentence. */
export const refusal = (error: unknown, t: Translate) => error instanceof ApiError && error.detail ? error.detail : t('app.web.failed');

/** A box over the page. Rendered only while it is open: the native dialog keeps the focus inside, Escape closes, and the focus goes back where it was. */
export function Modal({ title, onClose, children }: { title: string; onClose: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const heading = useId();
  useLayoutEffect(() => {
    const element = dialog.current;
    const before = document.activeElement;
    if (!element) return;
    if (typeof element.showModal === 'function') element.showModal();
    else element.setAttribute('open', '');
    (element.querySelector<HTMLElement>('textarea') ?? element.querySelector<HTMLElement>('button'))?.focus();
    return () => {
      element.close?.();
      if (before instanceof HTMLElement && before.isConnected) before.focus();
    };
  }, []);
  return <dialog ref={dialog} className="confirm review-dialog" aria-labelledby={heading}
    onCancel={event => { event.preventDefault(); onClose(); }}>
    <h2 id={heading}>{title}</h2>
    {children}
  </dialog>;
}

/** What to write, with the sentences the project keeps: choosing one puts it at the end of the box. */
export function Writing({ label, send, sentences, required, busy, onSend, onCancel, t }: {
  label: string; send: string; sentences: ReviewOption[]; required: boolean; busy: boolean;
  onSend: (body: string) => Promise<unknown> | void; onCancel?: () => void; t: Translate;
}) {
  const [body, setBody] = useState('');
  return <form className="review-form" onSubmit={event => {
    event.preventDefault();
    // the box is emptied only when the server took what was written
    void Promise.resolve(onSend(body.trim())).then(() => setBody(''), () => undefined);
  }}>
    <label className="files-field">{label}
      <textarea rows={3} maxLength={2000} value={body} required={required} onChange={event => setBody(event.target.value)} />
    </label>
    {sentences.length > 0 && <label className="files-field">{t('app.review.sentence.insert')}
      <select value="" onChange={event => {
        const chosen = sentences.find(sentence => sentence.code === event.target.value)?.label;
        if (chosen) setBody(current => current.trim() ? current.trimEnd() + '\n' + chosen : chosen);
      }}>
        <option value="">{t('app.review.sentence.none')}</option>
        {sentences.map(sentence => <option key={sentence.code} value={sentence.code}>{sentence.label}</option>)}
      </select>
    </label>}
    <div className="files-actions">
      <button type="submit" className={button} disabled={busy || (required && !body.trim())}>{send}</button>
      {onCancel && <button type="button" className={button} onClick={onCancel}>{t('app.review.cancel')}</button>}
    </div>
  </form>;
}
