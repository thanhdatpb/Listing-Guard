import { useQuery } from '@tanstack/react-query';
import { Maximize2, Minimize2, Monitor, Smartphone } from 'lucide-react';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { Ref } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { ApiError } from '../../api/client';
import type { ListingPage, ListingPreview, Translate } from '../../api/client';
import { FRAME_ADDRESS, read } from '../../preview/protocol';
import type { Ready, Shown } from '../../preview/protocol';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill, get } from '../shared';
import '../files.css';
import { EditorHead, RowChooser } from './head';
import './listing.css';
import './preview.css';

/** The width of the screen each device stands for: the page inside the frame picks its layout by it. */
const WIDTHS = { desktop: 1280, phone: 390 } as const;
type Device = keyof typeof WIDTHS;
/** How long the frame may take to say that it is there. */
const PATIENCE = 10_000;

/**
 * The product page, in a frame of the width of the device, scaled down to the room there is. The frame says when it is there; it is then sent the listing, and
 * sent it again whenever a choice changes.
 */
function ProductFrame({ t, sku, device, preview, layout, marks, focus }: { t: Translate; sku: string; device: Device } & Omit<Shown, 'kind'>) {
  const box = useRef<HTMLDivElement>(null);
  const frame = useRef<HTMLIFrameElement>(null);
  const [room, setRoom] = useState({ width: 0, height: 0 });
  const [ready, setReady] = useState(0);
  const [late, setLate] = useState(false);

  // before the browser can run the frame, or its word could be missed
  useLayoutEffect(() => {
    const listen = (event: MessageEvent) => {
      if (read<Ready>(event, frame.current?.contentWindow, 'listing-preview-ready')) setReady(times => times + 1);
    };
    window.addEventListener('message', listen);
    return () => window.removeEventListener('message', listen);
  }, []);
  useEffect(() => {
    const watcher = new ResizeObserver(([entry]) => setRoom({ width: entry.contentRect.width, height: entry.contentRect.height }));
    if (box.current) watcher.observe(box.current);
    return () => watcher.disconnect();
  }, []);
  useEffect(() => {
    if (ready > 0) return;
    const timer = window.setTimeout(() => setLate(true), PATIENCE);
    return () => window.clearTimeout(timer);
  }, [ready]);
  useEffect(() => {
    const message: Shown = { kind: 'listing-preview-show', preview, layout, marks, focus };
    if (ready > 0) frame.current?.contentWindow?.postMessage(message, window.location.origin);
  }, [ready, preview, layout, marks, focus]);

  const width = WIDTHS[device];
  const scale = room.width > 0 ? Math.min(1, room.width / width) : 1;
  return <>
    {late && ready === 0 && <p role="alert" className="files-error">{t('app.preview.frame.failed')}</p>}
    <div ref={box} className="preview-box" data-device={device}>
      <iframe ref={frame} src={FRAME_ADDRESS} title={fill(t('app.preview.frame.title'), sku)}
        style={{ width, height: room.height / scale, transform: `scale(${scale})` }} />
    </div>
  </>;
}

const ZONES = [{ code: 'TEXT', key: 'app.preview.zone.text' }, { code: 'IMAGE', key: 'app.preview.zone.image' }] as const;

