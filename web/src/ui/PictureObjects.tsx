import { useId, useState } from 'react';
import type { FormEvent } from 'react';
import type { PictureObjects, Translate } from '../api/client';
import { fill } from '../screens/shared';
import './picture-objects.css';

type Seen = PictureObjects['objects'][number];

/** One object the model reports: the questions a person answers about it, who answered, and what to change. */
function SeenObject({ t, object, busy, answer }: { t: Translate; object: Seen; busy: boolean; answer: (answers: Record<string, boolean>) => void }) {
  const name = useId();
  const [given, setGiven] = useState<Record<string, boolean>>(() => Object.fromEntries(
    object.questions.flatMap(question => typeof question.answer === 'boolean' ? [[question.code, question.answer] as const] : [])));
  const complete = object.questions.every(question => question.code in given);
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (complete) answer(given);
  };
  const word = (value: boolean) => t(value ? 'app.objects.yes' : 'app.objects.no');

  return <li className="picture-object">
    <p><span className="listing-chip" data-risk={object.level}>{object.levelLabel}</span> <strong>{object.headline}</strong>
      {object.link && <> <a href={object.link} target="_blank" rel="noopener noreferrer">{t('app.objects.logo.link')}</a></>}</p>
    {object.canAnswer ? <form onSubmit={send}>
      {object.questions.map(question => <fieldset key={question.code} className="picture-question">
        <legend>{question.text}</legend>
        {[true, false].map(value => <label key={String(value)}>
          <input type="radio" name={name + question.code} checked={given[question.code] === value}
            onChange={() => setGiven(before => ({ ...before, [question.code]: value }))} /> {word(value)}</label>)}
      </fieldset>)}
      <button type="submit" className="btn btn-small" disabled={busy || !complete}>{t('app.objects.save')}</button>
    </form> : <ul className="picture-answers">{object.questions.map(question => <li key={question.code}>{question.text}
      {typeof question.answer === 'boolean' && <> <strong>{word(question.answer)}</strong></>}</li>)}</ul>}
    {object.answered && <p className="files-note">{fill(t('app.objects.answered'), object.answeredBy ?? '—', object.answeredAt ?? '—')}</p>}
    {object.level !== 'OK' && <p className="files-note">{t('app.objects.fix')}: {object.fix}</p>}
  </li>;
}

/**
 * The listed objects seen in one picture (ADR-112). The server decides every level and word: the model alone only says an object may be there, the person
 * answers, and a picture that was not looked at says so and is never shown as fine.
 */
export function PictureObjectsBlock({ t, seen, busy, answer, again }: {
  t: Translate; seen: PictureObjects; busy: boolean; answer: (code: string, answers: Record<string, boolean>) => void; again: () => void;
}) {
  return <div className="picture-objects">
    <p><strong>{t('app.objects.title')}</strong> <span className="listing-chip" data-risk={seen.level}>{seen.levelLabel}</span></p>
    <p className={seen.status === 'DONE' ? 'files-note' : 'files-warn'}>{seen.note}</p>
    {seen.logoNote && <p className="files-note">{seen.logoNote}</p>}
    {seen.objects.length > 0 && <ul className="picture-object-list">{seen.objects.map(object =>
      <SeenObject key={object.code + (object.answeredAt ?? '')} t={t} object={object} busy={busy} answer={answers => answer(object.code, answers)} />)}</ul>}
    {seen.canLookAgain && <button type="button" className="btn btn-small" disabled={busy} onClick={again}>{t('app.objects.again')}</button>}
  </div>;
}
