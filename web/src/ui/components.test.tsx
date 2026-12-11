import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import type { ReactElement } from 'react';
import { useState } from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { axe } from 'vitest-axe';
import { AccountCard } from './AccountCard';
import { AlertStrip } from './AlertStrip';
import { BarChart } from './BarChart';
import { BlockerStrip } from './BlockerStrip';
import { ConfirmDialog } from './ConfirmDialog';
import { DecisionRow } from './DecisionRow';
import { Dialog } from './Dialog';
import { Drawer } from './Drawer';
import { DropZone } from './DropZone';
import { EmptyState } from './EmptyState';
import { ErrorState } from './ErrorState';
import { EvidenceCard } from './EvidenceCard';
import { IndexTable } from './IndexTable';
import { Menu } from './Menu';
import { SidePanelTabs } from './SidePanelTabs';
import { Skeleton } from './Skeleton';
import { StatusPill } from './StatusPill';
import { Tabs } from './Tabs';
import { TemplateField } from './TemplateField';
import { Toast } from './Toast';
import { VariantGrid } from './VariantGrid';
import { ActionButton } from './action';

beforeEach(() => {
  vi.stubGlobal('CSS', { escape: (value: string) => value.replace(/[^a-z0-9_-]/gi, character => `\\${character}`) });
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const t = (key: string) => key;
const action = { label: 'Open', run: vi.fn() };
const close = { label: 'Close', run: vi.fn() };

async function accessible(node: HTMLElement) {
  expect((await axe(node, { rules: { 'color-contrast': { enabled: false } } })).violations).toEqual([]);
}

function enter(element: HTMLElement) {
  element.focus();
  fireEvent.keyDown(element, { key: 'Enter', code: 'Enter' });
  fireEvent.keyUp(element, { key: 'Enter', code: 'Enter' });
  // a browser turns Enter on a native button into a click; react-aria's own buttons (data-rac) handle the key themselves
  if (!element.hasAttribute('data-rac')) fireEvent.click(element);
}

const examples: [string, ReactElement, string, string?][] = [
  ['ActionButton', <ActionButton action={action} />, 'Open', 'Open'],
  ['AccountCard', <AccountCard name="Demo One" marketplace="Amazon" brand="Demo" template="A" included action={action} t={t}/>, 'Demo One', 'Open'],
  ['AlertStrip', <AlertStrip title="Urgent" detail="Trademark" action={action}/>, 'Urgent', 'Open'],
  ['BlockerStrip', <BlockerStrip message="2 tasks left" action={action}/>, '2 tasks left', 'Open'],
  ['DecisionRow', <DecisionRow type="Review" title="Listing One" detail="Demo" main={action} secondary={close}/>, 'Listing One', 'Open'],
  ['EmptyState', <EmptyState title="No listings" detail="Add one" action={action}/>, 'No listings', 'Open'],
  ['ErrorState', <ErrorState title="Failed" detail="Try again" requestId="demo-1" requestLabel="Request" retry={action}/>, 'demo-1', 'Open'],
  ['EvidenceCard', <EvidenceCard evidence={{ title: 'Sample finding', severity: 'urgent', explanation: 'Review the title.',
    owner: 'Demo', niceClass: '25', issued: '2026-11-01', serial: '00000001' }} t={t} actions={[action]} onReport={close.run}/>, 'Sample finding', 'Open'],
  ['StatusPill', <StatusPill status="DRAFT" t={t}/>, 'app.ui.draft'],
  ['BarChart', <BarChart title="Projects" categoryLabel="Project" valueLabel="Listings" data={[{label: 'Cobalt', value: 3}]}/>, 'Cobalt'],
];

test.each(examples)('%s renders and has no axe violations', async (_name, example, text, button) => {
  const { container } = render(example);
  expect(screen.getByText(text)).toBeTruthy();
  if (button) {
    action.run.mockClear();
    enter(screen.getByRole('button', { name: button }));
    expect(action.run).toHaveBeenCalledOnce();
  }
  await accessible(container);
});

test('Skeleton announces loading', async () => {
  const { container } = render(<Skeleton label="Loading"/>);
  expect(screen.getByRole('status', { name: 'Loading' })).toBeTruthy();
  await accessible(container);
});

test('Toast announces changes and supports undo using Enter', async () => {
  const undo = vi.fn();
  const { container } = render(<Toast message="Saved" undo={{ label: 'Undo', run: undo }} dismiss={close}/>);
  expect(screen.getByRole('status').textContent).toBe('Saved');
  enter(screen.getByRole('button', { name: 'Undo' }));
  expect(undo).toHaveBeenCalledOnce();
  await accessible(container);
});

test.each([
  ['Tabs', <Tabs label="Listings" items={[{ id: 'a', label: 'Draft', content: 'Drafts' }, { id: 'b', label: 'Live', count: 1, content: 'Published' }]}/>, 'Draft', 'Published'],
  ['SidePanelTabs', <SidePanelTabs label="Listing" t={t} checks={{ count: 2, content: 'Findings' }} feedback={{ count: 1, content: 'Comments' }}/>, 'app.ui.check (2)', 'Comments'],
] as const)('%s moves between tabs by keyboard', async (_name, example, first, content) => {
  const { container } = render(example);
  const tab = screen.getByRole('tab', { name: first });
  tab.focus();
  fireEvent.keyDown(tab, { key: 'ArrowRight', code: 'ArrowRight' });
  expect(screen.getByRole('tabpanel').textContent).toBe(content);
  await accessible(container);
});

test.each([['Dialog', Dialog], ['Drawer', Drawer]] as const)('%s opens by keyboard and Escape closes it', async (_name, Overlay) => {
  render(<Overlay trigger="Show" title="Details" close="Close">Demo content</Overlay>);
  const trigger = screen.getByRole('button', { name: 'Show' });
  enter(trigger);
  const dialog = await screen.findByRole('dialog', { name: 'Details' });
  await accessible(dialog);
  fireEvent.keyDown(screen.getByRole('button', { name: 'Close' }), { key: 'Escape', code: 'Escape' });
  expect(screen.queryByRole('dialog')).toBeNull();
});

test('Menu opens and activates a command by keyboard', async () => {
  const run = vi.fn();
  render(<Menu label="Actions" actions={[{ label: 'Open', run }]}/>);
  enter(screen.getByRole('button', { name: 'Actions' }));
  const menu = await screen.findByRole('menu');
  await accessible(menu);
  enter(screen.getByRole('menuitem', { name: 'Open' }));
  expect(run).toHaveBeenCalledOnce();
});

test('DropZone uses a real file input for its keyboard trigger and reports file drops', async () => {
  const files = vi.fn();
  const { container } = render(<DropZone label="Drop a file" browse="Choose file" onFiles={files}/>);
  const input = container.querySelector<HTMLInputElement>('input[type=file]')!;
  const click = vi.spyOn(input, 'click');
  enter(screen.getByRole('button', { name: 'Choose file' }));
  expect(click).toHaveBeenCalledOnce();
  const file = new File(['demo'], 'test.tsv');
  fireEvent.drop(screen.getByText('Drop a file'), { dataTransfer: { files: [file] } });
  expect(files).toHaveBeenCalledWith([file]);
  await accessible(container);
});

test('IndexTable keyboard selection, row navigation and server pagination', async () => {
  const toggle = vi.fn();
  const page = vi.fn();
  const open = vi.fn();
  const { container } = render(<IndexTable label="Listing" statuses={[{ id: 'all', label: 'All', count: 2 }]} status="all"
    onStatus={vi.fn()} filters={<div>Filters</div>} rows={[
      { id: 'one', title: 'One', subtitle: 'Demo 1', action: { label: 'Open', run: open } },
      { id: 'two', title: 'Two', subtitle: 'Demo 2', action: { label: 'Open', run: open } },
    ]} selected={new Set(['one'])} onToggle={toggle} bulkActions={[action]}
    page={{ index: 0, count: 2, onChange: page }} empty={<p>Empty</p>}
    text={{ select: 'Select', selected: count => `${count} selected`, attention: 'Attention', actions: 'Actions',
      previous: 'Previous', next: 'Next', loading: 'Loading' }}/>);
  const first = screen.getByRole('button', { name: 'Open One' });
  first.focus();
  fireEvent.keyDown(first, { key: 'x' });
  expect(toggle).toHaveBeenCalledWith('one');
  fireEvent.keyDown(first, { key: 'j' });
  const second = screen.getByRole('button', { name: 'Open Two' });
  expect(document.activeElement).toBe(second);
  enter(second);
  expect(open).toHaveBeenCalledOnce();
  enter(screen.getByRole('button', { name: 'Next' }));
  expect(page).toHaveBeenCalledWith(1);
  await accessible(container);
});

test('VariantGrid renders highlights, moves by arrow and sends edits and pasted cells', async () => {
  const submit = vi.fn();
  const { container } = render(<VariantGrid label="Variants" overrideLabel="Override" columns={[{ id: 'color', label: 'Color' }]}
    rows={[{ sku: 'A', cells: { color: { value: 'Deep blue', highlights: [{ start: 5, end: 9 }] } } },
      { sku: 'B', cells: { color: { value: 'Sand', override: true } } }]} onEdits={submit}/>);
  expect(container.querySelector('mark')?.textContent).toBe('blue');
  const a = screen.getByRole('button', { name: /A · Color/ });
  const b = screen.getByRole('button', { name: /B · Color/ });
  a.focus();
  fireEvent.keyDown(a, { key: 'ArrowDown' });
  expect(document.activeElement).toBe(b);
  enter(b);
  const input = screen.getByRole('textbox', { name: 'B · Color' });
  fireEvent.change(input, { target: { value: 'Teal' } });
  fireEvent.keyDown(input, { key: 'Enter' });
  expect(submit).toHaveBeenCalledWith([{ sku: 'B', column: 'color', value: 'Teal' }]);
  fireEvent.paste(a, { clipboardData: { getData: () => '"Deep\tblue"\r\nSand\r\n'  } });
  expect(submit).toHaveBeenCalledWith([{ sku: 'A', column: 'color', value: 'Deep\tblue' }, { sku: 'B', column: 'color', value: 'Sand' }]);
  await accessible(container);
});

test('TemplateField shows variable labels and counts the longest title', async () => {
  function Example() {
    const [value, setValue] = useState('Studio {Color}');
    return <TemplateField label="Template" value={value} onChange={setValue} columns={['Color']}
      samples={[{ Color: 'Blue' }, { Color: 'Cobalt' }]} countLabel={count => `Longest: ${count}`}/>;
  }
  const { container } = render(<Example />);
  expect(screen.getByText('{Color}')).toBeTruthy();
  expect(screen.getByText('Longest: 13')).toBeTruthy();
  const input = screen.getByRole('combobox', { name: 'Template' });
  input.focus();
  fireEvent.change(input, { target: { value: 'Studio {' } });
  await screen.findByRole('option', { name: 'Color' });
  fireEvent.keyDown(input, { key: 'ArrowDown' });
  fireEvent.keyDown(input, { key: 'Enter' });
  expect((input as HTMLInputElement).value).toBe('Studio {Color}');
  await accessible(container);
});

test('the confirmation starts on cancel, answers each button and Escape, and gives the focus back', async () => {
  const yes = vi.fn();
  const no = vi.fn();
  function Ask() {
    const [open, setOpen] = useState(false);
    return <>
      <button type="button" onClick={() => setOpen(true)}>Delete</button>
      {open && <ConfirmDialog title="Delete 2?" detail="No undo." confirm="Yes" cancel="No" danger
        onConfirm={() => { yes(); setOpen(false); }} onCancel={() => { no(); setOpen(false); }} />}
    </>;
  }
  const { container } = render(<Ask />);
  const trigger = screen.getByRole('button', { name: 'Delete' });
  trigger.focus();
  fireEvent.click(trigger);
  expect(document.activeElement?.textContent).toBe('No');
  await accessible(container);
  fireEvent(screen.getByRole('dialog', { hidden: true }), new Event('cancel', { cancelable: true }));
  expect(no).toHaveBeenCalledTimes(1);
  expect(document.activeElement).toBe(trigger);
  fireEvent.click(trigger);
  fireEvent.click(screen.getByRole('button', { name: 'Yes', hidden: true }));
  expect(yes).toHaveBeenCalledTimes(1);
});
