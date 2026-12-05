import type { Translate } from '../api/client';
import { ActionButton, type Action } from './action';

type Evidence = {
  title: string; severity: 'urgent' | 'inspect'; explanation: string;
  owner: string; niceClass: string; issued: string; serial: string;
};

export function EvidenceCard({ evidence, t, actions, onReport }: {
  evidence: Evidence; t: Translate; actions: readonly Action[]; onReport: () => void;
}) {
  return <article className="grid gap-3 rounded-lg border border-border bg-surface-1 p-4">
    <h3 className="font-semibold">{evidence.title}</h3>
    <p className={evidence.severity === 'urgent' ? 'text-danger' : 'text-warning'}>
      {t(evidence.severity === 'urgent' ? 'app.ui.urgent' : 'app.ui.inspect')}
    </p>
    <p>{evidence.explanation}</p>
    <dl className="grid grid-cols-2 gap-2 break-words">
      <dt>{t('app.ui.owner')}</dt><dd>{evidence.owner}</dd>
      <dt>{t('app.ui.niceclass')}</dt><dd>{evidence.niceClass}</dd>
      <dt>{t('app.ui.issued')}</dt><dd>{evidence.issued}</dd>
      <dt>{t('app.ui.serial')}</dt>
      <dd><a className="text-brand-text underline" href={`https://tsdr.uspto.gov/#caseNumber=${encodeURIComponent(evidence.serial)}&caseSearchType=US_APPLICATION&caseType=DEFAULT&searchType=statusSearch`}>{evidence.serial} · USPTO</a></dd>
    </dl>
    <div className="flex flex-wrap gap-2">
      {actions.slice(0, 2).map(action => <ActionButton key={action.label} action={action} />)}
      <ActionButton kind="text" action={{ label: t('app.ui.dismissfinding'), run: onReport }} />
    </div>
  </article>;
}