/** What the last check found, by the part of the page it is about. An issue with a place on the page is a button that scrolls to it. */
function Issues({ t, preview, chosen, show, panel }: {
  t: Translate; preview: ListingPreview; chosen: number | undefined; show: (issue: number) => void; panel: Ref<HTMLElement>;
}) {
  const { check, issues, missing } = preview;
  const at = '/listings/' + encodeURIComponent(preview.id);
  return <aside ref={panel} tabIndex={-1} className="editor-side" aria-label={t('app.preview.issues')}>
    <h2 className="editor-side-title">{t('app.preview.issues')}{issues.length > 0 && <> <span className="tab-count">{issues.length}</span></>}</h2>
    <p className={check.state === 'CURRENT' ? 'files-note' : 'files-warn'}>
      {check.level && <span className="listing-chip" data-risk={check.level.code}>{check.level.label}</span>} {check.line}</p>
    {check.sharedLine && <p className="files-warn">{check.sharedLine}</p>}
    {check.state === 'CURRENT' && !check.sharedLine && issues.length === 0 && <p className="files-note">{t('app.preview.issues.none')}</p>}
    {ZONES.map(zone => {
      const found = issues.filter(issue => issue.zone === zone.code);
      return found.length > 0 && <section key={zone.code} className="preview-zone" aria-label={t(zone.key)}>
        <h3>{t(zone.key)}</h3>
        <ul className="listing-rules">{found.map(issue => {
          const severity = issue.level === 'FIX' ? 'severe' : 'caution';
          const text = <>
            <span><span className="listing-chip" data-severity={severity}>{issue.levelLabel}</span> <strong>{issue.field}</strong></span>
            <span>{issue.message}</span>
            {issue.suggestion && <span className="listing-suggestion">{issue.suggestion}</span>}
          </>;
          return <li key={issue.number} className="listing-rule" data-severity={severity}>
            {issue.marked
              ? <button type="button" className="preview-issue" aria-pressed={chosen === issue.number} onClick={() => show(issue.number)}>
                {text}<span className="preview-show">{t('app.preview.issue.show')}</span></button>
              : <div className="preview-issue">{text}{issue.zone === 'TEXT' && <span className="files-note">{t('app.preview.issue.unmarked')}</span>}</div>}
            <Link to={at + (issue.tab === 'IMAGES' ? '/images' : '') + (preview.rows.length > 1 ? '?row=' + issue.row : '')}>{t(issue.tab !== 'IMAGES' ? 'app.preview.issue.content'
              : issue.row === preview.row ? 'app.preview.issue.images' : 'app.preview.issue.images.shared')}</Link>
          </li>;
        })}</ul>
      </section>;
    })}
    {missing.length > 0 && <section className="preview-zone" aria-label={t('app.preview.missing')}>
      <h3>{t('app.preview.missing')}</h3>
      <ul className="preview-missing">{missing.map(line => <li key={line.field}>{line.label}</li>)}</ul>
    </section>}
  </aside>;
}

/**
 * "Xem trước" of a listing (ADR-121): the saved listing as its marketplace would draw it, with the places of the last check marked and its issues beside it. It is
 * only read: every issue leads to the tab where it is put right. The choices stand in the address, so the page can be opened again as it is seen.
 */
