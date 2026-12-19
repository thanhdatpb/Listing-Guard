import { useMutation, useQuery } from '@tanstack/react-query';
import { Fragment, useState } from 'react';
import type { ReactNode } from 'react';
import type { Translate } from '../../api/client';
import { levelPill } from '../../ui/level';
import { Tabs } from '../../ui/Tabs';
import { download } from '../export/parts';
import { fill } from '../shared';
import { accountPath, productQuery, read, write } from './api';
import type { Batch, BidLevel, Draft, Entity, Filled, Finding, Product, Row, Setup, SkuPage, Upload, Validation } from './api';
import { Failure, bidKeys, levelKeys, productKeys } from './parts';
import { Results } from './results';
import { adGroupNames, amount, campaignNames, newRow, pasteKeywords, withOperation } from './rows';

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const entityKeys = { CAMPAIGN: 'app.ads.campaigns', AD_GROUP: 'app.ads.ad_groups', PRODUCT_AD: 'app.ads.product_ads', KEYWORD: 'app.ads.keywords', TARGET: 'app.ads.targets' } as const;
const addKeys = { CAMPAIGN: 'app.ads.add_campaign', AD_GROUP: 'app.ads.add_ad_group', PRODUCT_AD: 'app.ads.add_product_ad', KEYWORD: 'app.ads.add_keyword', TARGET: 'app.ads.add_target' } as const;
const fieldKeys = {
  operation: 'app.ads.operation', campaign: 'app.ads.campaign', adGroup: 'app.ads.ad_group', sku: 'app.ads.sku', keyword: 'app.ads.keyword',
  matchType: 'app.ads.match_type', negative: 'app.ads.negative', bid: 'app.ads.bid', budget: 'app.ads.budget', startDate: 'app.ads.start_date',
  endDate: 'app.ads.end_date', targeting: 'app.ads.targeting', biddingStrategy: 'app.ads.strategy', state: 'app.ads.state',
  budgetType: 'app.ads.budget_type', adFormat: 'app.ads.ad_format', landingPageUrl: 'app.ads.landing_page', brandEntityId: 'app.ads.brand_entity',
  brandName: 'app.ads.brand_name', headline: 'app.ads.headline', logoAssetId: 'app.ads.logo_asset', customImageAssetId: 'app.ads.image_asset',
  videoAssetId: 'app.ads.video_asset', tactic: 'app.ads.tactic', costType: 'app.ads.cost_type', bidOptimisation: 'app.ads.bid_optimisation',
  targetingExpression: 'app.ads.target_expression', audienceId: 'app.ads.audience',
} as const;
const stateKeys = { ENABLED: 'app.ads.enabled', PAUSED: 'app.ads.paused', ARCHIVED: 'app.ads.archived' } as const;
type Field = keyof typeof fieldKeys;

const shared = {
  AD_GROUP: ['operation', 'campaign', 'adGroup', 'bid', 'state'],
  PRODUCT_AD: ['operation', 'campaign', 'adGroup', 'sku', 'state'],
  KEYWORD: ['operation', 'campaign', 'adGroup', 'keyword', 'matchType', 'negative', 'bid', 'state'],
} satisfies Partial<Record<Entity, Field[]>>;
// A product has the rows it lists here and no others; the server refuses a field that is not of the product.
const fields: Record<Product, Partial<Record<Entity, Field[]>>> = {
  SP: { CAMPAIGN: ['operation', 'campaign', 'budget', 'startDate', 'endDate', 'targeting', 'biddingStrategy', 'state'], ...shared },
  SB: {
    CAMPAIGN: ['operation', 'campaign', 'budgetType', 'budget', 'startDate', 'endDate', 'adFormat', 'landingPageUrl', 'brandEntityId', 'brandName',
      'headline', 'logoAssetId', 'customImageAssetId', 'videoAssetId', 'state'],
    ...shared,
    TARGET: ['operation', 'campaign', 'adGroup', 'targetingExpression', 'bid', 'state'],
  },
  SD: {
    CAMPAIGN: ['operation', 'campaign', 'tactic', 'costType', 'budgetType', 'budget', 'startDate', 'endDate', 'state'],
    AD_GROUP: ['operation', 'campaign', 'adGroup', 'bidOptimisation', 'bid', 'state'],
    PRODUCT_AD: shared.PRODUCT_AD,
    TARGET: ['operation', 'campaign', 'adGroup', 'targetingExpression', 'audienceId', 'bid', 'state'],
  },
};

