import { useMutation } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Link } from 'react-router';
import { request } from '../../api/client';
import type { DesignCheckAnswer, DesignHandoff, DesignKeep, Translate } from '../../api/client';
import { fill } from '../shared';
import type { Envelope } from '../shared';
import { outdated } from './attach';
import type { Said } from './attach';

/** Does something to the design of the page: the last part of its address, and what is sent. */
export type Act = (path: string, body?: object) => void;

/** The versions of a design, the newest first; this one is told by {@code aria-current}. Nothing for a design with one version. */
export function Versions({ t, handoff, id, to }: { t: Translate; handoff: DesignHandoff; id: string; to: (id: string) => string }) {
  if (handoff.versions.length < 2) return null;
  return <nav className="design-check-steps" aria-label={t('app.designcheck.versions')}>
    {handoff.versions.map(version => <Link key={version.id} to={to(version.id)} aria-current={version.id === id ? 'page' : undefined}>{version.label}</Link>)}
  </nav>;
}

/** Where this version stands: with a seller and since when, what a seller wrote about it, who vouched for its text, and that it is an older one. */
export function Place({ t, handoff, id, busy, act, to }: { t: Translate; handoff: DesignHandoff; id: string; busy: boolean; act: Act; to: (id: string) => string }) {
  const newest = handoff.versions[0];
  if (!handoff.line && !handoff.confirmed && handoff.newest) return null;
  return <div className="design-place">
    {!handoff.newest && (newest && newest.id !== id
      ? <p className="files-warn">{t('app.designcheck.old')} <Link to={to(newest.id)}>{t('app.designcheck.old.open')}</Link></p>
      // a seller sees only the version they have
      : <p className="files-note">{t('app.designcheck.old.seller')}</p>)}
    {handoff.line && <p><strong>{handoff.line}</strong></p>}
    {handoff.note && <blockquote>{handoff.note}</blockquote>}
    {handoff.confirmed && <p className="files-warn">{handoff.confirmed}</p>}
    {handoff.canTakeBack && <button type="button" className="btn btn-small" disabled={busy} onClick={() => act('/take-back')}>{t('app.designcheck.takeback')}</button>}
  </div>;
}

/**
 * Why something to look at stays on the design: read by everybody who sees it, written by whoever works on it, before it goes to a seller. {@code about} is what it
 * is a reason for, which the names of the field and of the buttons say, since a page has many of them.
 */
export function Reason({ t, keep, about, may, busy, max, act }: {
  t: Translate; keep: DesignKeep; about: string; may: boolean; busy: boolean; max: number; act: Act;
}) {
  const [text, setText] = useState('');
  // the reason that is being written anew: once another one is kept, the form is closed
  const [changing, setChanging] = useState<string | null>(null);
  const open = may && (!keep.reason || changing === keep.reason);
  const shown = useRef<HTMLDivElement>(null);
  const field = useRef<HTMLTextAreaElement>(null);
  const was = useRef(open);
  useEffect(() => {
    if (was.current === open) return;
    was.current = open;
    // what had the focus is gone: the button, or the form
    if (open) field.current?.focus();
    else if (document.activeElement === document.body) shown.current?.focus();
  }, [open]);
  const named = (key: string) => t(key) + ': ' + about;
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    act('/reasons', { subject: keep.subject, reason: text });
  };
  if (keep.reason && !open) {
    return <div ref={shown} tabIndex={-1} className="design-keep">
      <p><strong>{t('app.designcheck.keep.label')}:</strong> {keep.reason}</p>
      <p className="files-note">{keep.by}</p>
      {may && <button type="button" className="btn btn-small" aria-label={named('app.designcheck.keep.change')}
        onClick={() => { setText(keep.reason ?? ''); setChanging(keep.reason ?? null); }}>{t('app.designcheck.keep.change')}</button>}
    </div>;
  }
  if (!may) return null;
  return <form className="design-keep" onSubmit={send}>
    {keep.earlier && <p className="files-note">{fill(t('app.designcheck.keep.earlier'), keep.earlier)}{' '}
      <button type="button" className="btn btn-small" aria-label={named('app.designcheck.keep.take')} onClick={() => setText(keep.earlier ?? '')}>
        {t('app.designcheck.keep.take')}</button></p>}
    <label className="files-field">{t('app.designcheck.keep.label')}
      <textarea ref={field} rows={2} required maxLength={max} value={text} aria-label={named('app.designcheck.keep.label')} onChange={event => setText(event.target.value)} />
    </label>
    <button type="submit" className="btn btn-small" aria-label={named('app.designcheck.keep.submit')} disabled={busy || !text.trim() || text === keep.reason}>
      {t('app.designcheck.keep.submit')}</button>
  </form>;
}

/**
 * A person vouches for the text of a picture. Of one the machine did not read, what they type is checked and is then all the text the design is known to have; where
 * only the text is read (ADR-133) a person confirms what the machine read too, and types what it missed.
 */
