import { useId, useState } from 'react';
import type { FormEvent } from 'react';
import type { PictureObjects, Translate } from '../api/client';
import { fill } from '../screens/shared';
import { MarkNumber } from './MarkedPicture';
import './picture-objects.css';

type Seen = PictureObjects['objects'][number];

type Answering = { t: Translate; object: Seen; busy: boolean; answer: (answers: Record<string, boolean>) => void };

/** The questions a person answers about one object, with what was answered and by whom. */
export function ObjectQuestions({ t, object, busy, answer }: Answering) {
  const name = useId();
  const [given, setGiven] = useState<Record<string, boolean>>(() => Object.fromEntries(
    object.questions.flatMap(question => typeof question.answer === 'boolean' ? [[question.code, question.answer] as const] : [])));
  const complete = object.questions.every(question => question.code in given);
  const send = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (complete) answer(given);
  };
  const word = (value: boolean) => t(value ? 'app.objects.yes' : 'app.objects.no');

  return <div className="picture-questions">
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
  </div>;
}

/** One object the model reports: its number on the picture, the questions about it and what to change. */
export function SeenObject({ target, ...asked }: Answering & { target?: (number: number) => string }) {
  const { t, object } = asked;
  const number = object.number ?? null;
  return <li className="picture-object" id={number !== null && target ? target(number) : undefined} tabIndex={number !== null && target ? -1 : undefined}>
    <p>{number !== null && <><MarkNumber number={number} level={object.level} /> </>}
      <span className="listing-chip" data-risk={object.level}>{object.levelLabel}</span> <strong>{object.headline}</strong>
      {object.link && <> <a href={object.link} target="_blank" rel="noopener noreferrer">{t('app.objects.logo.link')}</a></>}</p>
    <ObjectQuestions {...asked} />
    {object.level !== 'OK' && <p className="files-note">{t('app.objects.fix')}: {object.fix}</p>}
  </li>;
}

/**
 * The listed objects seen in one picture (ADR-112). The server decides every level and word: the model alone only says an object may be there, the person
 * answers, and a picture that was not looked at says so and is never shown as fine. {@code target} names the element of an object whose number is on the picture.
 */
export function PictureObjectsBlock({ t, seen, busy, answer, again, target }: {
  t: Translate; seen: PictureObjects; busy: boolean; answer: (code: string, answers: Record<string, boolean>) => void; again: () => void;
  target?: (number: number) => string;
}) {
  return <div className="picture-objects">
    <p><strong>{t('app.objects.title')}</strong> <span className="listing-chip" data-risk={seen.level}>{seen.levelLabel}</span></p>
    <p className={seen.status === 'DONE' ? 'files-note' : 'files-warn'}>{seen.note}</p>
    {seen.logoNote && <p className="files-note">{seen.logoNote}</p>}
    {seen.objects.length > 0 && <ul className="picture-object-list">{seen.objects.map(object =>
      <SeenObject key={object.code + (object.answeredAt ?? '')} t={t} object={object} busy={busy} answer={answers => answer(object.code, answers)} target={target} />)}</ul>}
    {seen.canLookAgain && <button type="button" className="btn btn-small" disabled={busy} onClick={again}>{t('app.objects.again')}</button>}
  </div>;
}
