import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import type { CopilotAnswer, CopilotPanel, CopilotSuggestion, Translate } from '../../api/client';
import { fill, get, post } from '../shared';
import './copilot.css';

/**
 * The Copilot of one row (ADR-149): ready questions, answered by the server from the stored check of the row and from reviewed knowledge. Nothing is asked
 * before the person opens it, and nothing here changes the listing. The page keys it by the version of the row, so an answer never outlives the text it
 * spoke of.
 */
export default function Copilot({ id, rowId, sku, version, csrf, t, dirty }: {
  id: string; rowId: string; sku: string; version: number; csrf: string; t: Translate; dirty: boolean;
}) {
  const [open, setOpen] = useState(false);
  const path = `/listings/${encodeURIComponent(id)}/copilot/${rowId}`;
  const panel = useQuery<CopilotPanel>({
    queryKey: ['copilot', id, rowId, version], queryFn: ({ signal }) => get<CopilotPanel>(path, signal), enabled: open, retry: false, refetchOnWindowFocus: false,
  });
  const ask = useMutation({ mutationFn: (question: CopilotSuggestion) => post<CopilotAnswer>(path, { action: question.action, topic: question.topic }, csrf) });

  if (!open) {
    return <div className="copilot">
      <button type="button" className="btn btn-small" aria-expanded="false" aria-label={`${t('app.copilot.open')}: ${sku}`} onClick={() => setOpen(true)}>{t('app.copilot.open')}</button>
    </div>;
  }
  const questions = panel.data?.questions ?? [];
  const group = (title: string, items: CopilotSuggestion[]) => items.length > 0 && <div className="copilot-questions" role="group" aria-label={title}>
    <p className="files-note">{title}</p>
    <div className="files-actions">{items.map(question => <button key={question.action + (question.topic ?? '')} type="button" className="btn btn-small" disabled={ask.isPending}
      aria-pressed={ask.variables?.action === question.action && ask.variables.topic === question.topic} onClick={() => ask.mutate(question)}>{question.label}</button>)}</div>
  </div>;
  return <section className="copilot" aria-label={`${t('app.copilot.title')}: ${sku}`}>
    <div className="copilot-head">
      <h3>{t('app.copilot.title')}</h3>
      <button type="button" className="btn btn-small btn-quiet" aria-expanded="true" onClick={() => { setOpen(false); ask.reset(); }}>{t('app.copilot.close')}</button>
    </div>
    <p className="files-note">{t('app.copilot.intro')}</p>
    {dirty && <p className="files-warn">{t('app.copilot.unsaved')}</p>}
    {panel.isFetching && !panel.data && <p className="files-note" role="status">{t('app.copilot.loading')}</p>}
    {panel.isError && <p className="files-error" role="alert">{t('app.copilot.failed')} <button type="button" className="btn btn-small" onClick={() => { void panel.refetch(); }}>{t('app.copilot.retry')}</button></p>}
    {panel.data && <>
      <p className="files-note"><RiskLine risk={panel.data.risk} t={t} /> {panel.data.checkedAt && fill(t('app.copilot.checked'), panel.data.checkedAt)}</p>
      {group(t('app.copilot.questions'), questions.filter(question => question.action !== 'POLICY_QUESTION'))}
      {group(t('app.copilot.policyquestions'), questions.filter(question => question.action === 'POLICY_QUESTION'))}
    </>}
    <div aria-live="polite">
      {ask.isPending && <p className="files-note" role="status">{t('app.copilot.loading')}</p>}
      {ask.isError && <p className="files-error" role="alert">{t('app.copilot.failed')} <button type="button" className="btn btn-small" onClick={() => ask.mutate(ask.variables)}>{t('app.copilot.retry')}</button></p>}
      {ask.data && <Answer answer={ask.data} rowId={rowId} t={t} />}
    </div>
    {!ask.data && panel.data && <p className="files-note">{panel.data.disclaimer}</p>}
  </section>;
}

/** The label of the stored check, as the page words it. */
function RiskLine({ risk, t }: { risk: CopilotPanel['risk']; t: Translate }) {
  return <>{t('app.copilot.head.risk')}: <span className="listing-chip" data-risk={risk.code}>{risk.label}</span></>;
}

function Lines({ title, lines }: { title: string; lines: string[] }) {
  if (lines.length === 0) return null;
  return <div><h4>{title}</h4><ul>{lines.map((line, index) => <li key={index}>{line}</li>)}</ul></div>;
}

/** One answer: what was found, what it rests on, what is missing or not certain, and what the person can do. Every sentence comes from the server. */
function Answer({ answer, rowId, t }: { answer: CopilotAnswer; rowId: string; t: Translate }) {
  const anchor = (reference: string) => `copilot-${rowId}-${reference}`;
  const jump = (reference: string) => {
    const item = document.getElementById(anchor(reference));
    item?.focus();
    item?.scrollIntoView?.({ block: 'nearest' });
  };
  const fallback = answer.ai === 'FALLBACK';
  return <div className="copilot-answer">
    <p><RiskLine risk={answer.risk} t={t} /></p>
    {answer.note && <p className={answer.state === 'UNAVAILABLE' || answer.state === 'CHANGED' ? 'files-warn' : 'files-note'}>{answer.note}</p>}
    {fallback && <p className="files-warn">{answer.aiNote}</p>}
    {answer.sections.map((section, index) => <div key={index}>
      <h4>{section.title}</h4>
      <ul>{section.lines.map((line, at) => <li key={at}>{line}</li>)}</ul>
      {section.references.length > 0 && <p className="copilot-refs">{section.references.map(reference => <button key={reference} type="button" className="copilot-ref"
        aria-label={`${t('app.copilot.head.evidence')} ${reference}`} onClick={() => jump(reference)}>{reference}</button>)}</p>}
    </div>)}
    {answer.rewrites.length > 0 && <div><h4>{t('app.copilot.head.rewrites')}</h4>
      {answer.rewrites.map((rewrite, index) => <div key={index} className="copilot-option">
        <p><strong>{fill(t('app.copilot.option'), index + 1)}</strong></p>
        {rewrite.title && <p>{rewrite.title}</p>}
        {rewrite.tags.length > 0 && <ul>{rewrite.tags.map(tag => <li key={tag.from}>{tag.from} → {tag.to}</li>)}</ul>}
        {rewrite.newWords.length > 0 && <p className="files-note">{fill(t('app.copilot.newwords'), rewrite.newWords.join(', '))}</p>}
      </div>)}
    </div>}
    {answer.evidence.length > 0 && <div><h4>{t('app.copilot.head.evidence')}</h4>
      <ul className="copilot-evidence">{answer.evidence.map(item => <li key={item.id} id={anchor(item.id)} tabIndex={-1}>
        <strong>{item.id}</strong> {item.label}
        {item.url && <> <a href={item.url} target="_blank" rel="noopener noreferrer" aria-label={`${t('app.copilot.opensource')}: ${item.id}`}>{t('app.copilot.opensource')}</a></>}
      </li>)}</ul>
    </div>}
    <Lines title={t('app.copilot.head.missing')} lines={answer.missingEvidence} />
    <Lines title={t('app.copilot.head.uncertain')} lines={answer.uncertainty} />
    <Lines title={t('app.copilot.head.next')} lines={answer.nextActions} />
    {!fallback && <p className="files-note">{answer.aiNote}</p>}
    <p className="files-note">{answer.disclaimer}</p>
  </div>;
}
