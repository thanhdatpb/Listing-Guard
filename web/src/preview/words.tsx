import { createContext, useContext } from 'react';
import type { ListingPreview } from '../api/client';

/*
 * What the ported components need and the Studio does not have (ADR-121): the words of Listing Guard, the marks of the check, the way to say that a value is missing
 * and a price that is drawn as it was written.
 */
export type PreviewMark = ListingPreview['marks'][number];

type Words = { labels: ListingPreview['labels']; marks: PreviewMark[]; messages: Record<number, string>; focus: number | null };

const Context = createContext<Words | null>(null);
export const PreviewWords = Context.Provider;

export function useWords(): Words {
  const words = useContext(Context);
  if (!words) throw new Error('The preview is drawn without its words');
  return words;
}

/** Puts a value in the place {0} of a word. */
export const put = (word: string, value: string | number) => word.replace('{0}', String(value));

/** Says that the listing does not have a value: never a sample in its place. */
export const Missing = () => <span data-missing="" className="font-normal italic text-[#565959]">{useWords().labels.missing}</span>;

type Piece = { text: string; marks: PreviewMark[] };

/** The text from `from` to `to` cut where a mark starts or ends. Every offset counts UTF-16 units of the whole text, as the server does. */
export function pieces(text: string, marks: PreviewMark[], from = 0, to = text.length): Piece[] {
  const here = marks.filter(mark => mark.start < to && mark.end > from);
  const cuts = [...new Set([from, to, ...here.flatMap(mark => [Math.max(from, mark.start), Math.min(to, mark.end)])])].sort((a, b) => a - b);
  return cuts.slice(0, -1).map((start, at) => ({
    text: text.slice(start, cuts[at + 1]),
    marks: here.filter(mark => mark.start <= start && mark.end >= cuts[at + 1]),
  }));
}

type MarkedProps = { field: PreviewMark['field']; index?: number; text: string; from?: number; to?: number };

/** A text of the listing with the places of its issues marked; `from` and `to` draw a part of it. */
export function Marked({ field, index = 0, text, from, to }: MarkedProps) {
  const { marks, messages, focus } = useWords();
  const mine = marks.filter(mark => mark.field === field && mark.index === index);
  return pieces(text, mine, from, to).map((piece, at) => piece.marks.length === 0 ? piece.text : (
    <mark
      key={at}
      className="preview-mark"
      data-issues={piece.marks.map(mark => mark.issue).join(' ')}
      data-level={piece.marks.some(mark => mark.level === 'FIX') ? 'FIX' : 'WATCH'}
      data-focus={piece.marks.some(mark => mark.issue === focus) || undefined}
      title={piece.marks.map(mark => messages[mark.issue]).join('\n')}
    >
      {piece.text}
    </mark>
  ));
}

/** A price written as a plain number, in whole and cents; null for any other text, which is then drawn as it is. */
export function priceParts(price: string): { whole: string; cents: string } | null {
  const match = /^\$?\s*(\d{1,9})(?:\.(\d{1,2}))?$/.exec(price.trim());
  return match ? { whole: String(Number(match[1])), cents: (match[2] ?? '').padEnd(2, '0') } : null;
}

type PriceProps = { price: string | null; mark: string; whole: string; dot?: boolean };

/** The price of the Studio, with its classes; the text of the listing when it is not a plain number, and the word for a missing value without one. */
export function Price({ price, mark, whole, dot = false }: PriceProps) {
  if (!price) return <Missing />;
  const parts = priceParts(price);
  if (!parts) return <span className={whole}>{price}</span>;
  return (
    <>
      <span className={`${mark} mr-px`}>$</span>
      <span className={whole}>{parts.whole}</span>
      <span className={`${mark} ml-px`}>{dot && '.'}{parts.cents}</span>
    </>
  );
}
