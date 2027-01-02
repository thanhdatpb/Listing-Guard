import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import Copilot from './copilot';

const t = (key: string) => key;
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status, headers: { 'Content-Type': 'application/json' } });
const risk = { code: 'FIX', label: 'Cần sửa ngay' };
const panel = { risk, checkedAt: '02/12 09:15', disclaimer: 'no approval', questions: [
  { action: 'WHY_REVIEW', topic: null, label: 'Why?' },
  { action: 'POLICY_QUESTION', topic: 'TAKEDOWN', label: 'Takedown?' },
] };
const answer = (extra: object = {}) => ({
  action: 'WHY_REVIEW', state: 'ANSWERED', note: null, risk, ai: 'SERVER', aiNote: 'server only',
  sections: [{ title: 'Found', findings: [], lines: ['<img src=x onerror=alert(1)> is a mark'], advisory: [], references: ['F1'] }],
  evidence: [{ id: 'F1', kind: 'FINDING', label: 'SUNVALE · serial 00000001', url: 'https://tsdr.uspto.gov/#caseNumber=00000001' }, { id: 'K1', kind: 'KNOWLEDGE', label: 'guidance', url: null }],
  missingEvidence: ['a scope'], uncertainty: ['not a ruling'], nextActions: ['read the policy'], rewrites: [], disclaimer: 'no approval', ...extra,
});

function show(respond: (path: string, init?: RequestInit) => Response | Promise<Response>, dirty = false) {
  const fetcher = vi.fn(async (input: string, init?: RequestInit) => respond(String(input), init));
  vi.stubGlobal('fetch', fetcher);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(<QueryClientProvider client={client}><Copilot id="l" rowId="r" sku="SKU-1" version={1} csrf="token" t={t} dirty={dirty} /></QueryClientProvider>);
  return fetcher;
}

const open = () => fireEvent.click(screen.getByRole('button', { name: 'app.copilot.open: SKU-1' }));

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('asks nothing before it is opened', () => {
  const fetcher = show(() => json(panel));
  expect(fetcher).not.toHaveBeenCalled();
});

it('sends the question picked and shows the answer with its evidence, as text only', async () => {
  const fetcher = show((_path, init) => init?.method === 'POST' ? json(answer()) : json(panel));
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'Why?' }));
  expect(await screen.findByText('Found')).toBeDefined();
  const sent = fetcher.mock.calls.find(call => (call[1] as RequestInit | undefined)?.method === 'POST')!;
  expect(String(sent[0])).toContain('/listings/l/copilot/r');
  expect(JSON.parse(String((sent[1] as RequestInit).body))).toEqual({ action: 'WHY_REVIEW', topic: null });
  // markup in a finding is shown as it is written, never as an element
  expect(screen.getByText('<img src=x onerror=alert(1)> is a mark')).toBeDefined();
  expect(document.querySelector('.copilot img')).toBeNull();
  const source = screen.getByRole('link', { name: 'app.copilot.opensource: F1' });
  expect(source.getAttribute('rel')).toBe('noopener noreferrer');
  expect(screen.getAllByRole('link')).toHaveLength(1);
  fireEvent.click(screen.getByRole('button', { name: 'app.copilot.head.evidence F1' }));
  expect(document.activeElement?.id).toBe('copilot-r-F1');
  for (const text of ['a scope', 'not a ruling', 'read the policy', 'server only']) expect(screen.getByText(text)).toBeDefined();
});

it('shows the loading state while the answer is not there, and the questions wait', async () => {
  let release: (response: Response) => void = () => {};
  show((_path, init) => init?.method === 'POST' ? new Promise<Response>(resolve => { release = resolve; }) : json(panel));
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'Why?' }));
  expect(await screen.findByRole('status')).toBeDefined();
  expect((screen.getByRole('button', { name: 'Takedown?' }) as HTMLButtonElement).disabled).toBe(true);
  release(json(answer()));
  await waitFor(() => expect(screen.queryByRole('status')).toBeNull());
});

