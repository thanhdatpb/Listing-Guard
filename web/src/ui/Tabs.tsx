import { useId, useRef, useState } from 'react';
import type { KeyboardEvent, ReactNode } from 'react';
import { number } from './number';

export type TabItem = { id: string; label: string; count?: number; content: ReactNode };

/**
 * Tabs with the keyboard of the ARIA pattern: Left and Right (Home and End) move the focus and select, only the selected tab is in the Tab order.
 * Native elements, so the first screen stays small (ADR-083); only the selected panel is in the page.
 */
export function Tabs({ label, items, selected, onSelect, end }: {
  label: string; items: readonly TabItem[]; selected?: string; onSelect?: (id: string) => void;
  /** What stands at the right end of the row of tabs, such as a download of what the tabs show. */
  end?: ReactNode;
}) {
  const base = useId();
  const [own, setOwn] = useState(items[0]?.id);
  const current = items.some(item => item.id === (selected ?? own)) ? (selected ?? own) : items[0]?.id;
  const tabs = useRef(new Map<string, HTMLButtonElement>());
  const choose = (id: string) => {
    setOwn(id);
    onSelect?.(id);
    tabs.current.get(id)?.focus();
  };
  const move = (event: KeyboardEvent, index: number) => {
    const last = items.length - 1;
    const target = event.key === 'ArrowRight' ? (index === last ? 0 : index + 1)
      : event.key === 'ArrowLeft' ? (index === 0 ? last : index - 1)
        : event.key === 'Home' ? 0 : event.key === 'End' ? last : -1;
    if (target < 0) return;
    event.preventDefault();
    choose(items[target].id);
  };
  const panel = items.find(item => item.id === current);
  const list = <div role="tablist" aria-label={label} className="tabs">
    {items.map((item, index) => {
      const on = item.id === current;
      return <button key={item.id} type="button" role="tab" id={`${base}-t-${item.id}`} aria-selected={on} aria-controls={on ? `${base}-p` : undefined}
        tabIndex={on ? 0 : -1} data-selected={on || undefined} ref={node => {
          if (node) tabs.current.set(item.id, node); else tabs.current.delete(item.id);
        }} onClick={() => choose(item.id)} onKeyDown={event => move(event, index)}
        className="tab">
        {item.label}{item.count !== undefined && <> <span className="tab-count">{number(item.count)}</span></>}
      </button>;
    })}
  </div>;
  return <div>
    {end ? <div className="tabs-row">{list}{end}</div> : list}
    {panel && <div role="tabpanel" id={`${base}-p`} aria-labelledby={`${base}-t-${panel.id}`} className="pt-3">{panel.content}</div>}
  </div>;
}
