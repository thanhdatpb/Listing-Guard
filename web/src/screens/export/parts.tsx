import { Link, useSearchParams } from 'react-router';
import { send } from '../../api/client';
import type { ExportPlan, Translate } from '../../api/client';

/** Saves the answer of the server as the file it names. */
export async function download(path: string, choice: object, csrf: string) {
  const response = await send(path, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(choice),
  }, csrf);
  const name = /filename="([^"]+)"/.exec(response.headers.get('Content-Disposition') ?? '')?.[1] ?? 'export';
  const address = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = address;
  link.download = name;
  link.click();
  URL.revokeObjectURL(address);
  return name;
}

// Every key is written in full: the Java test of the message bundles finds the keys by scanning the sources.
const tabs = [
  { path: '/export', key: 'app.export.tab.file' },
  { path: '/export/changes', key: 'app.export.tab.changes' },
  { path: '/export/posted', key: 'app.export.tab.posted' },
  { path: '/export/feed-report', key: 'app.feed.title' },
  { path: '/export/files', key: 'app.files.tab' },
] as const;

/** The parts of "Xuất file". {@code sets} is false where sets are not exported, and then there is no list of their changes. */
export function ExportTabs({ current, sets, t }: { current: string; sets: boolean; t: Translate }) {
  const [params] = useSearchParams();
  const project = params.get('project');
  const search = project ? '?' + new URLSearchParams({ project }) : '';
  return <nav className="files-actions" aria-label={t('app.export.tabs')}>
    {tabs.filter(tab => sets || tab.path !== '/export/changes').map(tab =>
      <Link key={tab.path} className="files-tab" to={tab.path + search} aria-current={tab.path === current ? 'page' : undefined}>{t(tab.key)}</Link>)}
  </nav>;
}

export function Radios({ legend, name, options, value, onChange }: {
  legend: string; name: string; options: ExportPlan['media']; value: string; onChange: (code: string) => void;
}) {
  return <fieldset className="files-field">
    <legend>{legend}</legend>
    {options.map(option => <label className="files-check" key={option.code}>
      <input type="radio" name={name} value={option.code} checked={option.code === value} disabled={option.disabled} onChange={() => onChange(option.code)} />
      {option.label}
    </label>)}
  </fieldset>;
}
