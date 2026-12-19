import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useSearchParams } from 'react-router';
import type { Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Tabs } from '../../ui/Tabs';
import { accountPath, read } from './api';
import type { Account, Batch, BatchLine, Product, Setup } from './api';
import Editor from './editor';
import { productKeys } from './parts';
import { Files, Rules } from './setup';
import '../files.css';
import './ads.css';

/** "Quảng cáo" (ADR-097, ADR-100, ADR-102): plans of one ad product that become a file for the Ads console. Nothing is sent to Amazon from here. */
export default function Ads({ t, csrf }: { t: Translate; csrf: string }) {
  const [params, setParams] = useSearchParams();
  const client = useQueryClient();
  const accounts = useQuery({ queryKey: ['ads-accounts'], queryFn: ({ signal }) => read<Account[]>('/ads/accounts', signal), retry: false });
  const project = params.get('project');
  const shown = (accounts.data ?? []).filter(account => !project || project === 'all' || account.projectId === project);
  const account = shown.find(one => one.id === params.get('account'))?.id ?? (shown.length === 1 ? shown[0].id : '');
  const open = params.get('batch');
  // the batch this editor itself created keeps the editor that made it, so that what it shows (the check) stays
  const [made, setMade] = useState<string | null>(null);
  const list = useQuery({ queryKey: ['ads-batches', account], enabled: !!account && !open, retry: false,
    queryFn: ({ signal }) => read<BatchLine[]>(`${accountPath(account)}/batches`, signal) });
  const batch = useQuery({ queryKey: ['ads-batch', account, open], enabled: !!account && !!open && open !== 'new', retry: false, staleTime: Infinity,
    queryFn: ({ signal }) => read<Batch>(`${accountPath(account)}/batches/${open}`, signal) });
  // an open batch says which product it is; otherwise the address does, and without either the server picks one that is on
  const asked = (batch.data?.product ?? params.get('product')) as Product | null;
  const setup = useQuery({ queryKey: ['ads-setup', account, asked], enabled: !!account, retry: false,
    queryFn: ({ signal }) => read<Setup>(`${accountPath(account)}/setup` + (asked ? '?product=' + asked : ''), signal) });

  // the address holds the account, the tab and the batch, so that a reload and "back" stay where the person was
  const go = (over: Record<string, string | null>) => {
    const next = new URLSearchParams(params);
    Object.entries(over).forEach(([key, value]) => { if (value) next.set(key, value); else next.delete(key); });
    setParams(next);
  };
  const failed = (retry: () => void) => <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
    retry={{ label: t('app.web.retry'), run: retry }} />;
  const keep = (saved: Batch) => {
    client.setQueryData(['ads-batch', account, saved.id], saved);
    void client.invalidateQueries({ queryKey: ['ads-batches', account] });
  };
  const changed = () => { void setup.refetch(); };

  const batches = () => {
    if (!setup.data) return null;
    if (open) {
      if (open !== 'new' && batch.isError) return failed(() => { void batch.refetch(); });
      if (open !== 'new' && !batch.data) return <Skeleton label={t('app.web.loading')} />;
      return <Editor key={`${account}-${open === made ? 'new' : open}`} t={t} csrf={csrf} account={account} setup={setup.data}
        initial={open === 'new' ? null : batch.data!} onSaved={saved => { keep(saved); if (open === 'new') { setMade(saved.id); go({ batch: saved.id }); } }}
        onOpen={saved => { keep(saved); go({ batch: saved.id }); }} onClose={() => { setMade(null); go({ batch: null }); }} />;
    }
    // a line without a product is one of Sponsored Products
    const lines = list.data?.filter(line => (line.product ?? 'SP') === (setup.data.product ?? 'SP'));
    return <div className="files">
      {setup.data.rights.write && (setup.data.template
        ? <div className="files-actions"><button type="button" className="primary" data-primary="true" onClick={() => go({ batch: 'new' })}>{t('app.ads.new_batch')}</button></div>
        : <p className="files-warn">{t('app.ads.no_template')}</p>)}
      {list.isPending && <Skeleton label={t('app.web.loading')} />}
      {list.isError && failed(() => { void list.refetch(); })}
      {lines && !lines.length && <p className="files-note">{t('app.ads.no_batches')}</p>}
      {!!lines?.length && <div className="files-scroll"><table className="files-cards">
        <thead><tr>
          <th scope="col">{t('app.ads.batch_name')}</th><th scope="col">{t('app.ads.marketplace')}</th><th scope="col">{t('app.ads.status')}</th>
          <th scope="col">{t('app.ads.created')}</th><th scope="col">{t('app.ads.author')}</th><th scope="col">{t('app.ads.assignee')}</th>
        </tr></thead>
        <tbody>{lines.map(line => <tr key={line.id}>
          <th scope="row"><button type="button" className="ads-link" onClick={() => go({ batch: line.id })}>{line.name}</button></th>
          <td data-label={t('app.ads.marketplace')}>{line.marketplace}</td>
          <td data-label={t('app.ads.status')}>{line.status === 'EXPORTED' ? t('app.ads.exported') : t('app.ads.draft')}</td>
          <td data-label={t('app.ads.created')}>{line.created}</td>
          <td data-label={t('app.ads.author')}>{line.author}</td>
          <td data-label={t('app.ads.assignee')}>{line.assignee}</td>
        </tr>)}</tbody>
      </table></div>}
    </div>;
  };

  return <div className="files">
    <h1>{t('app.ads.title')}</h1>
    <p className="files-note">{t('app.ads.intro')}</p>
    {accounts.isPending && <Skeleton label={t('app.web.loading')} />}
    {accounts.isError && failed(() => { void accounts.refetch(); })}
    {accounts.data && !open && <div className="files-fields">
      <label className="files-field">{t('app.ads.account')}
        <select value={account} onChange={event => go({ account: event.target.value, batch: null })}>
          <option value="">{t('app.ads.choose_account')}</option>
          {shown.map(one => <option key={one.id} value={one.id}>{one.name}</option>)}
        </select>
      </label>
      {(setup.data?.products?.length ?? 0) > 1 && <label className="files-field">{t('app.ads.product')}
        <select value={setup.data!.product} onChange={event => go({ product: event.target.value })}>
          {setup.data!.products.map(one => <option key={one} value={one}>{t(productKeys[one])}</option>)}
        </select>
      </label>}
    </div>}
    {accounts.data && !shown.length && <p className="files-note">{t('app.ads.no_account')}</p>}
    {!!account && setup.isPending && <Skeleton label={t('app.web.loading')} />}
    {setup.isError && failed(() => { void setup.refetch(); })}
    {/* an open batch stands alone, so that a tab cannot drop what is not saved yet */}
    {setup.data && open && batches()}
    {setup.data && !open && <Tabs key={`${account}-${setup.data.product}`} label={t('app.ads.title')} selected={params.get('tab') ?? 'batches'}
      onSelect={tab => go({ tab })} items={[
        { id: 'batches', label: t('app.ads.tab_batches'), content: batches() },
        { id: 'files', label: t('app.ads.tab_files'), content: <Files t={t} csrf={csrf} account={account} setup={setup.data} onChanged={changed} /> },
        { id: 'rules', label: t('app.ads.tab_rules'), content: <Rules t={t} csrf={csrf} account={account} setup={setup.data} onChanged={changed} /> },
      ]} />}
  </div>;
}
