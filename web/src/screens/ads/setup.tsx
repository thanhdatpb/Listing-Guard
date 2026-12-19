import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import type { Translate } from '../../api/client';
import { fill } from '../shared';
import { accountPath, productQuery, upload, write } from './api';
import type { BidLevel, Limits, Policy, Setup } from './api';
import { Failure, SheetFields, SheetRows, bidKeys, levelKeys, noFile, useSheet } from './parts';

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const listKeys: Record<string, string> = {
  matchType: 'app.ads.match_type', biddingStrategy: 'app.ads.strategy', budgetType: 'app.ads.budget_type', adFormat: 'app.ads.ad_format',
  tactic: 'app.ads.tactic', costType: 'app.ads.cost_type', bidOptimisation: 'app.ads.bid_optimisation',
};
const limitKeys = {
  currency: 'app.ads.currency', budgetMin: 'app.ads.budget_min', budgetMax: 'app.ads.budget_max', bidMin: 'app.ads.bid_min', bidMax: 'app.ads.bid_max',
} as const;

type Props = { t: Translate; csrf: string; account: string; setup: Setup; onChanged: () => void };

/** "Mẫu & chỉ mục": the account's own empty template, the entities of a console download, and the hand-made file of suggested bids. */
export function Files({ t, csrf, account, setup, onChanged }: Props) {
  const base = accountPath(account);
  const manage = setup.rights.manage;
  const product = setup.product ?? 'SP';
  const sheet = useSheet(`${base}/preview` + productQuery(product), csrf);
  const [lists, setLists] = useState<Record<string, string>>({});
  const [index, setIndex] = useState(false);
  const preview = sheet.preview.data;
  const template = useMutation({
    mutationFn: () => {
      const form = new FormData();
      form.set('file', sheet.choice.file!);
      const values = Object.fromEntries(preview!.missingLists
        .map(list => [list, (lists[list] ?? '').split(',').map(value => value.trim()).filter(Boolean)] as const)
        .filter(([, typed]) => typed.length > 0));
      if (Object.keys(values).length) form.set('validValues', new Blob([JSON.stringify(values)], { type: 'application/json' }));
      const query = new URLSearchParams({ sheet: preview!.sheet, headerRow: String(sheet.choice.headerRow), index: String(index), ...(product === 'SP' ? {} : { product }) });
      return upload<{ indexedEntities: number }>(`${base}/templates?${query}`, form, csrf);
    },
    onSuccess: () => { sheet.setChoice(noFile); setLists({}); setIndex(false); onChanged(); },
  });
  const [bidFile, setBidFile] = useState<File | null>(null);
  const [bidSheet, setBidSheet] = useState('');
  const [bidHeader, setBidHeader] = useState(1);
  const bids = useMutation({
    mutationFn: () => {
      const form = new FormData();
      form.set('file', bidFile!);
      const query = new URLSearchParams({ ...(bidSheet.trim() ? { sheet: bidSheet.trim() } : {}), headerRow: String(bidHeader) });
      return upload<{ keywords: number }>(`${base}/suggested-bids?${query}`, form, csrf);
    },
    onSuccess: onChanged,
  });
  const columns = (list: { header: string; field?: string | null }[]) => <div className="files-scroll"><table className="files-cards">
    <thead><tr><th scope="col">{t('app.ads.column')}</th><th scope="col">{t('app.ads.read_as')}</th></tr></thead>
    <tbody>{list.map((column, position) => <tr key={position}>
      <th scope="row">{column.header}</th>
      <td data-label={t('app.ads.read_as')}>{column.field ?? t('app.ads.skipped')}</td>
    </tr>)}</tbody>
  </table></div>;

  return <div className="files">
    {!manage && <p className="files-note">{t('app.ads.lead_only')}</p>}
    <section className="files-card" aria-label={t('app.ads.template')}>
      <h2>{t('app.ads.template')}</h2>
      {setup.template ? <>
        <p>{fill(t('app.ads.template_since'), setup.template.uploadedAt, setup.indexedEntities)}</p>
        <details><summary>{t('app.ads.column_map')}</summary>{columns(setup.template.columns)}</details>
      </> : <p className="files-note">{t('app.ads.no_template')}</p>}
      {manage && <>
        <p className="files-note">{t('app.ads.template_help')}</p>
        <form className="files" onSubmit={event => { event.preventDefault(); template.mutate(); }}>
          <div className="files-fields"><SheetFields t={t} sheet={sheet} /></div>
          {preview && <>
            <SheetRows t={t} preview={preview} />
            {preview.problem ? <p role="alert" className="files-warn">{preview.problem}</p> : columns(preview.columns)}
            {preview.missingLists.map(list => <label key={list} className="files-field">{t(listKeys[list])} · {t('app.ads.values_help')}
              <input value={lists[list] ?? ''} onChange={event => setLists(current => ({ ...current, [list]: event.target.value }))} />
            </label>)}
            <label className="files-check"><input type="checkbox" checked={index} onChange={event => setIndex(event.target.checked)} />{t('app.ads.use_as_index')}</label>
          </>}
          <div className="files-actions">
            <button type="submit" className="btn" disabled={!preview || !!preview.problem || template.isPending}>{t('app.ads.save_template')}</button>
          </div>
        </form>
        <Failure error={sheet.preview.error ?? template.error} t={t} />
        {template.data && <p role="status" className="files-note">{fill(t('app.ads.template_saved'), template.data.indexedEntities)}</p>}
      </>}
    </section>
    <section className="files-card" aria-label={t('app.ads.bid_file')}>
      <h2>{t('app.ads.bid_file')}</h2>
      {setup.bids
        ? <p>{fill(t('app.ads.bids_since'), setup.bids.keywords, setup.bids.uploadedAt)}</p>
        : <p className="files-note">{t('app.ads.no_bids')}</p>}
      {manage && <>
        <p className="files-note">{t('app.ads.bid_help')}</p>
        <form className="files-fields" onSubmit={event => { event.preventDefault(); bids.mutate(); }}>
          <label className="files-field">{t('app.ads.bid_upload_file')}
            <input type="file" accept=".xlsx,.csv" onChange={event => setBidFile(event.target.files?.[0] ?? null)} />
          </label>
          <label className="files-field">{t('app.ads.sheet_optional')}
            <input value={bidSheet} onChange={event => setBidSheet(event.target.value)} />
          </label>
          <label className="files-field">{t('app.ads.header_row')}
            <input type="number" min="1" value={bidHeader} onChange={event => setBidHeader(Math.max(1, Number(event.target.value) || 1))} />
          </label>
          <button type="submit" className="btn" disabled={!bidFile || bids.isPending}>{t('app.ads.upload_bids')}</button>
        </form>
        <Failure error={bids.error} t={t} />
        {bids.data && <p role="status" className="files-note">{fill(t('app.ads.bids_saved'), bids.data.keywords)}</p>}
      </>}
    </section>
  </div>;
}

