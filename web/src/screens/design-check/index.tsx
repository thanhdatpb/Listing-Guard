import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import type { DesignCheckList, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Tabs } from '../../ui/Tabs';
import { fill } from '../shared';
import { keeping, shows, useDesignChecks } from './list';
import { SendDesigns } from './send';
import '../files.css';
import '../listing/listing.css';
import './design-check.css';

/** The line every page of the design check shows: what is not checked in a picture. With the objects of ADR-112 on, a short list of things is looked for. */
export function Caveat({ t, objects = false }: { t: Translate; objects?: boolean }) {
  return <p className="design-check-caveat" role="note">{t(objects ? 'app.designcheck.caveat.objects' : 'app.designcheck.caveat')}</p>;
}

/**
 * "Kiểm thiết kế" (ADR-111): design pictures are sent and checked before any listing exists, and the checks the person sees are listed, by level and those that
 * are not fully checked yet. The server judges a picture by its bytes, applies its limits, counts and says what the person may do; the choice of the list is kept
 * in the address, and nothing in the browser.
 */
export default function DesignCheckScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const client = useQueryClient();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const here = useRef(true);
  const view = useDesignChecks(true);
  useEffect(() => {
    here.current = true;
    return () => { here.current = false; };
  }, []);

  const head = <div className="page-head"><h1>{t('app.designcheck.title')}</h1></div>;
  if (view.error && !view.data) {
    return <div className="files design-check">{head}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const list = view.data;
  if (!list) return <div className="files design-check">{head}<Skeleton label={t('app.web.loading')} /></div>;

  const wanted = params.get('level') ?? '';
  const level = list.filters.some(filter => filter.code === wanted) ? wanted : 'ALL';
  const sent = async (only: string | null) => {
    await client.invalidateQueries({ queryKey: ['design-checks'] });
    // one design: its result is what the person waits for, unless they went on to something else meanwhile
    if (only && here.current) void navigate('/design-check/' + encodeURIComponent(only));
  };

  return <div className="files design-check" aria-busy={view.isFetching}>
    {head}
    <p className="files-note">{t('app.designcheck.sub')}</p>
    <Caveat t={t} objects={list.objectsOn} />
    {list.canUpload ? <SendDesigns t={t} csrf={csrf} list={list} done={only => { void sent(only); }} /> : <p className="files-note">{t('app.designcheck.upload.none')}</p>}

    <section className="files-card" aria-labelledby="design-check-list">
      <h2 id="design-check-list">{t('app.designcheck.list.heading')}</h2>
      {list.items.length === 0 ? <p className="files-note">{t('app.designcheck.list.empty')}</p> : <>
        {list.cut && <p className="files-note">{fill(t('app.designcheck.list.cut'), list.newest)}</p>}
        <Tabs label={t('app.designcheck.list.filter')} selected={level} onSelect={code => setParams(code === 'ALL' ? {} : { level: code }, { replace: true })}
          items={list.filters.map(filter => ({ id: filter.code, label: filter.label, count: filter.count,
            content: filter.code === level ? <Checks t={t} list={list} level={level} /> : null }))} />
      </>}
    </section>
  </div>;
}

function Checks({ t, list, level }: { t: Translate; list: DesignCheckList; level: string }) {
  const rows = list.items.filter(item => shows(level, item));
  if (rows.length === 0) return <p className="files-note">{t('app.designcheck.list.none_here')}</p>;
  const uploaders = list.items.some(item => item.uploader);
  return <table className="files-cards">
    <thead><tr>
      <th scope="col">{t('app.designcheck.col.name')}</th>
      <th scope="col">{t('app.designcheck.col.project')}</th>
      <th scope="col">{t('app.designcheck.col.level')}</th>
      <th scope="col">{t('app.designcheck.col.read')}</th>
      <th scope="col">{t('app.designcheck.col.when')}</th>
      {uploaders && <th scope="col">{t('app.designcheck.col.uploader')}</th>}
    </tr></thead>
    <tbody>{rows.map(item => <tr key={item.id}>
      <td><Link to={keeping('/design-check/' + encodeURIComponent(item.id), level)}>{item.name}</Link></td>
      <td data-label={t('app.designcheck.col.project')}>{item.project}</td>
      <td data-label={t('app.designcheck.col.level')}><span className="listing-chip" data-risk={item.level}>{item.levelLabel}</span>
        {item.unfinished && <> <span className="design-check-unread">{t('app.designcheck.filter.unfinished')}</span></>}</td>
      <td data-label={t('app.designcheck.col.read')}><span className={item.readFull ? undefined : 'design-check-unread'}>{item.readLabel}</span></td>
      <td data-label={t('app.designcheck.col.when')}>{item.createdAt}</td>
      {uploaders && <td data-label={t('app.designcheck.col.uploader')}>{item.uploader ?? '—'}</td>}
    </tr>)}</tbody>
  </table>;
}