type Props = {
  t: Translate; csrf: string; account: string; setup: Setup; initial: Batch | null;
  onSaved: (batch: Batch) => void; onOpen: (batch: Batch) => void; onClose: () => void;
};

export default function Editor({ t, csrf, account, setup, initial, onSaved, onOpen, onClose }: Props) {
  const product = initial?.product ?? setup.product ?? 'SP';
  const ofProduct = fields[product];
  const entities = Object.keys(ofProduct) as Entity[];
  const limits = product === 'SP' ? setup.policy.marketplaces : setup.policy.productLimits?.[product] ?? {};
  // without limits of its own the batch can still be written and saved, only not exported
  const markets = Object.keys(Object.keys(limits).length ? limits : setup.policy.marketplaces);
  const [saved, setSaved] = useState(initial);
  const [name, setName] = useState(initial?.name ?? '');
  const [marketplace, setMarketplace] = useState(initial?.marketplace ?? markets[0] ?? '');
  const [rows, setRows] = useState<Row[]>(initial?.rows ?? []);
  const [bidLevel, setBidLevel] = useState<BidLevel | null>(initial?.bidLevel ?? null);
  const [level, setLevel] = useState<BidLevel>(initial?.bidLevel ?? setup.policy.suggestedBidLevel);
  const [dirty, setDirty] = useState(!initial);
  const [validation, setValidation] = useState<Validation | null>(null);
  const base = accountPath(account);
  const exported = saved?.status === 'EXPORTED';
  const locked = exported || !setup.rights.write;
  const matchTypes = setup.template?.validValues.matchType ?? [];
  const strategies = setup.template?.validValues.biddingStrategy ?? [];

  const touched = () => { setDirty(true); setValidation(null); };
  const change = (next: (current: Row[]) => Row[]) => { setRows(next); touched(); };
  const patch = (id: string, over: Partial<Row>) => change(current => current.map(row => (row.id === id ? { ...row, ...over } : row)));
  const keep = (batch: Batch) => { setSaved(batch); onSaved(batch); };

  const save = async () => {
    const draft = { name, marketplace, rows, ...(bidLevel ? { bidLevel } : {}), ...(product === 'SP' ? {} : { product }) } as Draft;
    const batch = saved
      ? await write<Batch>(`${base}/batches/${saved.id}?version=${saved.version}`, 'PUT', draft, csrf)
      : await write<Batch>(`${base}/batches`, 'POST', draft, csrf);
    setDirty(false);
    keep(batch);
    return batch;
  };
  const saving = useMutation({ mutationFn: save });
  const checking = useMutation({
    mutationFn: async () => {
      const batch = dirty || !saved ? await save() : saved;
      return write<Validation>(`${base}/batches/${batch.id}/validate`, 'POST', {}, csrf);
    },
    onSuccess: setValidation,
  });
  const exporting = useMutation({
    mutationFn: async () => {
      if (!saved) return;
      await download(`${base}/batches/${saved.id}/export?version=${saved.version}`, {}, csrf);
      keep(await read<Batch>(`${base}/batches/${saved.id}`));
    },
  });
  const copying = useMutation({
    mutationFn: () => write<Batch>(`${base}/batches/${saved?.id}/copy`, 'POST', { name: fill(t('app.ads.copy_name'), name).slice(0, 200) }, csrf),
    onSuccess: onOpen,
  });
  const assigning = useMutation({
    mutationFn: (assignee: string) => write<Batch>(`${base}/batches/${saved?.id}/assignee`, 'PUT', { assignee: assignee || null }, csrf),
    onSuccess: keep,
  });
  const filling = useMutation({
    mutationFn: () => write<Filled>(`${base}/suggested-bids/fill`, 'POST', { marketplace, level, rows, ...(product === 'SP' ? {} : { product }) }, csrf),
    onSuccess: answer => { change(() => answer.rows); setBidLevel(level); },
  });
  const results = useQuery({
    queryKey: ['ads-results', account, saved?.id], enabled: exported, retry: false,
    queryFn: ({ signal }) => read<{ result?: Upload | null }>(`${base}/batches/${saved?.id}/results`, signal).then(answer => answer.result ?? null),
  });

  const number = new Map<string, string>();
  entities.forEach(entity => rows.filter(row => row.entity === entity).forEach((row, index) => number.set(row.id, `${t(entityKeys[entity])} ${index + 1}`)));
  const notes = new Map<string, ReactNode[]>();
  const note = (id: string | null | undefined, content: ReactNode) => { if (id) notes.set(id, [...(notes.get(id) ?? []), content]); };
  validation?.findings.forEach(finding => note(finding.rowId, <><span className={levelPill[finding.level]}>{t(levelKeys[finding.level])}</span> {finding.message}</>));
  results.data?.rows.forEach(line => note(line.rowId, <><span className="pill pill-danger">{t('app.ads.result_error')}</span> {[line.code, line.message].filter(Boolean).join(' · ')}</>));

  const busy = saving.isPending || checking.isPending || exporting.isPending;

  const control = (row: Row, field: Field) => {
    const label = `${heading(field)} ${number.get(row.id)}`;
    const update = row.operation === 'UPDATE';
    const text = (value: string | null | undefined, over: (next: string) => Partial<Row>, list?: string) =>
      <input aria-label={label} value={value ?? ''} list={list} onChange={event => patch(row.id, over(event.target.value))} />;
    // read when the field is left, so that "0." on the way to "0.5" is not lost
    const money = (value: number | null | undefined, over: (next: number | null) => Partial<Row>) =>
      <input aria-label={label} className="ads-money" type="number" step="0.01" min="0" defaultValue={value ?? ''} key={`${row.id}-${value ?? ''}`}
        onBlur={event => { const next = amount(event.target.value); if (next !== (value ?? null)) patch(row.id, over(next)); }} />;
    const choose = (value: string, options: [string, string][], over: (next: string) => Partial<Row>, disabled = false) =>
      <select aria-label={label} value={value} disabled={disabled} onChange={event => patch(row.id, over(event.target.value))}>
        {options.map(([key, words]) => <option key={key} value={key}>{words}</option>)}
      </select>;
    const listed = (values: string[], current: string | null | undefined): [string, string][] =>
      [['', t('app.ads.choose')], ...(current && !values.includes(current) ? [current, ...values] : values).map(value => [value, value] as [string, string])];
    switch (field) {
      case 'operation':
        return <select aria-label={label} value={row.operation} onChange={event => change(current => current.map(other =>
          other.id === row.id ? withOperation(other, event.target.value as Row['operation'], product) : other))}>
          <option value="CREATE">{t('app.ads.create_op')}</option><option value="UPDATE">{t('app.ads.update_op')}</option>
        </select>;
      case 'campaign': return text(row.campaign, value => ({ campaign: value }), row.entity === 'CAMPAIGN' ? undefined : 'ads-campaigns');
      case 'adGroup': return text(row.adGroup, value => ({ adGroup: value || null }));
      case 'sku': return text(row.sku, value => ({ sku: value || null }));
      case 'keyword': return text(row.keyword, value => ({ keyword: value || null }));
      case 'matchType': return choose(row.matchType ?? '', listed(matchTypes, row.matchType), value => ({ matchType: value || null }));
      case 'negative':
        return <input aria-label={label} type="checkbox" checked={row.negative} onChange={event => patch(row.id, { negative: event.target.checked, bid: null })} />;
      case 'bid': return row.negative ? null : money(row.bid, value => ({ bid: value }));
      case 'budget': return money(row.budget, value => ({ budget: value }));
      case 'startDate': case 'endDate':
        return <input aria-label={label} type="date" disabled={update} value={row[field] ?? ''} onChange={event => patch(row.id, { [field]: event.target.value || null })} />;
      case 'targeting':
        return choose(row.targeting ?? '', [['', t('app.ads.choose')], ['MANUAL', 'MANUAL'], ['AUTO', 'AUTO']],
          value => ({ targeting: (value || null) as Row['targeting'] }), update);
      case 'biddingStrategy': return choose(row.biddingStrategy ?? '', listed(strategies, row.biddingStrategy), value => ({ biddingStrategy: value || null }), update);
      case 'budgetType': case 'adFormat': case 'tactic': case 'costType': case 'bidOptimisation':
        return choose(row.extra[field] ?? '', listed(setup.template?.validValues[field] ?? [], row.extra[field]),
          value => ({ extra: { ...row.extra, [field]: value } }), update);
      case 'landingPageUrl': case 'brandEntityId': case 'brandName': case 'headline': case 'logoAssetId': case 'customImageAssetId': case 'videoAssetId':
      case 'targetingExpression': case 'audienceId':
        // an Update keeps only what says which target it is
        return <input aria-label={label} value={row.extra[field] ?? ''} disabled={update && field !== 'targetingExpression' && field !== 'audienceId'}
          onChange={event => patch(row.id, { extra: { ...row.extra, [field]: event.target.value } })} />;
      case 'state': {
        // an Update pauses or archives, or leaves the state as it is; nothing is deleted
        const states = (update ? ['PAUSED', 'ARCHIVED'] : ['ENABLED', 'PAUSED']) as (keyof typeof stateKeys)[];
        return choose(row.state ?? '', [...(update ? [['', t('app.ads.keep')] as [string, string]] : []),
          ...states.map(state => [state, t(stateKeys[state])] as [string, string])], value => ({ state: (value || null) as Row['state'] }));
      }
    }
  };

  const heading = (field: Field) => t(field === 'budget' && product !== 'SP' ? 'app.ads.budget_amount' : fieldKeys[field]);
  const table = (entity: Entity) => {
    const columns = ofProduct[entity] ?? [];
    const own = rows.filter(row => row.entity === entity);
    if (!own.length) return <p className="files-note">{t('app.ads.no_rows')}</p>;
    return <div className="files-scroll"><table className="ads-rows">
      <thead><tr>{columns.map(field => <th key={field} scope="col">{heading(field)}</th>)}<th scope="col">{t('app.ads.actions')}</th></tr></thead>
      <tbody>{own.map(row => <Fragment key={row.id}>
        <tr id={'row-' + row.id} tabIndex={-1}>
          {columns.map(field => <td key={field}>{control(row, field)}</td>)}
          <td><button type="button" className="btn btn-small" aria-label={`${t('app.ads.remove')} ${number.get(row.id)}`}
            onClick={() => change(current => current.filter(other => other.id !== row.id))}>{t('app.ads.remove')}</button></td>
        </tr>
        {notes.has(row.id) && <tr><td colSpan={columns.length + 1}>{notes.get(row.id)?.map((content, index) => <div key={index}>{content}</div>)}</td></tr>}
      </Fragment>)}</tbody>
    </table></div>;
  };

  const blank = (entity: Entity, current: Row[]) => {
    const campaign = campaignNames(current)[0] ?? '';
    return newRow(entity, {
      campaign: entity === 'CAMPAIGN' ? '' : campaign,
      adGroup: entity === 'CAMPAIGN' || entity === 'AD_GROUP' ? null : adGroupNames(current, campaign)[0] ?? null,
      targeting: product === 'SP' && entity === 'CAMPAIGN' ? 'MANUAL' : null,
    });
  };
  const section = (entity: Entity, extra?: ReactNode) => <section className="files-card" aria-label={t(entityKeys[entity])}>
    <h2>{t(entityKeys[entity])}</h2>
    {table(entity)}
    {!locked && <div className="files-actions">
      <button type="button" className="btn" onClick={() => change(current => [...current, blank(entity, current)])}>{t(addKeys[entity])}</button>
    </div>}
    {!locked && extra}
  </section>;

  const found = (wanted: Finding['level']) => validation?.findings.filter(finding => finding.level === wanted) ?? [];
  const flagged = new Set(validation?.findings.map(finding => finding.rowId));

  const plan = <div className="files">
    <fieldset className="ads-plain files" disabled={locked || busy}>
      <div className="files-card files-fields">
        <label className="files-field">{t('app.ads.batch_name')}
          <input value={name} maxLength={200} onChange={event => { setName(event.target.value); touched(); }} />
        </label>
        <label className="files-field">{t('app.ads.marketplace')}
          <select value={marketplace} onChange={event => { setMarketplace(event.target.value); touched(); }}>
            {markets.map(market => <option key={market} value={market}>{market}</option>)}
          </select>
        </label>
      </div>
      {product !== 'SP' && !limits[marketplace] && <p className="files-warn">{t('app.ads.no_limits')}</p>}
      {product === 'SB' && <p className="files-note">{t('app.ads.asset_note')}</p>}
      <datalist id="ads-campaigns">{campaignNames(rows).map(campaign => <option key={campaign} value={campaign} />)}</datalist>
      {section('CAMPAIGN', <NameMaker t={t} csrf={csrf} path={base} pattern={setup.policy.namingPattern}
        onUse={campaign => change(current => [...current, newRow('CAMPAIGN', { campaign, targeting: product === 'SP' ? 'MANUAL' : null })])} />)}
      {section('AD_GROUP')}
      {section('PRODUCT_AD', <SkuPicker t={t} account={account} rows={rows}
        onAdd={(sku, campaign, adGroup) => change(current => [...current, newRow('PRODUCT_AD', { sku, campaign, adGroup })])} />)}
      {!!ofProduct.KEYWORD && section('KEYWORD', <>
        <Paste t={t} rows={rows} matchTypes={matchTypes} onAdd={added => change(current => [...current, ...added])} />
        <div className="files-actions">
          <label className="files-check">{t('app.ads.bid_level')}
            <select value={level} onChange={event => setLevel(event.target.value as BidLevel)}>
              {(Object.keys(bidKeys) as BidLevel[]).map(key => <option key={key} value={key}>{t(bidKeys[key])}</option>)}
            </select>
          </label>
          <button type="button" className="btn" disabled={filling.isPending} onClick={() => filling.mutate()}>{t('app.ads.fill_bids')}</button>
        </div>
        {filling.data && <p role="status" className="files-note">{fill(t('app.ads.filled'), filling.data.filled, filling.data.missing.length)}</p>}
        <Failure error={filling.error} t={t} />
      </>)}
      {!!ofProduct.TARGET && section('TARGET')}
    </fieldset>

    {saved && setup.rights.manage && setup.sellers.length > 0 && <div className="files-card files-fields">
      <label className="files-field">{t('app.ads.assignee')}
        <select value={saved.assignedTo ?? ''} disabled={assigning.isPending} onChange={event => assigning.mutate(event.target.value)}>
          <option value="">{t('app.ads.nobody')}</option>
          {setup.sellers.map(person => <option key={person.id} value={person.id}>{person.email}</option>)}
        </select>
      </label>
    </div>}

    {!locked && <>
      <div className="files-actions">
        <button type="button" className="btn" disabled={busy || !name.trim()} onClick={() => saving.mutate()}>{t('app.ads.save')}</button>
        <button type="button" className="primary" data-primary="true" disabled={busy || !name.trim()} onClick={() => checking.mutate()}>{t('app.ads.check')}</button>
        <button type="button" className="btn" disabled={busy || dirty || !validation || validation.blocked} onClick={() => exporting.mutate()}>{t('app.ads.export')}</button>
        {!dirty && saved && <span role="status" className="files-note">{t('app.ads.saved')}</span>}
      </div>
      <p className="files-note">{t('app.ads.export_note')}</p>
    </>}
    <Failure error={saving.error ?? checking.error ?? exporting.error} t={t} />

    {validation && <section className="files-card" aria-label={t('app.ads.validation')}>
      <h2>{t('app.ads.validation')}</h2>
      {(['FIX', 'WATCH'] as const).map(wanted => found(wanted).length > 0 && <div key={wanted}>
        <h3><span className={levelPill[wanted]}>{t(levelKeys[wanted])}</span> {found(wanted).length}</h3>
        <ul className="ads-list">{found(wanted).map((finding, index) => <li key={index}>
          {finding.rowId && number.has(finding.rowId)
            ? <button type="button" className="ads-link" onClick={() => document.getElementById('row-' + finding.rowId)?.focus()}>{number.get(finding.rowId)}</button>
            : <strong>{t('app.ads.whole_batch')}</strong>}
          : {finding.message}{finding.matchedMark && <> ({finding.matchedMark})</>}
        </li>)}</ul>
      </div>)}
      <p><span className={levelPill.OK}>{t(levelKeys.OK)}</span> {fill(t('app.ads.clean_rows'), rows.filter(row => !flagged.has(row.id)).length)}</p>
    </section>}

  </div>;

  return <div className="files">
    {product !== 'SP' && <p className="files-note">{t(productKeys[product])}</p>}
    <div className="files-actions">
      <button type="button" className="btn btn-small" onClick={() => { if (!dirty || !rows.length || window.confirm(t('app.ads.discard'))) onClose(); }}>{t('app.ads.back')}</button>
      {exported && <span className="pill pill-success">{t('app.ads.exported')}</span>}
      {saved && setup.rights.write && <button type="button" className="btn" disabled={copying.isPending} onClick={() => copying.mutate()}>{t('app.ads.copy')}</button>}
    </div>
    {exported && <p className="files-note">{t('app.ads.read_only')}</p>}
    <Failure error={copying.error ?? assigning.error} t={t} />
    {exported && saved
      ? <Tabs label={name} items={[
        { id: 'plan', label: t('app.ads.tab_plan'), content: plan },
        { id: 'results', label: t('app.ads.results'), content: <Results t={t} csrf={csrf} path={`${base}/batches/${saved.id}/results`} preview={`${base}/preview` + productQuery(product)}
          write={setup.rights.write} result={results.data ?? null} failed={results.error} rowName={id => number.get(id)} onUploaded={() => { void results.refetch(); }} /> },
      ]} />
      : plan}
  </div>;
}

