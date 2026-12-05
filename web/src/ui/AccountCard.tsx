import type { Translate } from '../api/client';
import { ActionButton, type Action } from './action';

export function AccountCard({ name, marketplace, brand, template, included, action, t }: {
  name: string; marketplace: string; brand: string; template: string; included: boolean; action: Action; t: Translate;
}) {
  return <article className="grid gap-2 rounded-lg border border-border bg-surface-1 p-4">
    <h3 className="font-semibold">{name}</h3>
    <p>{marketplace} · {brand}</p><p className="text-ink-muted">{template}</p>
    <p>{included ? '✓' : '–'} {t(included ? 'app.ui.included' : 'app.ui.excluded')}</p>
    <div><ActionButton action={action} /></div>
  </article>;
}
