import { Link } from 'react-router';
import type { ListingIndexCause, Translate } from '../../api/client';
import { levelPill } from '../../ui/level';
import { number } from '../../ui/number';
import './causes.css';

/** The listings by what is wrong with them (ADR-125): a cause, how many listings have it, and the one step that deals with all of them. */
export default function ByCause({ t, causes }: { t: Translate; causes: readonly ListingIndexCause[] }) {
  return <>
    <div className="relative max-w-full overflow-x-auto" role="region" tabIndex={0} aria-label={t('app.listings.by.cause')}>
      {/* the roles are written out: a narrow screen draws each row as a card, which would otherwise take the table's meaning away */}
      <table role="table" className="data-table by-cause" aria-label={t('app.listings.by.cause')}>
        <thead role="rowgroup"><tr role="row">
          <th role="columnheader" scope="col">{t('app.listings.col.issue')}</th>
          <th role="columnheader" scope="col">{t('app.listings.col.level')}</th>
          <th role="columnheader" scope="col">{t('app.listings.group.listings')}</th>
          <th role="columnheader" scope="col">{t('app.listings.col.status')}</th>
          <th role="columnheader" scope="col">{t('app.listings.col.next')}</th>
        </tr></thead>
        <tbody role="rowgroup">{causes.map(cause => {
          const from = [cause.source, cause.project].filter(Boolean).join(' · ');
          return <tr role="row" key={cause.id}>
            <th role="rowheader" scope="row"><span className="by-cause-title">{cause.title}</span>{from && <span className="by-cause-from">{from}</span>}</th>
            <td role="cell"><span className={levelPill[cause.level.code]}>{cause.level.label}</span></td>
            <td role="cell" data-label={t('app.listings.group.listings')}>{number(cause.listings)}{cause.count && <span className="by-cause-from">{cause.count}</span>}</td>
            <td role="cell" data-label={t('app.listings.col.status')}>{cause.statuses}</td>
            <td role="cell"><Link className="btn btn-small" to={cause.action.href.replace(/^\/app/, '')} aria-label={`${cause.action.label}: ${cause.title}`}>{cause.action.label}</Link>
              {cause.covers && <span className="by-cause-from">{cause.covers}</span>}</td>
          </tr>;
        })}</tbody>
      </table>
    </div>
    <div className="table-foot"><p className="m-0">{t('app.listings.by.note')}</p></div>
  </>;
}
