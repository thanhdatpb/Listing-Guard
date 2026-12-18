import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link, useLocation } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { KeywordColumns, KeywordContext, KeywordLine, KeywordResult, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Tabs } from '../../ui/Tabs';
import { Toast } from '../../ui/Toast';
import { ActionButton } from '../../ui/action';
import { number } from '../../ui/number';
import { button, copySheet, fill, post } from '../shared';
import type { Envelope } from '../shared';
import { PastChecks, PhraseDetail, dated } from './lookup';
import './keywords.css';

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const errorKeys: Record<string, string> = {
  empty: 'app.check.error.empty',
  size: 'app.check.error.size',
  'too-many-phrases': 'app.check.error.toomany',
  'phrase-daily-limit': 'app.check.error.daily',
  'phrase-screening-budget': 'app.check.error.budget',
  'trademark-not-configured': 'app.check.error.nocatalog',
  expired: 'app.check.error.expired',
  mapping: 'app.check.error.mapping',
  quota: 'app.check.error.quota',
  plan: 'app.check.error.plan',
};

const MAX_FILE = 1024 * 1024;

/** How many phrases the box holds, as the person types; the server counts again and refuses what is over. A first line that names columns is not a phrase. */
function countLines(text: string) {
  const lines = text.split(/\r?\n/).filter(line => line.trim() !== '');
  const header = lines.length > 1 && /[,\t;]/.test(lines[0]) && /keyword|phrase|search volume/i.test(lines[0]);
  return lines.length - (header ? 1 : 0);
}

function Rows({ lines, volume, t, onReport, onOpen }: { lines: readonly KeywordLine[]; volume: boolean; t: Translate; onReport: (line: KeywordLine) => void; onOpen: (line: KeywordLine) => void }) {
  if (lines.length === 0) return <p className="keyword-note">{t('app.check.empty')}</p>;
  return <div className="relative max-w-full overflow-x-auto">
    <table className="data-table min-w-[30rem]" aria-label={t('app.check.col.phrase')}>
      <thead><tr>
        <th scope="col">{t('app.check.col.phrase')}</th>
        {volume && <th scope="col">{t('app.check.col.volume')}</th>}
        <th scope="col">{t('app.check.col.match')}</th>
        <th scope="col">{t('app.check.col.reason')}</th>
        <th scope="col"><span className="sr-only">{t('app.check.col.action')}</span></th>
      </tr></thead>
      <tbody>{lines.map((line, index) => <tr key={`${line.phrase}-${index}`}>
        <th scope="row" className="keyword-phrase"><button type="button" className="keyword-open" aria-haspopup="dialog"
          title={fill(t('app.check.detail.open'), line.phrase)} onClick={() => onOpen(line)}>{line.phrase}</button></th>
        {volume && <td>{line.volume == null ? '' : number(line.volume)}</td>}
        <td>{line.match ?? ''}</td>
        <td className="text-ink-muted">{line.reason ?? ''}</td>
        <td className="keyword-links">
          {line.url && <a href={line.url} target="_blank" rel="noreferrer noopener">{t('app.check.uspto')}</a>}
          {line.finding != null && <button type="button" className="btn btn-small btn-quiet" onClick={() => onReport(line)}>{t('app.check.report')}</button>}
        </td>
      </tr>)}</tbody>
    </table>
  </div>;
}

