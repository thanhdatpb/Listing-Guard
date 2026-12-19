import { useMutation } from '@tanstack/react-query';
import { Link } from 'react-router';
import type { Translate } from '../../api/client';
import { fill } from '../shared';
import { upload } from './api';
import type { Upload } from './api';
import { Failure, SheetFields, SheetRows, useSheet } from './parts';

type Props = {
  t: Translate; csrf: string; path: string; preview: string; write: boolean; result: Upload | null; failed: unknown; rowName: (id: string) => string | undefined; onUploaded: () => void;
};

/** The file the Ads console answers with: its errors are put on the rows of the plan, and what cannot be placed is listed here. */
export function Results({ t, csrf, path, preview, write, result, failed, rowName, onUploaded }: Props) {
  const sheet = useSheet(preview, csrf);
  const send = useMutation({
    mutationFn: () => {
      const form = new FormData();
      form.set('file', sheet.choice.file!);
      return upload<Upload>(`${path}?` + new URLSearchParams({ sheet: sheet.preview.data!.sheet, headerRow: String(sheet.choice.headerRow) }), form, csrf);
    },
    onSuccess: onUploaded,
  });
  const lines = (resolution: string) => result?.rows.filter(line => line.resolution === resolution) ?? [];
  const list = (resolution: string, title: string) => lines(resolution).length > 0 && <div>
    <h3>{title}</h3>
    <ul className="ads-list">{lines(resolution).map(line => <li key={line.fileRow}>
      {fill(t('app.ads.file_row'), line.fileRow)}{line.rowId && <> · <strong>{rowName(line.rowId)}</strong></>}: {[line.code, line.message].filter(Boolean).join(' · ')}
      {line.hint && <> · <em>{t('app.hint.label')}: {line.hint}</em></>}
      {line.code && result?.canAddHint && <> · <Link to={'/projects/hints?' + new URLSearchParams({ scope: 'ADS_RESULTS', code: line.code, project: result.project ?? '' })}>{t('app.hint.add')}</Link></>}
    </li>)}</ul>
  </div>;

  return <section className="files-card" aria-label={t('app.ads.results')}>
    <h2>{t('app.ads.results')}</h2>
    {write && <form className="files-fields" onSubmit={event => { event.preventDefault(); send.mutate(); }}>
      <SheetFields t={t} sheet={sheet} />
      <button type="submit" className="btn" disabled={!sheet.preview.data || send.isPending}>{t('app.ads.upload_results')}</button>
    </form>}
    {sheet.preview.data && <SheetRows t={t} preview={sheet.preview.data} />}
    <Failure error={sheet.preview.error ?? send.error ?? failed} t={t} />
    {result && <>
      <p role="status">{fill(t('app.ads.result_counts'), lines('MATCHED').length, lines('UNMATCHED').length, lines('AMBIGUOUS').length)}</p>
      {list('MATCHED', t('app.ads.matched'))}
      {list('UNMATCHED', t('app.ads.unmatched'))}
      {list('AMBIGUOUS', t('app.ads.ambiguous'))}
    </>}
  </section>;
}
