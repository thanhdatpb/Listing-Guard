import type { ReactNode } from 'react';
import type { Translate } from '../api/client';
import { Tabs } from './Tabs';

export function SidePanelTabs({ label, t, checks, feedback }: {
  label: string; t: Translate;
  checks: { count: number; content: ReactNode }; feedback: { count: number; content: ReactNode };
}) {
  return <aside aria-label={label} className="min-w-0 rounded-lg border border-border bg-surface-1 p-3">
    <Tabs label={label} items={[
      { id: 'checks', label: t('app.ui.check'), ...checks },
      { id: 'feedback', label: t('app.ui.feedback'), ...feedback },
    ]} />
  </aside>;
}
