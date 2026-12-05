import type { ReactNode } from 'react';

export function Sample({ name, children }: { name: string; children: ReactNode }) {
  return <section className="grid min-w-0 grid-cols-1 gap-3 rounded-lg border border-border bg-surface-1 p-4">
    <h2 className="text-lg font-semibold">{name}</h2>{children}
  </section>;
}
