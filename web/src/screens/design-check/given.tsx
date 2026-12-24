import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import type { DesignsGiven, Translate } from '../../api/client';
import { get } from '../shared';
import { Attach } from './attach';
import type { Said } from './attach';
import '../files.css';
import '../listing/listing.css';
import './design-check.css';

/**
 * "Thiết kế mới được giao" on "Listing" (ADR-124): the designs a seller was given and did not use yet, each with a new listing made of it, or the SKU of a listing it
 * is attached to. It has a request of its own, so the list does not wait for it, and draws nothing while there is no design or when the request fails.
 */
export default function DesignsGivenLine({ t, csrf }: { t: Translate; csrf: string }) {
  const client = useQueryClient();
  const [open, setOpen] = useState('');
  const [said, setSaid] = useState<Said>(null);
  const view = useQuery({
    queryKey: ['design-checks', 'given'],
    queryFn: ({ signal }) => get<DesignsGiven>('/design-checks/given', signal),
    retry: false,
  });
  const given = view.data;
  if (!said && (!given || given.count === 0)) return null;
  const changed = () => {
    void client.invalidateQueries({ queryKey: ['design-checks'] });
    void client.invalidateQueries({ queryKey: ['nav'] });
  };
  const used = () => {
    setOpen('');
    changed();
    void client.invalidateQueries({ queryKey: ['listings'] });
  };
  return <section className="files files-card design-given" aria-labelledby={given?.count ? 'design-given' : undefined}>
    {said && <p role={said.error ? 'alert' : 'status'} className={said.error ? 'files-error' : 'files-note'}>{said.text}</p>}
    {given && given.count > 0 && <>
      <h2 id="design-given">{given.label}</h2>
      <ul className="design-list">{given.items.map(item => {
        const page = '/design-check/' + encodeURIComponent(item.id);
        const shown = open === item.id;
        return <li key={item.id}>
          <span className="design-list-picture"><img src={'/app-api/design-checks/' + encodeURIComponent(item.id) + '/small'} alt="" loading="lazy" decoding="async"
            onError={event => { event.currentTarget.hidden = true; }} /></span>
          <div className="design-list-words">
            <p><Link className="design-list-name" to={page}>{item.name}</Link> <span className="listing-chip" data-risk={item.level}>{item.levelLabel}</span></p>
            <p className="files-note">{item.line}</p>
          </div>
          <div className="files-actions design-given-actions">
            {item.canUse && <>
              <Link className="btn btn-small" to={'/listings/new?' + new URLSearchParams({ design: item.id })} aria-label={t('app.designcheck.create') + ': ' + item.name}>
                {t('app.designcheck.create')}</Link>
              <button type="button" className="btn btn-small" aria-expanded={shown} aria-label={t('app.designcheck.existing') + ': ' + item.name}
                onClick={() => { setSaid(null); setOpen(shown ? '' : item.id); }}>{t('app.designcheck.existing')}</button>
            </>}
            <Link className="btn btn-small btn-quiet" to={page} aria-label={t('app.designcheck.given.open') + ': ' + item.name}>{t('app.designcheck.given.open')}</Link>
          </div>
          {shown && <div className="design-given-attach"><Attach t={t} id={item.id} csrf={csrf} said={setSaid} done={used} changed={changed} /></div>}
        </li>;
      })}</ul>
      {given.count > given.items.length && <p><Link to="/design-check">{t('app.designcheck.given.all')}</Link></p>}
    </>}
  </section>;
}