export default function Keywords({ t, csrf }: { t: Translate; csrf: string }) {
  const context = useQuery<KeywordContext>({
    queryKey: ['check-context'],
    queryFn: ({ signal }) => request<Envelope<KeywordContext>>('/check/keywords', { signal }).then(body => body.data),
    retry: false,
  });
  const [text, setText] = useState('');
  const [fileName, setFileName] = useState('');
  const [marketplace, setMarketplace] = useState('');
  const [productType, setProductType] = useState<string | null>(null);
  const [result, setResult] = useState<KeywordResult | null>(null);
  const [group, setGroup] = useState('BLOCK');
  const [problem, setProblem] = useState('');
  const [notice, setNotice] = useState('');
  const [reporting, setReporting] = useState<KeywordLine | null>(null);
  const [reason, setReason] = useState('');
  const [reported, setReported] = useState<ReadonlySet<number>>(new Set());
  const [probe, setProbe] = useState('');
  const [quick, setQuick] = useState('');
  const [opened, setOpened] = useState<KeywordLine | null>(null);
  const client = useQueryClient();
  const [phraseColumn, setPhraseColumn] = useState<string | null>(null);
  const [volumeColumn, setVolumeColumn] = useState<string | null>(null);
  useEffect(() => {
    const timer = setTimeout(() => setProbe(/[,\t]/.test(text.split(/\r?\n/, 1)[0] ?? '') ? text : ''), 400);
    return () => clearTimeout(timer);
  }, [text]);
  const table = useQuery<KeywordColumns>({
    queryKey: ['check-columns', probe],
    queryFn: () => post<KeywordColumns>('/check/keywords/columns', { data: probe }, csrf),
    enabled: probe !== '',
    retry: false,
  });
  const columns = table.data && table.data.columns.length > 1 && probe === text ? table.data : null;

  const ctx = context.data;
  const n = countLines(text);
  const run = useMutation({
    // one phrase from the box at the top, or the pasted list
    mutationFn: (one: string | null) => post<KeywordResult>('/check/keywords', {
      data: one ?? text, marketplace: marketplace || ctx?.marketplace, productType: productType ?? ctx?.productType ?? '',
      ...(one === null && columns && (phraseColumn !== null || volumeColumn !== null) ? { phraseColumn: Number(phraseColumn ?? columns.phrase), volumeColumn: Number(volumeColumn ?? columns.volume) } : {}),
    }, csrf),
    onMutate: () => setProblem(''),
    onSuccess: answer => {
      setResult(answer);
      setReported(new Set());
      setReporting(null);
      setOpened(null);
      void client.invalidateQueries({ queryKey: ['check-past'] });
      setGroup(answer.groups.find(item => item.count > 0)?.code ?? 'BLOCK');
    },
    onError: error => setProblem(error instanceof ApiError ? error.code : 'other'),
  });
  const report = useMutation({
    mutationFn: (line: KeywordLine) => post<{ saved: boolean }>(`/check/keywords/${result?.id}/report`, { position: line.finding, reason }, csrf),
    onSuccess: (_saved, line) => {
      setReported(current => new Set(current).add(line.finding ?? -1));
      setReporting(null);
      setReason('');
      setNotice(t('app.check.report.done'));
    },
    onError: error => setNotice(t(errorKeys[error instanceof ApiError ? error.code : ''] ?? 'app.check.error.other')),
  });

  const readFile = async (file: File | undefined) => {
    if (!file) return;
    if (file.size > MAX_FILE) {
      setProblem('size');
      return;
    }
    setProblem('');
    setFileName(file.name);
    setText(await file.text());
  };
  const sheet = (format: string, which: string) => `/app-api/check/keywords/${result?.id}/sheet?` + new URLSearchParams({ format, group: which });
  const copy = async () => {
    try {
      setNotice(fill(t('app.check.copied'), await copySheet(sheet('tsv', group))));
    } catch {
      setNotice(t('app.check.copy.failed'));
    }
  };

  const { search } = useLocation();
  const title = <h1>{t('app.nav.keywordcheck')}</h1>;
  // the other checks of this address: the sketch of this screen has no row of tabs, so they are links at the top right
  const header = <header className="page-head">
    <div>{title}{ctx && ctx.state !== 'DISABLED' && <p title={fill(t('app.check.sub'), number(ctx.maxPhrases))}>{fill(t('app.check.sub'), number(ctx.maxPhrases))}</p>}</div>
    <nav className="page-actions" aria-label={t('app.check.tabs')}>
      <Link className="btn btn-small btn-quiet" to={{ pathname: '/check', search }}>{t('app.check.tab.listing')}</Link>
      <Link className="btn btn-small btn-quiet" to="/check/reaudit">{t('app.check.tab.reaudit')}</Link>
      <Link className="btn btn-small btn-quiet" to="/check/history">{t('app.check.tab.history')}</Link>
    </nav>
  </header>;

  if (context.error && !ctx) {
    return <div className="page">{header}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void context.refetch(); } }} /></div>;
  }
  if (!ctx) return <div className="page">{header}<Skeleton label={t('app.web.loading')} /></div>;
  if (ctx.state === 'DISABLED') {
    return <div className="page">{header}<section className="state"><p>{t('app.check.state.disabled')}</p>
      <Link className="primary" data-primary="true" to="/">{t('app.web.home')}</Link></section></div>;
  }

  const over = n > ctx.maxPhrases;
  const clear = result?.groups.find(item => item.code === 'CLEAR');
  const hasVolume = result?.groups.some(item => item.rows.some(line => line.volume != null)) ?? false;
  const results = result
    ? <section className="panel keyword-results">
      <p className="keyword-date">{dated(result.catalogDate, t)}</p>
      <Tabs label={t('app.check.groups')} selected={group} onSelect={setGroup}
        end={clear && clear.count > 0 ? <a className={button} href={sheet('csv', 'CLEAR')} download>{fill(t('app.check.download'), number(clear.count))}</a> : undefined}
        items={result.groups.map(item => ({
          id: item.code, count: item.count, label: item.label,
          content: <Rows lines={item.rows} volume={hasVolume} t={t} onReport={line => { setReporting(line); setReason(''); }} onOpen={setOpened} />,
        }))} />
      {reporting && !reported.has(reporting.finding ?? -1) && <form className="keyword-report" onSubmit={event => { event.preventDefault(); report.mutate(reporting); }}>
        <label className="grid min-w-48 flex-1 gap-1">{fill(t('app.check.report.reason'), reporting.phrase)}
          <input className="control" value={reason} maxLength={200} required onChange={event => setReason(event.target.value)} />
        </label>
        <button type="submit" className={button} disabled={report.isPending || reason.trim() === ''}>{t('app.check.report.send')}</button>
        <ActionButton kind="text" action={{ label: t('app.listings.cancel'), run: () => setReporting(null) }} />
      </form>}
      <div className="table-foot">
        <div>
          <p className="m-0">{fill(t('app.check.summary'), number(result.summary.phrases), number(result.summary.duplicates), number(result.summary.dropped))}</p>
          <p className="m-0" role="note">{result.disclaimer}</p>
        </div>
        <button type="button" className="btn btn-small btn-quiet" onClick={() => { void copy(); }}>{t('app.check.copy')}</button>
      </div>
    </section>
    : <section className="panel panel-pad"><h2>{t('app.check.waiting')}</h2><p className="text-ink-muted">{t('app.check.waiting.detail')}</p></section>;

  return <div className="page" aria-busy={run.isPending}>
    {header}
    <form className="panel panel-pad keyword-quick" onSubmit={event => { event.preventDefault(); if (quick.trim() !== '') run.mutate(quick.trim()); }}>
      <label>{t('app.check.quick')}
        <input className="control" value={quick} maxLength={500} spellCheck={false} onChange={event => setQuick(event.target.value)} />
      </label>
      <button type="submit" className={button} disabled={quick.trim() === '' || run.isPending}>{t('app.check.quick.run')}</button>
    </form>
    <div className="keyword-cols">
      <form className="panel panel-pad" onSubmit={event => { event.preventDefault(); if (n > 0 && !over) run.mutate(null); }}>
        <h2>{t('app.check.list.title')}</h2>
        <p className="text-ink-muted">{t('app.check.list.hint')}</p>
        <label><span className="sr-only">{t('app.check.list.label')}</span>
          <textarea className="control keyword-text" value={text} spellCheck={false} onChange={event => { setText(event.target.value); setFileName(''); setPhraseColumn(null); setVolumeColumn(null); }}
            onDragOver={event => event.preventDefault()} onDrop={event => { event.preventDefault(); void readFile(event.dataTransfer.files[0]); }} />
        </label>
        <div className="flex flex-wrap items-center gap-2">
          <label className="btn btn-small btn-quiet file-button">{t('app.check.file')}
            <input type="file" accept=".csv,.tsv,.txt,text/csv,text/plain" className="sr-only" onChange={event => { void readFile(event.target.files?.[0]); event.target.value = ''; }} />
          </label>
          {fileName && <span className="text-ink-muted">{fill(t('app.check.file.read'), fileName)}</span>}
        </div>
        {columns && <fieldset className="grid gap-2 rounded-md border border-border p-3"><legend>{t('app.check.columns')}</legend>
          <label className="grid gap-1">{t('app.check.columns.phrase')}
            <select className="control" value={phraseColumn ?? String(columns.phrase)} onChange={event => setPhraseColumn(event.target.value)}>
              {columns.phrase < 0 && <option value="-1">{t('app.check.columns.none')}</option>}
              {columns.columns.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
            </select>
          </label>
          <label className="grid gap-1">{t('app.check.columns.volume')}
            <select className="control" value={volumeColumn ?? String(columns.volume)} onChange={event => setVolumeColumn(event.target.value)}>
              <option value="-1">{t('app.check.columns.none')}</option>
              {columns.columns.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
            </select>
          </label>
        </fieldset>}
        <label className="keyword-choice">{t('app.check.field.type')}
          <select className="control" value={productType ?? ctx.productType} onChange={event => setProductType(event.target.value)}>
            {ctx.productTypes.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>
        {ctx.marketplaces.length > 1 && <label className="keyword-choice">{t('app.check.field.marketplace')}
          <select className="control" value={marketplace || ctx.marketplace} onChange={event => setMarketplace(event.target.value)}>
            {ctx.marketplaces.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>}
        <p className={over ? 'font-semibold text-danger' : 'sr-only'} role="status">
          {over ? fill(t('app.check.count.over'), number(ctx.maxPhrases)) : fill(t('app.check.count'), number(n), number(ctx.maxPhrases))}
        </p>
        {problem && <p className="text-danger" role="alert">{t(errorKeys[problem] ?? 'app.check.error.other')}</p>}
        <button type="submit" className="primary w-full" data-primary="true" disabled={n === 0 || over || run.isPending}>
          {run.isPending ? t('app.check.run.busy') : fill(t('app.check.run'), number(n))}
        </button>
      </form>
      <div className="min-w-0">
        {notice && <Toast message={notice} dismiss={{ label: t('app.web.close'), run: () => setNotice('') }} />}
        {results}
      </div>
    </div>
    <PastChecks t={t} />
    {opened && result && <PhraseDetail id={result.id} row={opened.row} phrase={opened.phrase} t={t} onClose={() => setOpened(null)} />}
  </div>;
}
