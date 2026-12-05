import { ActionButton, type Action } from './action';

export function DecisionRow({ type, title, detail, main, secondary }: {
  type: string; title: string; detail: string; main: Action; secondary: Action;
}) {
  return <article className="flex flex-wrap items-center gap-3 border-b border-border py-3">
    <div className="grow"><span className="text-ink-muted">{type}</span><h3 className="font-semibold">{title}</h3><p>{detail}</p></div>
    <ActionButton action={main} kind="primary" /><ActionButton action={secondary} kind="text" />
  </article>;
}
