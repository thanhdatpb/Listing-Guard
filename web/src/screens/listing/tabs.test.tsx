import { cleanup, render, screen } from '@testing-library/react';
import { Suspense } from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { registerTabs } from './tabs';

afterEach(cleanup);

test('declaring a tab registers it without loading omitted tab chunks', async () => {
  const load = vi.fn(async () => ({ default: () => <p>Declared tab</p> }));
  const disabled = vi.fn(async () => ({ default: () => <p>Disabled tab</p> }));
  const getTab = registerTabs({ DECLARED: load, DISABLED: disabled });
  const serverTabs = [{ id: 'DECLARED', messageKey: 'app.listingtab.demo', flag: 'demo', permission: 'view' }];
  render(<Suspense fallback="Loading">{serverTabs.map(tab => {
    const Tab = getTab(tab);
    return Tab && <Tab key={tab.id} />;
  })}</Suspense>);
  expect(await screen.findByText('Declared tab')).toBeTruthy();
  expect(load).toHaveBeenCalledOnce();
  expect(disabled).not.toHaveBeenCalled();
});
