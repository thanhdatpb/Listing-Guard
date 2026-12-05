import { Diamond } from 'lucide-react';
import { ActionButton, type Action } from './action';

export function AlertStrip({ title, detail, action }: { title: string; detail: string; action: Action }) {
  return <aside aria-label={title} className="flex flex-wrap items-center gap-3 rounded-lg border border-border bg-surface-1 p-3">
    <Diamond size={16} aria-hidden="true" className="fill-accent text-accent" />
    <p className="grow"><strong>{title}</strong> <span className="text-ink-muted">{detail}</span></p>
    <ActionButton action={action} kind="danger" />
  </aside>;
}
