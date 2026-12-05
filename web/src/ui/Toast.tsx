import { ActionButton, type Action } from './action';

export function Toast({ message, undo, dismiss }: { message: string; undo?: Action; dismiss: Action }) {
  return <div className="flex flex-wrap items-center gap-2 rounded-lg border border-border bg-surface-1 p-3">
    <p role="status" className="grow">{message}</p>
    {undo && <ActionButton action={undo} kind="text" />}
    <ActionButton action={dismiss} />
  </div>;
}