export function ConfirmText({ t, read, typed, max, busy, act }: { t: Translate; read: boolean; typed: string; max: number; busy: boolean; act: Act }) {
  const [text, setText] = useState(typed);
  const [sure, setSure] = useState(false);
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    act('/confirm', { text });
  };
  return <form className="files-card" aria-labelledby="design-confirm" onSubmit={send}>
    <h2 id="design-confirm">{t(read ? 'app.designcheck.confirm.read.heading' : 'app.designcheck.confirm.heading')}</h2>
    <p>{t(read ? 'app.designcheck.confirm.read.text' : 'app.designcheck.confirm.text')}</p>
    <label className="files-field">{t('app.designcheck.upload.text')}
      <textarea rows={4} maxLength={max} value={text} onChange={event => { setText(event.target.value); setSure(false); }} />
    </label>
    <label className="design-sure"><input type="checkbox" checked={sure} onChange={event => setSure(event.target.checked)} /> {t(read ? 'app.designcheck.confirm.read.sure' : 'app.designcheck.confirm.sure')}</label>
    <div className="files-actions"><button type="submit" className="btn" disabled={busy || !sure}>{t('app.designcheck.confirm.submit')}</button></div>
  </form>;
}

/** "Giao cho seller": what is still to do before, or the sellers of the project to choose from. */
export function Give({ t, handoff, busy, act }: { t: Translate; handoff: DesignHandoff; busy: boolean; act: Act }) {
  const only = handoff.sellers.length === 1 ? handoff.sellers[0].id : '';
  const [seller, setSeller] = useState(only);
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    act('/give', { sellerId: seller });
  };
  return <section className="files-card" aria-labelledby="design-give">
    <h2 id="design-give">{t('app.designcheck.give.heading')}</h2>
    {handoff.left ? <p className="files-warn">{handoff.left}</p>
      : handoff.sellers.length === 0 ? <p className="files-note">{t('app.designcheck.give.none')}</p>
        : <form className="files-actions" onSubmit={send}>
          <label className="files-field">{t('app.designcheck.give.seller')}
            <select required value={seller} onChange={event => setSeller(event.target.value)}>
              <option value="" disabled>—</option>
              {handoff.sellers.map(person => <option key={person.id} value={person.id}>{person.name}</option>)}
            </select>
          </label>
          <button type="submit" className="primary" data-primary="true" disabled={busy || !seller}>{t('app.designcheck.give.submit')}</button>
        </form>}
  </section>;
}

/** The seller gives the design back with a note; it is not theirs to see afterwards. */
export function GiveBack({ t, max, busy, act }: { t: Translate; max: number; busy: boolean; act: Act }) {
  const [note, setNote] = useState('');
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    act('/return', { note });
  };
  return <form className="files-card" aria-labelledby="design-return" onSubmit={send}>
    <h2 id="design-return">{t('app.designcheck.return.heading')}</h2>
    <label className="files-field">{t('app.designcheck.return.note')}
      <textarea rows={3} required maxLength={max} value={note} onChange={event => setNote(event.target.value)} />
    </label>
    <div className="files-actions"><button type="submit" className="btn" disabled={busy || !note.trim()}>{t('app.designcheck.return.submit')}</button></div>
  </form>;
}

/**
 * "Gửi bản sửa": the next version of the design, with its own picture and typed text, at first the text of this version. The name of the file is never sent.
 * {@code sent} hears the check that was made of it, {@code changed} that what is shown of this version is out of date.
 */
export function Revise({ t, id, csrf, open, typed, max, said, sent, changed }: {
  t: Translate; id: string; csrf: string; open: boolean; typed: string; max: number; said: (words: Said) => void; sent: (answer: DesignCheckAnswer) => void;
  changed: () => void;
}) {
  const [file, setFile] = useState<File | null>(null);
  const [written, setWritten] = useState<string | null>(null);
  const text = written ?? typed;
  const send = useMutation({
    mutationFn: (picture: File) => {
      const data = new FormData();
      data.set('text', text);
      // the third value stands where a browser would write the name of the file
      data.set('file', picture, 'design');
      return request<Envelope<DesignCheckAnswer>>('/design-checks/' + encodeURIComponent(id) + '/versions', { method: 'POST', body: data }, csrf).then(body => body.data);
    },
    onMutate: () => said(null),
    onSuccess: answer => {
      if (answer.outcome === 'DONE' && answer.id) {
        sent(answer);
        return;
      }
      said({ text: answer.notice, error: true });
      changed();
    },
    onError: error => {
      said({ text: t('app.designcheck.failed'), error: true });
      if (outdated(error)) changed();
    },
  });
  return <details className="files-card design-fold" open={open}>
    <summary>{t('app.designcheck.revise.heading')}</summary>
    <form onSubmit={event => { event.preventDefault(); if (file) send.mutate(file); }}>
      <p className="files-note">{t('app.designcheck.revise.text')}</p>
      <label className="files-field">{t('app.designcheck.revise.file')}
        <input type="file" required accept="image/png,image/jpeg" onChange={event => setFile(event.target.files?.[0] ?? null)} />
      </label>
      <label className="files-field">{t('app.designcheck.upload.text')}
        <textarea rows={3} maxLength={max} value={text} onChange={event => setWritten(event.target.value)} />
      </label>
      <div className="files-actions"><button type="submit" className="btn" disabled={send.isPending || !file}>{t('app.designcheck.upload.submit')}</button></div>
    </form>
  </details>;
}

/** What happened to the design, step by step, for whoever works on it. */
export function History({ t, steps }: { t: Translate; steps: readonly string[] }) {
  if (steps.length === 0) return null;
  return <details className="files-card design-fold">
    <summary>{t('app.designcheck.history')}</summary>
    <ol className="design-history">{steps.map((step, at) => <li key={at}>{step}</li>)}</ol>
  </details>;
}