/** "Quy tắc": the limits and words of this account. Only a lead or an ADMIN saves them. */
export function Rules({ t, csrf, account, setup, onChanged }: Props) {
  const [policy, setPolicy] = useState<Policy>(setup.policy);
  const [market, setMarket] = useState('');
  const manage = setup.rights.manage;
  const set = (over: Partial<Policy>) => setPolicy(current => ({ ...current, ...over }));
  const product = setup.product ?? 'SP';
  // Sponsored Products keeps its own member; the other products have no limit until one is typed here
  const limitsByMarket = product === 'SP' ? policy.marketplaces : policy.productLimits?.[product] ?? {};
  const setLimits = (next: Policy['marketplaces']) => set(product === 'SP' ? { marketplaces: next }
    : { productLimits: { ...policy.productLimits, [product]: next } });
  const limit = (name: string, over: Partial<Limits>) => setLimits({ ...limitsByMarket, [name]: { ...limitsByMarket[name], ...over } });
  const save = useMutation({ mutationFn: () => write<Policy>(`${accountPath(account)}/policy`, 'PUT', policy, csrf), onSuccess: onChanged });
  const addMarket = () => {
    const name = market.trim().toUpperCase();
    if (!name || limitsByMarket[name]) return;
    // no limit is filled in: the person types those of that marketplace
    setLimits({ ...limitsByMarket, [name]: { currency: '' } as Limits });
    setMarket('');
  };

  return <form className="files" onSubmit={event => { event.preventDefault(); save.mutate(); }}>
    {!manage && <p className="files-note">{t('app.ads.lead_only')}</p>}
    <fieldset className="ads-plain files" disabled={!manage}>
      <div className="files-card files-fields">
        <label className="files-field">{t('app.ads.pattern')}
          <input value={policy.namingPattern} onChange={event => set({ namingPattern: event.target.value })} />
        </label>
        <label className="files-field">{t('app.ads.max_campaigns')}
          <input type="number" min="1" value={policy.maxCampaigns} onChange={event => set({ maxCampaigns: Number(event.target.value) })} />
        </label>
        <label className="files-field">{t('app.ads.brand_level')}
          <select value={policy.brandKeywordLevel} onChange={event => set({ brandKeywordLevel: event.target.value as Policy['brandKeywordLevel'] })}>
            {(['FIX', 'WATCH', 'OK'] as const).map(level => <option key={level} value={level}>{t(levelKeys[level])}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.ads.default_bid_level')}
          <select value={policy.suggestedBidLevel} onChange={event => set({ suggestedBidLevel: event.target.value as BidLevel })}>
            {(Object.keys(bidKeys) as BidLevel[]).map(level => <option key={level} value={level}>{t(bidKeys[level])}</option>)}
          </select>
        </label>
        <label className="files-field">{t('app.ads.role_mapping')}
          <select value={policy.roleMapping} onChange={event => set({ roleMapping: event.target.value as Policy['roleMapping'] })}>
            <option value="PROJECT_ROLES">{t('app.ads.by_project_role')}</option>
            <option value="ADMIN_ONLY">{t('app.ads.admin_only')}</option>
          </select>
        </label>
      </div>
      {Object.entries(limitsByMarket).map(([name, limits]) => <div key={name} className="files-card">
        <h2>{fill(t('app.ads.limits_of'), name)}</h2>
        <div className="files-fields">
          {(Object.keys(limitKeys) as (keyof typeof limitKeys)[]).map(key => <label key={key} className="files-field">{t(limitKeys[key])}
            <input type={key === 'currency' ? 'text' : 'number'} step="any" value={limits[key] ?? ''}
              onChange={event => limit(name, { [key]: key === 'currency' ? event.target.value.toUpperCase() : event.target.value === '' ? undefined : Number(event.target.value) })} />
          </label>)}
        </div>
      </div>)}
      <div className="files-actions">
        <label className="files-field">{t('app.ads.new_marketplace')}
          <input value={market} onChange={event => setMarket(event.target.value)} />
        </label>
        <button type="button" className="btn" onClick={addMarket}>{t('app.ads.add_marketplace')}</button>
      </div>
      <div className="files-actions">
        <button type="submit" className="primary" data-primary="true" disabled={save.isPending}>{t('app.ads.save_rules')}</button>
        {save.isSuccess && <span role="status" className="files-note">{t('app.ads.saved')}</span>}
      </div>
    </fieldset>
    <Failure error={save.error} t={t} />
  </form>;
}
