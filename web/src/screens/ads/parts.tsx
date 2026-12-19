import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import type { Translate } from '../../api/client';
import { reason, upload } from './api';
import type { Preview, Product } from './api';

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
export const levelKeys = { FIX: 'app.ads.fix', WATCH: 'app.ads.watch', OK: 'app.ads.ok', UNCHECKED: 'app.ads.unchecked' } as const;
export const bidKeys = { LOW: 'app.ads.bid_low', SUGGESTED: 'app.ads.bid_suggested', HIGH: 'app.ads.bid_high' } as const;

export const productKeys: Record<Product, string> = { SP: 'app.ads.product_sp', SB: 'app.ads.product_sb', SD: 'app.ads.product_sd' };

export function Failure({ error, t }: { error: unknown; t: Translate }) {
  if (!error) return null;
  return <p role="alert" className="files-error">{reason(error) || t('app.web.failed')}</p>;
}

export type Choice = { file: File | null; sheet: string; headerRow: number };
export const noFile: Choice = { file: null, sheet: '', headerRow: 1 };

/** A first look at an XLSX file: which sheet, which row holds the headers, and how the server would read each column. Nothing is stored. */
export function useSheet(path: string, csrf: string) {
  const [choice, setChoice] = useState<Choice>(noFile);
  const { file, sheet, headerRow } = choice;
  const preview = useQuery({
    queryKey: ['ads-preview', path, file?.name, file?.size, file?.lastModified, sheet, headerRow], enabled: !!file, retry: false, gcTime: 0, staleTime: Infinity,
    queryFn: () => {
      const form = new FormData();
      form.set('file', file!);
      return upload<Preview>(path + (path.includes('?') ? '&' : '?') + new URLSearchParams({ ...(sheet ? { sheet } : {}), headerRow: String(headerRow) }), form, csrf);
    },
  });
  return { choice, setChoice, preview };
}

export function SheetFields({ t, sheet }: { t: Translate; sheet: ReturnType<typeof useSheet> }) {
  const { choice, setChoice, preview } = sheet;
  return <>
    <label className="files-field">{t('app.ads.file')}
      <input type="file" accept=".xlsx" onChange={event => setChoice({ file: event.target.files?.[0] ?? null, sheet: '', headerRow: 1 })} />
    </label>
    {preview.data && <label className="files-field">{t('app.ads.sheet')}
      <select value={preview.data.sheet} onChange={event => setChoice({ ...choice, sheet: event.target.value })}>
        {preview.data.sheets.map(name => <option key={name} value={name}>{name}</option>)}
      </select>
    </label>}
    {choice.file && <label className="files-field">{t('app.ads.header_row')}
      <input type="number" min="1" value={choice.headerRow} onChange={event => setChoice({ ...choice, headerRow: Math.max(1, Number(event.target.value) || 1) })} />
    </label>}
  </>;
}

/** The first rows as the file holds them, so that the header row is chosen by looking. */
export function SheetRows({ t, preview }: { t: Translate; preview: Preview }) {
  return <div className="files-scroll"><table aria-label={t('app.ads.first_rows')}>
    <tbody>{preview.rows.map((cells, index) => <tr key={index} aria-current={index + 1 === preview.headerRow ? 'true' : undefined}>
      <th scope="row">{index + 1}</th>
      {cells.map((cell, column) => <td key={column}>{cell}</td>)}
    </tr>)}</tbody>
  </table></div>;
}
