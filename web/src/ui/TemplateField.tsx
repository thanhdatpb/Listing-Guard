import { useContext, useEffect, useRef, useState } from 'react';
import { Button, Input, Label, ListBox, ListBoxItem, Popover, ComboBox, ComboBoxStateContext } from 'react-aria-components';

export function TemplateField({ label, value, onChange, columns, samples, countLabel }: {
  label: string; value: string; onChange: (value: string) => void; columns: string[];
  samples: readonly Record<string, string>[]; countLabel: (count: number) => string;
}) {
  const input = useRef<HTMLInputElement>(null);
  const [insertion, setInsertion] = useState<number>();
  const candidates = insertion === undefined ? [] : columns.filter(column => column.toLocaleLowerCase()
    .startsWith(value.slice(insertion + 1, input.current?.selectionStart ?? value.length).toLocaleLowerCase()));
  const longest = (samples.length ? samples : [{}]).reduce((max, sample) => {
    const title = value.replace(/\{([^{}]+)\}/g, (token, key: string) => sample[key] ?? token);
    return Math.max(max, Array.from(title).length);
  }, 0);

  function insert(column: string) {
    const start = insertion ?? input.current?.selectionStart ?? value.length;
    const end = input.current?.selectionEnd ?? start;
    const token = `{${column}}`;
    onChange(value.slice(0, start) + token + value.slice(end));
    setInsertion(undefined);
    requestAnimationFrame(() => input.current?.setSelectionRange(start + token.length, start + token.length));
  }

  return <div className="grid gap-2">
    <ComboBox inputValue={value} items={candidates.map(column => ({ id: column, name: column }))}
      menuTrigger="input" allowsCustomValue selectedKey={null}
      onInputChange={next => {
        const caret = input.current?.selectionStart ?? next.length;
        const prefix = next.slice(0, caret);
        const open = /\{[^{}]*$/.exec(prefix);
        setInsertion(open?.index);
        onChange(next);
      }}
      onSelectionChange={key => { if (key !== null) insert(String(key)); }}>
      <div className="grid gap-2">
        <Label>{label}</Label>
        <Input ref={input} className="w-full rounded-md border border-border bg-surface-1 p-2" />
        <Button aria-label={label} className="sr-only" />
        <VariableOptions query={candidates.length === 0 ? undefined : value} />
      </div>
    </ComboBox>
    <div aria-hidden="true" className="flex flex-wrap gap-1 whitespace-pre-wrap">
      {value.split(/(\{[^{}]+\})/).map((part, index) => part.startsWith('{') && part.endsWith('}')
        ? <span className="rounded bg-brand-subtle px-1 text-brand-text" key={index}>{part}</span> : part)}
    </div>
    <output aria-live="polite">{countLabel(longest)}</output>
  </div>;
}

function VariableOptions({ query }: { query?: string }) {
  const state = useContext(ComboBoxStateContext);
  const openedFor = useRef<string>(undefined);
  useEffect(() => {
    if (query === undefined) {
      openedFor.current = undefined;
    } else if (state && openedFor.current !== query) {
      openedFor.current = query;
      if (!state.isOpen) state.open(null, 'manual');
    }
  }, [query, state]);
  return <Popover className="rounded-md border border-border bg-surface-1 p-1 text-ink">
    <ListBox<{ id: string; name: string }>>{item => <ListBoxItem id={item.id} className="rounded px-3 py-2 data-[focused]:bg-brand-subtle">{item.name}</ListBoxItem>}</ListBox>
  </Popover>;
}