/** Builds a name from the account's pattern: the server applies the pattern, this only collects the words. */
function NameMaker({ t, csrf, path, pattern, onUse }: { t: Translate; csrf: string; path: string; pattern: string; onUse: (name: string) => void }) {
  const tokens = [...new Set([...pattern.matchAll(/\[([^\][]+)\]/g)].map(found => found[1]))];
  const [values, setValues] = useState<Record<string, string>>({});
  const make = useMutation({ mutationFn: () => write<string>(`${path}/names`, 'POST', values, csrf) });
  return <details>
    <summary>{t('app.ads.name_maker')}</summary>
    <p className="files-note">{pattern}</p>
    <div className="files-fields">
      {tokens.map(token => <label key={token} className="files-field">{token}
        <input value={values[token] ?? ''} onChange={event => setValues(current => ({ ...current, [token]: event.target.value }))} />
      </label>)}
    </div>
    <div className="files-actions">
      <button type="button" className="btn" disabled={make.isPending} onClick={() => make.mutate()}>{t('app.ads.make_name')}</button>
      {make.data && <><code>{make.data}</code><button type="button" className="btn" onClick={() => onUse(make.data)}>{t('app.ads.use_name')}</button></>}
    </div>
    <Failure error={make.error} t={t} />
  </details>;
}

