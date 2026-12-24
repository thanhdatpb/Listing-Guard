import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import type { DesignCheckList, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { Tabs } from '../../ui/Tabs';
import { fill } from '../shared';
import { chosen, keeping, shows, useDesignChecks } from './list';
import type { Row } from './list';
import { SendDesigns } from './send';
import '../files.css';
import '../listing/listing.css';
import './design-check.css';

/** The line every page of the design check shows: what the machine can miss. With the objects of ADR-112 on, a short list of things is looked for. */
export function Caveat({ t, objects = false }: { t: Translate; objects?: boolean }) {
  return <p className="design-check-caveat" role="note">{t(objects ? 'app.designcheck.caveat.objects' : 'app.designcheck.caveat')}</p>;
}

/**
 * "Kiểm thiết kế" (ADR-111, ADR-123): design pictures are sent and checked before any listing exists, and the checks the person sees are listed with their pictures,
 * by what is left to do. The server judges a picture by its bytes, applies its limits, counts and says why a design stands where it does and what comes next; the
 * choice of the list is kept in the address, and nothing in the browser. A seller, who sends no design, sees the ones that were given to them (ADR-124).
 */
export default function DesignCheckScreen({ t, csrf }: { t: Translate; csrf: string }) {
  const client = useQueryClient();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const here = useRef(true);
  const notice = (useLocation().state as { notice?: string } | null)?.notice;
  const view = useDesignChecks(true);
  useEffect(() => {
    here.current = true;
    return () => { here.current = false; };
  }, []);

  // somebody who has no project to send a design to only gets designs
  const gets = view.data?.projects.length === 0;
  const head = <div className="page-head"><h1>{t(gets ? 'app.nav.designs_given' : 'app.designcheck.title')}</h1></div>;
  if (view.error && !view.data) {
    return <div className="files design-check">{head}<ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} /></div>;
  }
  const list = view.data;
  if (!list) return <div className="files design-check">{head}<Skeleton label={t('app.web.loading')} /></div>;

  const word = chosen(params);
  const level = list.filters.some(filter => filter.code === word) ? word : 'ALL';
  const sent = async (only: string | null) => {
    await client.invalidateQueries({ queryKey: ['design-checks'] });
    // one design: its result is what the person waits for, unless they went on to something else meanwhile
    if (only && here.current) void navigate('/design-check/' + encodeURIComponent(only));
  };

  return <div className="files design-check" aria-busy={view.isFetching}>
    {head}
    <p className="files-note">{t(gets ? 'app.designcheck.sub.given' : 'app.designcheck.sub')}</p>
    {notice && <p role="status" className="files-note">{notice}</p>}
    <Caveat t={t} objects={list.objectsOn} />
    {list.canUpload ? <SendDesigns t={t} csrf={csrf} list={list} done={only => { void sent(only); }} />
      : !gets && <p className="files-note">{t('app.designcheck.upload.none')}</p>}

    <section className="files-card" aria-labelledby="design-check-list">
      <h2 id="design-check-list">{t(gets ? 'app.nav.designs_given' : 'app.designcheck.list.heading')}</h2>
      {list.items.length === 0 ? <p className="files-note">{t(gets ? 'app.designcheck.list.empty.given' : 'app.designcheck.list.empty')}</p> : <>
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
  return <ul className="design-list">{rows.map(item => <Design key={item.id} item={item} to={keeping('/design-check/' + encodeURIComponent(item.id), level)} />)}</ul>;
}

/** One design: its picture, where it stands, why, and the one next step. */
function Design({ item, to }: { item: Row; to: string }) {
  return <li>
    <span className="design-list-picture"><img src={'/app-api/design-checks/' + encodeURIComponent(item.id) + '/small'} alt="" loading="lazy" decoding="async"
      onError={event => { event.currentTarget.hidden = true; }} /></span>
    <div className="design-list-words">
      <p><Link className="design-list-name" to={to}>{item.name}</Link> {item.version && <>{item.version} </>}
        <span className="listing-chip" data-risk={item.level}>{item.levelLabel}</span></p>
      <p>{item.why}</p>
      <p className="files-note">{[item.createdAt, item.project, item.uploader].filter(Boolean).join(' · ')}</p>
    </div>
    <Link className="btn btn-small" to={to} aria-label={item.next + ': ' + item.name}>{item.next}</Link>
  </li>;
}
