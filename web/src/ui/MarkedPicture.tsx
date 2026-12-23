import { useState } from 'react';
import type { ReactNode } from 'react';
import type { PictureMark } from '../api/client';
import './marked-picture.css';

/** Worst first: a place with several numbers is drawn in the colour of the worst of them. */
const RISKS = ['FIX', 'WATCH', 'OK'];

/** The marks of one picture, place by place: two things found in the same line of a design share its frame. */
function places(marks: readonly PictureMark[]) {
  const found = new Map<string, PictureMark[]>();
  for (const mark of marks) {
    const key = [mark.left, mark.top, mark.right, mark.bottom].join();
    found.set(key, [...found.get(key) ?? [], mark]);
  }
  return [...found.entries()];
}

/** The number of a thing found, as it stands on the picture and beside the words about it. */
export function MarkNumber({ number, level }: { number: number; level: string }) {
  return <span className="mark-number" data-risk={level}>{number}</span>;
}

/**
 * A picture with a numbered frame at every place where something was found (ADR-123). The server says where, in pixels of the upright picture; the frames are drawn in
 * parts of the whole, so they stay in place at any size. A number is a link to the words with the same number, whose element {@code target} names.
 */
export function MarkedPicture({ src, alt, width, height, marks, target, lazy = false, around }: {
  src: string; alt: string; width: number; height: number; marks: readonly PictureMark[]; target: (number: number) => string; lazy?: boolean;
  /** What stands around the picture alone, such as a link to its full size: the numbers are links of their own and stay outside of it. */
  around?: (picture: ReactNode) => ReactNode;
}) {
  // the browser turns a photo upright by itself, so its own size is the one the places were measured in
  const [size, setSize] = useState({ width, height });
  const picture = <img src={src} alt={alt} width={width} height={height} loading={lazy ? 'lazy' : undefined} onLoad={event => {
    const { naturalWidth, naturalHeight } = event.currentTarget;
    if (naturalWidth > 0 && naturalHeight > 0) setSize({ width: naturalWidth, height: naturalHeight });
  }} />;
  const part = (value: number, of: number) => Math.min(100, Math.max(0, value / of * 100));
  return <div className="marked-picture">
    {around ? around(picture) : picture}
    {places(marks).map(([key, here]) => {
      const { left, top, right, bottom } = here[0];
      const level = RISKS.find(risk => here.some(mark => mark.level === risk)) ?? 'WATCH';
      const x = part(left, size.width);
      const y = part(top, size.height);
      return <span key={key} className="marked-place" data-risk={level}
        style={{ left: x + '%', top: y + '%', width: part(right, size.width) - x + '%', height: part(bottom, size.height) - y + '%' }}>
        <span className="marked-numbers">{here.map(mark => <a key={mark.number} className="mark-number" data-risk={mark.level} href={'#' + target(mark.number)} aria-label={mark.label}
          onClick={event => {
            // the words are shown and read from there on; the address and the way back stay as they are
            const words = document.getElementById(target(mark.number));
            if (!words) return;
            event.preventDefault();
            words.focus();
          }}>{mark.number}</a>)}</span>
      </span>;
    })}
  </div>;
}