function Target({ t, rows, value, onChange }: { t: Translate; rows: Row[]; value: [string, string]; onChange: (next: [string, string]) => void }) {
  return <>
    <label className="files-field">{t('app.ads.into_campaign')}
      <select value={value[0]} onChange={event => onChange([event.target.value, adGroupNames(rows, event.target.value)[0] ?? ''])}>
        <option value="">{t('app.ads.choose')}</option>
        {campaignNames(rows).map(campaign => <option key={campaign} value={campaign}>{campaign}</option>)}
      </select>
    </label>
    <label className="files-field">{t('app.ads.into_ad_group')}
      <select value={value[1]} onChange={event => onChange([value[0], event.target.value])}>
        <option value="">{t('app.ads.choose')}</option>
        {adGroupNames(rows, value[0]).map(group => <option key={group} value={group}>{group}</option>)}
      </select>
    </label>
  </>;
}

/** The listings of the account, each with its level and whether it is on sale; the server says why one cannot be advertised. */
function SkuPicker({ t, account, rows, onAdd }: { t: Translate; account: string; rows: Row[]; onAdd: (sku: string, campaign: string, adGroup: string) => void }) {
  const [open, setOpen] = useState(false);
  const [typed, setTyped] = useState('');
  const [asked, setAsked] = useState({ q: '', page: 0 });
  const [target, setTarget] = useState<[string, string]>(['', '']);
  const skus = useQuery({
    queryKey: ['ads-skus', account, asked], enabled: open, retry: false,
    queryFn: ({ signal }) => read<SkuPage>(`${accountPath(account)}/skus?` + new URLSearchParams({ q: asked.q, page: String(asked.page) }), signal),
  });
  const search = () => setAsked({ q: typed.trim(), page: 0 });
  return <details onToggle={event => setOpen(event.currentTarget.open)}>
    <summary>{t('app.ads.pick_sku')}</summary>
    <div className="files-fields">
      <Target t={t} rows={rows} value={target} onChange={setTarget} />
      <label className="files-field">{t('app.ads.search_sku')}
        <input value={typed} onChange={event => setTyped(event.target.value)}
          onKeyDown={event => { if (event.key === 'Enter') { event.preventDefault(); search(); } }} />
      </label>
    </div>
    <div className="files-actions"><button type="button" className="btn" onClick={search}>{t('app.ads.search')}</button></div>
    <Failure error={skus.error} t={t} />
    {skus.data && !skus.data.items.length && <p className="files-note">{t('app.ads.no_sku')}</p>}
    {!!skus.data?.items.length && <div className="files-scroll"><table className="files-cards">
      <thead><tr><th scope="col">{t('app.ads.sku')}</th><th scope="col">{t('app.ads.level')}</th><th scope="col">{t('app.ads.live_state')}</th><th scope="col">{t('app.ads.actions')}</th></tr></thead>
      <tbody>{skus.data.items.map(item => <tr key={item.sku}>
        <th scope="row">{item.sku}</th>
        <td data-label={t('app.ads.level')}><span className={levelPill[item.risk]}>{t(levelKeys[item.risk])}</span></td>
        <td data-label={t('app.ads.live_state')}>{item.live ? t('app.ads.live') : t('app.ads.not_live')}</td>
        <td data-label={t('app.ads.actions')}>{item.usable
          ? <button type="button" className="btn btn-small" disabled={!target[0] || !target[1]} aria-label={`${t('app.ads.add')} ${item.sku}`}
            onClick={() => onAdd(item.sku, target[0], target[1])}>{t('app.ads.add')}</button>
          : item.reason}</td>
      </tr>)}</tbody>
    </table></div>}
    {skus.data && skus.data.pages > 1 && <div className="files-actions">
      <button type="button" className="btn btn-small" disabled={asked.page === 0} onClick={() => setAsked({ ...asked, page: asked.page - 1 })}>{t('app.ads.previous')}</button>
      <span>{asked.page + 1} / {skus.data.pages}</span>
      <button type="button" className="btn btn-small" disabled={asked.page + 1 >= skus.data.pages} onClick={() => setAsked({ ...asked, page: asked.page + 1 })}>{t('app.ads.next')}</button>
    </div>}
  </details>;
}

