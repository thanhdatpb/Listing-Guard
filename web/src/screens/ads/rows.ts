import type { Entity, Product, Row } from './api';

/** A new row of a plan. A field that does not belong to the entity stays empty: the server refuses it otherwise. */
export function newRow(entity: Entity, over: Partial<Row> = {}): Row {
  return {
    id: crypto.randomUUID(), entity, operation: 'CREATE', campaign: '', adGroup: null, sku: null, keyword: null, matchType: null, negative: false,
    bid: null, budget: null, startDate: null, endDate: null, targeting: null, biddingStrategy: null, state: 'PAUSED', extra: {}, ...over,
  };
}

/** The typed fields that say which target a row is: an Update keeps them to find its ID. */
const identity = ['targetingExpression', 'audienceId'];

/** Turns a row into an Update or back. An Update changes only bid, budget and state, so the other settings are cleared. */
export function withOperation(row: Row, operation: Row['operation'], product: Product = 'SP'): Row {
  if (operation === 'CREATE') {
    return { ...row, operation, state: row.state ?? 'PAUSED', targeting: product === 'SP' && row.entity === 'CAMPAIGN' ? 'MANUAL' : null };
  }
  const extra = Object.fromEntries(Object.entries(row.extra).filter(([field]) => identity.includes(field)));
  return { ...row, operation, state: null, startDate: null, endDate: null, targeting: null, biddingStrategy: null, extra };
}

/** An amount typed or pasted with a decimal point; anything else is no amount, never a guess. */
export function amount(text: string): number | null {
  const value = text.trim();
  return /^\d+(\.\d+)?$/.test(value) ? Number(value) : null;
}

export type Pasted = { rows: Row[]; badLines: number[] };

/**
 * Lines copied from a spreadsheet: keyword, then optional match type and bid, separated by tabs. A line whose bid is not a number with a decimal point
 * is not added; its number is returned so that the person fixes it.
 */
export function pasteKeywords(text: string, into: { campaign: string; adGroup: string; matchType: string; negative: boolean }, matchTypes: string[]): Pasted {
  const rows: Row[] = [];
  const badLines: number[] = [];
  text.split(/\r?\n/).forEach((line, index) => {
    const [keyword = '', match = '', bid = ''] = line.split('\t').map(cell => cell.trim());
    if (!keyword) return;
    const value = amount(bid);
    if (bid && value === null) {
      badLines.push(index + 1);
      return;
    }
    const known = matchTypes.find(type => type.toLowerCase() === match.toLowerCase());
    rows.push(newRow('KEYWORD', {
      campaign: into.campaign, adGroup: into.adGroup, keyword, matchType: (known ?? match) || into.matchType || null,
      negative: into.negative, bid: into.negative ? null : value,
    }));
  });
  return { rows, badLines };
}

/** The names a child row can point at: those of the plan's own rows. */
export const campaignNames = (rows: Row[]) => [...new Set(rows.map(row => row.campaign).filter(Boolean))];
export const adGroupNames = (rows: Row[], campaign: string) =>
  [...new Set(rows.filter(row => row.campaign === campaign).map(row => row.adGroup ?? '').filter(Boolean))];