it('says when the model gave nothing, and what cannot be answered', async () => {
  show((_path, init) => init?.method === 'POST' ? json(answer({ state: 'UNAVAILABLE', note: 'no guidance', ai: 'FALLBACK', aiNote: 'server text is shown' })) : json(panel));
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'Takedown?' }));
  expect((await screen.findByText('server text is shown')).className).toBe('files-warn');
  expect(screen.getByText('no guidance').className).toBe('files-warn');
});

it('shows the other wording before and after, why each part changed, the new words and what stays open', async () => {
  show((_path, init) => init?.method === 'POST' ? json(answer({ action: 'REWRITE_PREVIEW', ai: 'ASSISTED', aiNote: 'written by a model', sections: [], evidence: [],
    rewrites: [{ titleBefore: 'Sunvale ceramic mug', title: 'Plain ceramic mug', titleReasons: ['no mark left'],
      tags: [{ from: 'sunvale mug', to: 'ceramic mug', reasons: ['tag mark gone'] }], newWords: ['ceramic'], remaining: ['still open finding'] }] })) : json(panel));
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'Why?' }));
  expect(await screen.findByText('Plain ceramic mug')).toBeDefined();
  for (const text of ['app.copilot.rewrite.before', 'Sunvale ceramic mug', 'app.copilot.rewrite.after', 'no mark left', 'sunvale mug → ceramic mug', 'tag mark gone',
    'app.copilot.newwords', 'app.copilot.head.remaining', 'still open finding', 'written by a model']) expect(screen.getByText(text)).toBeDefined();
  expect(screen.getAllByText('written by a model')).toHaveLength(1);
});

it('shows each finding with its place, words and match, and folds the full evidence under them', async () => {
  show((_path, init) => init?.method === 'POST' ? json(answer({ sections: [{ title: 'Found', lines: [], advisory: ['pick a plain word'], references: [],
    findings: [{ severity: 'severe', levelLabel: 'Fix now', where: 'Title', term: 'Sunvale', mark: 'SUNVALE', match: 'EXACT', matchLabel: 'Same words', detail: 'stored sentence', references: ['F1'] }] }] }))
    : json(panel));
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'Why?' }));
  const level = await screen.findByText('Fix now');
  expect(level.getAttribute('data-severity')).toBe('severe');
  expect(level.closest('li')?.textContent).toContain('Title · “Sunvale”');
  expect(level.closest('li')?.textContent).toContain('Same words: SUNVALE');
  expect(screen.getByText('stored sentence')).toBeDefined();
  expect(screen.getByText('app.copilot.head.advisory').parentElement?.textContent).toContain('pick a plain word');
  const fold = document.querySelector('details.copilot-fold') as HTMLDetailsElement;
  expect(fold.open).toBe(false);
  expect(fold.textContent).toContain('app.copilot.kind.finding');
  fireEvent.click(within(level.closest('li')!).getByRole('button', { name: 'app.copilot.head.evidence F1' }));
  expect(fold.open).toBe(true);
  expect(document.activeElement?.id).toBe('copilot-r-F1');
});

it('offers to try again when the questions or an answer could not be read', async () => {
  let panelTries = 0;
  let askTries = 0;
  show((_path, init) => {
    if (init?.method === 'POST') return ++askTries === 1 ? json({}, 503) : json(answer());
    return ++panelTries === 1 ? json({}, 500) : json(panel);
  });
  open();
  fireEvent.click(within(await screen.findByRole('alert')).getByRole('button', { name: 'app.copilot.retry' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Why?' }));
  fireEvent.click(within(await screen.findByRole('alert')).getByRole('button', { name: 'app.copilot.retry' }));
  expect(await screen.findByText('Found')).toBeDefined();
});

it('warns that text not saved yet is not read, and closes', async () => {
  show(() => json(panel), true);
  open();
  expect(screen.getByText('app.copilot.unsaved')).toBeDefined();
  fireEvent.click(screen.getByRole('button', { name: 'app.copilot.close' }));
  expect(screen.queryByText('app.copilot.unsaved')).toBeNull();
  expect(screen.getByRole('button', { name: 'app.copilot.open: SKU-1' })).toBeDefined();
});