export default function PreviewScreen({ t }: { t: Translate }) {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const stage = useRef<HTMLElement>(null);
  const panel = useRef<HTMLElement>(null);
  const [full, setFull] = useState(false);
  const [focus, setFocus] = useState<Shown['focus']>(null);
  const base = '/listings/' + encodeURIComponent(id);
  const row = params.get('row');
  const view = useQuery({
    queryKey: ['listing', 'preview', id, row],
    queryFn: ({ signal }) => get<ListingPreview>(base + '/preview' + (row ? '?' + new URLSearchParams({ row }) : ''), signal),
    placeholderData: previous => previous,
    // kept only while it is on the screen: the listing may have been saved since the tab was open the last time
    gcTime: 0,
    refetchOnWindowFocus: false,
    retry: false,
  });
  // the head of the editor: the same answer the content tab reads
  const listing = useQuery({
    queryKey: ['listing', id],
    queryFn: ({ signal }) => get<ListingPage>(base, signal),
    refetchOnWindowFocus: false,
    retry: false,
  });
  useEffect(() => {
    const changed = () => setFull(document.fullscreenElement !== null && document.fullscreenElement === stage.current);
    document.addEventListener('fullscreenchange', changed);
    return () => document.removeEventListener('fullscreenchange', changed);
  }, []);

  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files"><h1>{t('app.preview.tab')}</h1><section className="state"><p>{t('app.listing.missing')}</p>
      <Link className="primary" data-primary="true" to="/listings">{t('app.listing.back')}</Link></section></div>;
  }
  const back = <Link to={base}>{t('app.images.back')}</Link>;
  if (view.error && !view.data) {
    return <div className="files">{back}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const preview = view.data;
  if (!preview) return <div className="files">{back}<Skeleton label={t('app.web.loading')} /></div>;

  // a choice that is the usual one leaves the address
  const change = (name: string, value: string | null) => setParams(current => {
    const next = new URLSearchParams(current);
    if (value) next.set(name, value);
    else next.delete(name);
    return next;
  }, { replace: true });
  const device: Device = params.get('device') === 'phone' ? 'phone' : 'desktop';
  const layout = preview.layouts.find(choice => choice.code === params.get('layout'))?.code ?? preview.layout;
  const marks = params.get('marks') !== 'off';
  const sku = preview.rows.find(line => line.id === preview.row)?.sku ?? '';
  const show = (issue: number) => {
    change('marks', null);
    setFocus(before => ({ issue, turn: (before?.turn ?? 0) + 1 }));
  };
  const FullIcon = full ? Minimize2 : Maximize2;

  return <div className="files listing editor" aria-busy={view.isFetching}>
    <EditorHead t={t} id={id} page={listing.data} tab="preview" heading={t('app.preview.tab') + ' · ' + sku} />
    <div className="editor-cols">
      <div className="editor-main">
        <p className="files-note">{t('app.preview.saved')}</p>
        {preview.pictureNote && <p className="files-note">{preview.pictureNote}</p>}
        {preview.buttonNote && <p className="files-note">{preview.buttonNote}</p>}
        <section ref={stage} className="preview-stage" aria-label={t('app.preview.tab')}>
          <div className="preview-bar">
            <div role="group" className="preview-devices" aria-label={t('app.preview.device')}>
              <button type="button" className={button} aria-pressed={device === 'desktop'} onClick={() => change('device', null)}>
                <Monitor aria-hidden="true" size={16} />{t('app.preview.device.desktop')}</button>
              <button type="button" className={button} aria-pressed={device === 'phone'} onClick={() => change('device', 'phone')}>
                <Smartphone aria-hidden="true" size={16} />{t('app.preview.device.phone')}</button>
            </div>
            {preview.layouts.length > 0 && <label>{t('app.preview.layout')} <select value={layout ?? ''}
              onChange={event => change('layout', event.target.value === preview.layout ? null : event.target.value)}>
              {preview.layouts.map(choice => <option key={choice.code} value={choice.code}>{choice.label}</option>)}</select></label>}
            {preview.rows.length > 1 && <RowChooser label={t('app.preview.row')} rows={preview.rows} value={preview.row} parent={t('app.preview.row.parent')}
              choose={line => { setFocus(null); change('row', line); }} />}
            <label className="files-check"><input type="checkbox" checked={marks} onChange={event => change('marks', event.target.checked ? null : 'off')} />
              {t('app.preview.marks')}</label>
            {document.fullscreenEnabled && <button type="button" className={button}
              onClick={() => { void (full ? document.exitFullscreen() : stage.current?.requestFullscreen()); }}>
              <FullIcon aria-hidden="true" size={16} />{t(full ? 'app.preview.full.exit' : 'app.preview.full')}</button>}
          </div>
          {!full && <button type="button" className="skip" onClick={() => panel.current?.focus()}>{t('app.preview.skip')}</button>}
          <ProductFrame t={t} sku={sku} device={device} preview={preview} layout={layout} marks={marks} focus={focus} />
        </section>
      </div>
      <Issues t={t} preview={preview} chosen={focus?.issue} show={show} panel={panel} />
    </div>
  </div>;
}