function Paste({ t, rows, matchTypes, onAdd }: { t: Translate; rows: Row[]; matchTypes: string[]; onAdd: (added: Row[]) => void }) {
  const [target, setTarget] = useState<[string, string]>(['', '']);
  const [match, setMatch] = useState('');
  const [negative, setNegative] = useState(false);
  const [text, setText] = useState('');
  const [bad, setBad] = useState<number[]>([]);
  const add = () => {
    const pasted = pasteKeywords(text, { campaign: target[0], adGroup: target[1], matchType: match, negative }, matchTypes);
    onAdd(pasted.rows);
    setBad(pasted.badLines);
    // only the lines that were not added stay, to be corrected
    setText(text.split(/\r?\n/).filter((_, index) => pasted.badLines.includes(index + 1)).join('\n'));
  };
  return <details>
    <summary>{t('app.ads.paste')}</summary>
    <div className="files-fields">
      <Target t={t} rows={rows} value={target} onChange={setTarget} />
      <label className="files-field">{t('app.ads.default_match')}
        <select value={match} onChange={event => setMatch(event.target.value)}>
          <option value="">{t('app.ads.choose')}</option>
          {matchTypes.map(type => <option key={type} value={type}>{type}</option>)}
        </select>
      </label>
    </div>
    <label className="files-check"><input type="checkbox" checked={negative} onChange={event => setNegative(event.target.checked)} />{t('app.ads.paste_negative')}</label>
    <label className="files-field">{t('app.ads.paste_lines')}
      <textarea rows={6} value={text} onChange={event => setText(event.target.value)} />
    </label>
    <div className="files-actions">
      <button type="button" className="btn" disabled={!target[0] || !target[1] || !text.trim()} onClick={add}>{t('app.ads.add_keywords')}</button>
    </div>
    {bad.length > 0 && <p role="alert" className="files-warn">{fill(t('app.ads.bad_lines'), bad.join(', '))}</p>}
  </details>;
}
