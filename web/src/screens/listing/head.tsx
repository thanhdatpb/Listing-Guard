import { ArrowLeft, Lock } from 'lucide-react';
import type { ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router';
import type { ListingPage, Translate } from '../../api/client';
import { fill } from '../shared';

const settled = ['READY', 'EXPORTED', 'LIVE'];

/**
 * The head of "Sửa listing", of its pictures and of its preview: the way back, the name with the SKU and the state, what cannot be changed, then the tabs. Until the
 * listing is read (or when it cannot be) the heading is the one the screen gives.
 */
export function EditorHead({ t, id, page, tab, images, heading, actions, more }: {
  t: Translate; id: string; page?: ListingPage; tab: 'content' | 'images' | 'preview'; images?: string; heading?: string; actions?: ReactNode; more?: ReactNode;
}) {
  const header = page?.header;
  const at = '/listings/' + encodeURIComponent(id);
  const current = (name: string) => tab === name ? 'page' : undefined;
  const [params] = useSearchParams();
  // the row of a set that the content stands at is the one the preview draws
  const row = tab === 'content' && params.get('row');
  return <>
    <header className="editor-head">
      <Link className="editor-back" to="/listings" title={t('app.listing.back')}><ArrowLeft aria-hidden="true" size={16} />{t('app.listings.title')}</Link>
      <div className="editor-name">
        <div className="editor-title">
          <h1>{page && header ? page.title || page.sku : heading}</h1>
          {page && header && <>
            <span className="editor-sku">{page.sku}</span>
            <span className={settled.includes(header.status.code) ? 'pill pill-success' : 'pill'}>{header.status.label}</span>
            <span className="listing-chip" data-risk={page.risk.code}>{page.risk.label}</span>
          </>}
        </div>
        {header && <p className="editor-meta"><Lock aria-hidden="true" size={13} />{[header.account, header.marketplace, header.brand,
          header.owner ? fill(t('app.listing.owner'), header.owner) : t('app.listing.owner.none'), header.lastChange].filter(Boolean).join(' · ')}</p>}
      </div>
      {actions && <div className="page-actions">{actions}</div>}
    </header>
    <div className="editor-tabs">
      <nav className="tabs" aria-label={page?.sku ?? heading}>
        <Link className="tab" aria-current={current('content')} to={at}>{t('app.listing.tab.content')}</Link>
        {(tab === 'images' || page?.can.images) && <Link className="tab" aria-current={current('images')} to={at + '/images'}>
          {t('app.listing.images.open')}{images && <> <span className="tab-count">{images}</span></>}</Link>}
        {(tab === 'preview' || page?.can.preview) && <Link className="tab" aria-current={current('preview')} to={at + '/preview' + (row ? '?row=' + encodeURIComponent(row) : '')}>{t('app.preview.tab')}</Link>}
        <Link className="tab" to={at + '/history'}>{t('app.listing.history.open')}</Link>
      </nav>
      {more && <div className="editor-more">{more}</div>}
    </div>
  </>;
}
