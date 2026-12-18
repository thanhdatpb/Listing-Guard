import { Circle, Clock, TriangleAlert, Check, PackageCheck, Store } from 'lucide-react';
import type { Translate } from '../api/client';

const statuses = {
  DRAFT: [Circle, 'app.ui.draft', 'bg-surface-0 text-ink'],
  IN_REVIEW: [Clock, 'app.ui.inreview', 'bg-brand-subtle text-brand-text'],
  CHANGES_REQUESTED: [TriangleAlert, 'app.ui.changesrequested', 'bg-warning-subtle text-warning'],
  READY: [Check, 'app.ui.ready', 'bg-success-subtle text-success'],
  EXPORTED: [PackageCheck, 'app.ui.exported', 'bg-success-subtle text-success'],
  LIVE: [Store, 'app.ui.live', 'bg-success-subtle text-success'],
} as const;
export type ListingStatus = keyof typeof statuses;

/** `plain`: the words alone, for a column that already has a coloured pill beside it. */
export function StatusPill({ status, t, plain }: { status: ListingStatus; t: Translate; plain?: boolean }) {
  const [Icon, key, classes] = statuses[status];
  if (plain) return <span>{t(key)}</span>;
  return <span className={`inline-flex items-center gap-2 rounded-full px-3 py-1 ${classes}`}>
    <Icon aria-hidden="true" size={16} />{t(key)}
  </span>;
}
