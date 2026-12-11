import { ActionButton, type Action } from './action';

export function EmptyState({ title, detail, action }: { title: string; detail: string; action?: Action }) {
  return <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4">
    <h3 className="font-semibold">{title}</h3><p>{detail}</p>{action && <ActionButton action={action} kind="primary" />}
  </section>;
}
