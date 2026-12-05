import { TriangleAlert } from 'lucide-react';
import { ActionButton, type Action } from './action';

export function BlockerStrip({ message, action }: { message: string; action: Action }) {
  return <div className="flex flex-wrap items-center gap-3 rounded-lg bg-warning-subtle p-3 text-warning">
    <TriangleAlert size={16} aria-hidden="true" /><p className="grow">{message}</p><ActionButton action={action} />
  </div>;
}
