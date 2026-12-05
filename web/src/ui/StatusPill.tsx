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

export function StatusPill({ status, t }: { status: ListingStatus; t: Translate }) {
  const [Icon, key, classes] = statuses[status];
  return <span className={`inline-flex items-center gap-2 rounded-full px-3 py-1 ${classes}`}>
    <Icon aria-hidden="true" size={16} />{t(key)}
  </span>;
}
