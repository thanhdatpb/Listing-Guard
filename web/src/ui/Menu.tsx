import { Button, Menu as AriaMenu, MenuItem, MenuTrigger, Popover } from 'react-aria-components';
import type { Action } from './action';

export function Menu({ label, actions }: { label: string; actions: readonly Action[] }) {
  return <MenuTrigger>
    <Button className="rounded-md border border-border px-3 py-2">{label}</Button>
    <Popover className="rounded-md border border-border bg-surface-1 p-1 text-ink">
      <AriaMenu>{actions.map(action => <MenuItem key={action.label} onAction={action.run}
        className="cursor-pointer rounded px-3 py-2 data-[focused]:bg-brand-subtle">{action.label}</MenuItem>)}</AriaMenu>
    </Popover>
  </MenuTrigger>;
}
