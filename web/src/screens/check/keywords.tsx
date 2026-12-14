import { useMutation, useQuery } from '@tanstack/react-query';
import { ShieldAlert, ShieldQuestion, ShieldCheck } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { KeywordColumns, KeywordContext, KeywordLine, KeywordResult, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Tabs } from '../../ui/Tabs';
import { Toast } from '../../ui/Toast';
import { ActionButton } from '../../ui/action';
import { button, copySheet, field, fill, post } from '../shared';
import type { Envelope } from '../shared';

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

const icons = { BLOCK: ShieldAlert, REVIEW: ShieldQuestion, CLEAR: ShieldCheck } as const;
const MAX_FILE = 1024 * 1024;

/** How many phrases the box holds, as the person types; the server counts again and refuses what is over. A first line that names columns is not a phrase. */
function countLines(text: string) {
  const lines = text.split(/\r?\n/).filter(line => line.trim() !== '');
  const header = lines.length > 1 && /[,\t;]/.test(lines[0]) && /keyword|phrase|search volume/i.test(lines[0]);
  return lines.length - (header ? 1 : 0);
}

function Rows({ lines, volume, t, onReport }: { lines: readonly KeywordLine[]; volume: boolean; t: Translate; onReport: (line: KeywordLine) => void }) {
  if (lines.length === 0) return <p className="m-0 text-ink-muted">{t('app.check.empty')}</p>;
  return <div className="max-w-full overflow-x-auto rounded-md border border-border">
    <table className="w-full min-w-[30rem] text-left" aria-label={t('app.check.col.phrase')}>
      <thead><tr>
        <th scope="col" className="p-2">{t('app.check.col.phrase')}</th>
        {volume && <th scope="col">{t('app.check.col.volume')}</th>}
        <th scope="col">{t('app.check.col.match')}</th>
        <th scope="col">{t('app.check.col.reason')}</th>
        <th scope="col"><span className="sr-only">{t('app.check.col.action')}</span></th>
      </tr></thead>
      <tbody>{lines.map((line, index) => <tr key={`${line.phrase}-${index}`} className="border-t border-border align-top">
        <th scope="row" className="p-2 font-normal">{line.phrase}</th>
        {volume && <td className="pr-2">{line.volume ?? ''}</td>}
        <td className="pr-2">{line.match ?? ''}</td>
        <td className="pr-2">{line.reason ?? ''}
          {line.url && <> · <a href={line.url} target="_blank" rel="noreferrer noopener">{t('app.check.uspto')}</a></>}
        </td>
        <td className="pr-2">{line.finding != null && <ActionButton kind="text" action={{ label: t('app.check.report'), run: () => onReport(line) }} />}</td>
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
    mutationFn: () => post<KeywordResult>('/check/keywords', {
      data: text, marketplace: marketplace || ctx?.marketplace, productType: productType ?? ctx?.productType ?? '',
      ...(columns && (phraseColumn !== null || volumeColumn !== null) ? { phraseColumn: Number(phraseColumn ?? columns.phrase), volumeColumn: Number(volumeColumn ?? columns.volume) } : {}),
    }, csrf),
    onMutate: () => setProblem(''),
    onSuccess: answer => {
      setResult(answer);
      setReported(new Set());
      setReporting(null);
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

  if (context.error && !ctx) {
    return <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void context.refetch(); } }} />;
  }
  if (!ctx) return <Skeleton label={t('app.web.loading')} />;
  if (ctx.state === 'DISABLED') {
    return <section className="state"><p>{t('app.check.state.disabled')}</p><Link className="primary" data-primary="true" to="/">{t('app.web.home')}</Link></section>;
  }

  const over = n > ctx.maxPhrases;
  const clear = result?.groups.find(item => item.code === 'CLEAR');
  const hasVolume = result?.groups.some(item => item.rows.some(line => line.volume != null)) ?? false;
  const results = result
    ? <div className="grid min-w-0 gap-3">
      <p className="m-0 text-ink-muted">{fill(t('app.check.summary'), result.summary.phrases, result.summary.duplicates, result.summary.dropped)}</p>
      <p className="m-0" role="note">{result.disclaimer}</p>
      <Tabs label={t('app.check.groups')} selected={group} onSelect={setGroup} items={result.groups.map(item => {
        const Icon = icons[item.code as keyof typeof icons] ?? ShieldQuestion;
        return {
          id: item.code, count: item.count, label: item.label,
          content: <div className="grid gap-3">
            <p className="m-0 inline-flex items-center gap-2 text-ink-muted"><Icon aria-hidden="true" size={16} />{item.label}</p>
            <Rows lines={item.rows} volume={hasVolume} t={t} onReport={line => { setReporting(line); setReason(''); }} />
          </div>,
        };
      })} />
      {reporting && !reported.has(reporting.finding ?? -1) && <form className="flex flex-wrap items-end gap-2 rounded-md border border-border p-3"
        onSubmit={event => { event.preventDefault(); report.mutate(reporting); }}>
        <label className="grid min-w-48 flex-1 gap-1">{fill(t('app.check.report.reason'), reporting.phrase)}
          <input className={field} value={reason} maxLength={200} required onChange={event => setReason(event.target.value)} />
        </label>
        <button type="submit" className={button} disabled={report.isPending || reason.trim() === ''}>{t('app.check.report.send')}</button>
        <ActionButton kind="text" action={{ label: t('app.listings.cancel'), run: () => setReporting(null) }} />
      </form>}
      <div className="flex flex-wrap items-center gap-2">
        {clear && clear.count > 0 && <a className={button} href={sheet('csv', 'CLEAR')} download>{fill(t('app.check.download'), clear.count)}</a>}
        <ActionButton action={{ label: t('app.check.copy'), run: () => { void copy(); } }} />
      </div>
    </div>
    : <section className="grid justify-items-start gap-2 rounded-lg border border-border p-4"><h2>{t('app.check.waiting')}</h2><p>{t('app.check.waiting.detail')}</p></section>;

  return <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]" aria-busy={run.isPending}>
    <form className="grid min-w-0 content-start gap-3" onSubmit={event => { event.preventDefault(); if (n > 0 && !over) run.mutate(); }}>
      <h2 className="m-0">{t('app.check.list.title')}</h2>
      <p className="m-0 text-ink-muted">{t('app.check.list.hint')}</p>
      <label className="grid gap-1">{t('app.check.list.label')}
        <textarea className={`${field} min-h-48 font-mono`} value={text} spellCheck={false} onChange={event => { setText(event.target.value); setFileName(''); setPhraseColumn(null); setVolumeColumn(null); }}
          onDragOver={event => event.preventDefault()} onDrop={event => { event.preventDefault(); void readFile(event.dataTransfer.files[0]); }} />
      </label>
      <label className="grid gap-1">{t('app.check.file')}
        <input type="file" accept=".csv,.tsv,.txt,text/csv,text/plain" className={field} onChange={event => { void readFile(event.target.files?.[0]); event.target.value = ''; }} />
      </label>
      {fileName && <p className="m-0 text-ink-muted">{fill(t('app.check.file.read'), fileName)}</p>}
      {columns && <fieldset className="grid gap-2 rounded-md border border-border p-3"><legend>{t('app.check.columns')}</legend>
        <label className="grid gap-1">{t('app.check.columns.phrase')}
          <select className={field} value={phraseColumn ?? String(columns.phrase)} onChange={event => setPhraseColumn(event.target.value)}>
            {columns.phrase < 0 && <option value="-1">{t('app.check.columns.none')}</option>}
            {columns.columns.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>
        <label className="grid gap-1">{t('app.check.columns.volume')}
          <select className={field} value={volumeColumn ?? String(columns.volume)} onChange={event => setVolumeColumn(event.target.value)}>
            <option value="-1">{t('app.check.columns.none')}</option>
            {columns.columns.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
          </select>
        </label>
      </fieldset>}
      <label className="grid gap-1">{t('app.check.field.type')}
        <select className={field} value={productType ?? ctx.productType} onChange={event => setProductType(event.target.value)}>
          {ctx.productTypes.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
      <label className="grid gap-1">{t('app.check.field.marketplace')}
        <select className={field} value={marketplace || ctx.marketplace} onChange={event => setMarketplace(event.target.value)}>
          {ctx.marketplaces.map(option => <option key={option.code} value={option.code}>{option.label}</option>)}
        </select>
      </label>
      <p className={`m-0 ${over ? 'font-semibold text-danger' : 'text-ink-muted'}`} role="status">
        {over ? fill(t('app.check.count.over'), ctx.maxPhrases) : fill(t('app.check.count'), n, ctx.maxPhrases)}
      </p>
      {problem && <p className="m-0 text-danger" role="alert">{t(errorKeys[problem] ?? 'app.check.error.other')}</p>}
      <div><button type="submit" className="primary" data-primary="true" disabled={n === 0 || over || run.isPending}>
        {run.isPending ? t('app.check.run.busy') : fill(t('app.check.run'), n)}
      </button></div>
    </form>
    <div className="min-w-0">
      {notice && <Toast message={notice} dismiss={{ label: t('app.web.close'), run: () => setNotice('') }} />}
      {results}
    </div>
  </div>;
}
