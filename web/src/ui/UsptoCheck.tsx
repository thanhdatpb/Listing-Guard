import { useMutation } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import type { Translate, UsptoCheck, UsptoCheckAnswer } from '../api/client';
import { post } from '../screens/shared';
import './uspto-check.css';

const EVERY_MS = 5000;
const FOR_MS = 120_000;
/** How much of the goods is shown before somebody asks for the rest. */
const SHORT = 160;

/**
 * When a query asks again for an answer of the USPTO: every five seconds while one of its filings is being checked, for two minutes from when that was first
 * seen. The next check starts a new two minutes. The key tells the queries of one screen apart.
 */
export function useUsptoPolling() {
  const since = useRef(new Map<string, number>());
  return (key: string, pending: boolean | undefined) => {
    if (!pending) {
      since.current.delete(key);
      return false;
    }
    const start = since.current.get(key) ?? Date.now();
    since.current.set(key, start);
    return Date.now() - start < FOR_MS ? EVERY_MS : false;
  };
}

/** The goods and services of a filing, one line for each class: the start of a long text, and the rest when somebody asks for it. */
function Goods({ t, lines }: { t: Translate; lines: string[] }) {
  const [open, setOpen] = useState(false);
  const text = lines.join('\n');
  const long = text.length > SHORT;
  const shown = long && !open ? text.slice(0, SHORT).trimEnd().split('\n') : lines;
  return <>
    {shown.map((line, index) => <p key={index}>{line}{long && !open && index === shown.length - 1 && '…'}</p>)}
    {long && <button type="button" className="btn btn-small btn-quiet" aria-expanded={open} onClick={() => setOpen(current => !current)}>
      {open ? t('app.uspto.less') : t('app.uspto.more')}</button>}
  </>;
}

/**
 * What is known at the USPTO of the filing a finding names, and the button that asks again (ADR-113). Every sentence comes from the server, and none of them
 * is a level: the finding above keeps the one it has.
 */
export function UsptoStatus({ t, csrf, filing, path, changed }: { t: Translate; csrf: string; filing: UsptoCheck; path: string; changed: () => void }) {
  const ask = useMutation({
    mutationFn: () => post<UsptoCheckAnswer>(path, { serial: filing.serial }, csrf),
    onSuccess: changed,
  });
  // what asking came to; "the result will show here" only until it does
  const waited = ask.data?.outcome === 'QUEUED' || ask.data?.outcome === 'PENDING';
  const said = ask.data && (!waited || filing.pending) ? ask.data.notice : filing.note;
  return <div className="uspto-check">
    <div aria-live="polite">
      <p>{filing.status}</p>
      {filing.detail && <p className="uspto-check-note">{filing.detail}</p>}
      {said && <p className="uspto-check-note">{said}</p>}
    </div>
    <button type="button" className="btn btn-small" disabled={filing.pending || ask.isPending} onClick={() => ask.mutate()}>{t('app.uspto.check')}</button>
    {ask.isError && <p role="alert" className="uspto-check-error">{t('app.uspto.error')}</p>}
    {(filing.owner || filing.goods) && <dl className="uspto-check-register">
      {filing.owner && <div><dt>{t('app.uspto.owner')}</dt><dd>{filing.owner}</dd></div>}
      {filing.goods && <div><dt>{t('app.uspto.goods')}</dt><dd><Goods t={t} lines={filing.goods} /></dd></div>}
    </dl>}
  </div>;
}
