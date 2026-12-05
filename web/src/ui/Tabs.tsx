import type { ReactNode } from 'react';
import { Tabs as AriaTabs, TabList, Tab, TabPanel } from 'react-aria-components';

export type TabItem = { id: string; label: string; count?: number; content: ReactNode };

export function Tabs({ label, items, selected, onSelect }: {
  label: string; items: readonly TabItem[]; selected?: string; onSelect?: (id: string) => void;
}) {
  return <AriaTabs selectedKey={selected} onSelectionChange={onSelect && (key => onSelect(String(key)))}>
    <TabList aria-label={label} className="flex flex-wrap gap-2 border-b border-border">
      {items.map(item => <Tab key={item.id} id={item.id} className="cursor-pointer px-3 py-2 data-[selected]:bg-brand-subtle data-[selected]:text-brand-text">
        {item.label}{item.count !== undefined && <> ({item.count})</>}
      </Tab>)}
    </TabList>
    {items.map(item => <TabPanel key={item.id} id={item.id} className="pt-3">{item.content}</TabPanel>)}
  </AriaTabs>;
}
