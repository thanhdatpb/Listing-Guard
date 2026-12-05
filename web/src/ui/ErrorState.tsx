import { ActionButton, type Action } from './action';

export function ErrorState({ title, detail, requestId, requestLabel, retry }: {
  title: string; detail: string; requestId?: string; requestLabel: string; retry?: Action;
}) {
  return <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4">
    <div role="alert">
      <h3 className="font-semibold text-danger">{title}</h3><p>{detail}</p>
      {requestId && <p className="break-all">{requestLabel} <code>{requestId}</code></p>}
    </div>
    {retry && <ActionButton action={retry} />}
  </section>;
}
