import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import { ApiError } from '../../api/client';
import type { KeywordDetail, KeywordPastPage, Translate } from '../../api/client';
import { Skeleton } from '../../ui/Skeleton';
import { Sheet } from '../../ui/Sheet';
import { levelPill } from '../../ui/level';
import { fill, get } from '../shared';

/** The line that says which trademark data a result came from; every result carries it. */
export const dated = (date: string | null | undefined, t: Translate) => date ? fill(t('app.check.catalogdate'), date) : t('app.check.nodate');

/** What stands behind the level of one phrase: the marks, the reasons and the listings that use it. The server decided all of it. */
export function PhraseDetail({ id, row, phrase, onClose, t }: { id: string; row: number; phrase: string; onClose: () => void; t: Translate }) {
  const result = useQuery<KeywordDetail>({
    queryKey: ['check-phrase', id, row],
    queryFn: ({ signal }) => get<KeywordDetail>(`/check/keywords/${id}/phrase/${row}`, signal),
    retry: false,
  });
  const data = result.data;
  return <Sheet title={phrase} close={t('app.web.close')} onClose={onClose}>
    {result.error ? <p role="alert">{t(result.error instanceof ApiError && result.error.code === 'expired' ? 'app.check.error.expired' : 'app.check.error.other')}</p>
      : !data ? <Skeleton label={t('app.web.loading')} /> : <>
        <p><span className={levelPill[data.level.code]}>{data.level.label}</span> <span className="text-ink-muted">{dated(data.catalogDate, t)}</span></p>
        <section><h3>{t('app.check.detail.marks')}</h3>
          {data.marks.length === 0 ? <p>{t('app.check.detail.nomarks')}</p> : <ul>{data.marks.map((mark, index) => <li key={index}>
            <strong>{mark.mark}</strong>
            <span>{mark.status}{mark.serial && <> · {fill(t('app.check.detail.serial'), mark.serial)}</>}</span>
            <span>{mark.owner ? fill(t('app.check.detail.owner'), mark.owner) : t('app.check.detail.noowner')}</span>
            {mark.classes && <span>{fill(t('app.check.detail.classes'), mark.classes)}</span>}
            {!mark.live && <span className="text-ink-muted">{t('app.check.detail.dead')}</span>}
            {mark.url && <a href={mark.url} target="_blank" rel="noreferrer noopener">{t('app.check.detail.uspto')}</a>}
          </li>)}</ul>}
        </section>
        <section><h3>{t('app.check.detail.why')}</h3>
          {data.reasons.length === 0 ? <p>{t('app.check.detail.nowhy')}</p>
            : <ul>{data.reasons.map((reason, index) => <li key={index}><span>{reason.text}</span><span className="text-ink-muted">{reason.code}</span></li>)}</ul>}
        </section>
        {data.listings && <section><h3>{t('app.check.detail.uses')}</h3>
          {data.listings.length === 0 ? <p>{t('app.check.detail.nouses')}</p> : <ul>{data.listings.map(use => <li key={use.id}>
            <Link to={use.href.replace(/^\/app/, '')}>{use.title || use.sku}</Link>
            <span className="text-ink-muted">{use.sku} · {use.account} · {use.status}</span>
            <span><span className={levelPill[use.level.code]}>{use.level.label}</span> <span className="text-ink-muted">{use.places}</span></span>
          </li>)}</ul>}
          {data.moreListings && <p className="text-ink-muted">{t('app.check.detail.more')}</p>}
        </section>}
      </>}
  </Sheet>;
}

/** The past keyword checks the person may see, by phrase. Nothing is drawn when the server says the person may not. */
export function PastChecks({ t }: { t: Translate }) {
  const [text, setText] = useState('');
  const [search, setSearch] = useState({ q: '', page: 0 });
  const result = useQuery<KeywordPastPage>({
    queryKey: ['check-past', search.q, search.page],
    queryFn: ({ signal }) => get<KeywordPastPage>('/check/keywords/history?' + new URLSearchParams({ q: search.q, page: String(search.page) }), signal),
    placeholderData: keepPreviousData,
    retry: false,
  });
  const data = result.data;
  if (!data?.rows) return null;
  return <section className="panel panel-pad keyword-past">
    <h2>{t('app.check.past')}</h2>
    {data.retentionDays === 0 ? <p className="text-ink-muted">{t('app.check.past.off')}</p> : <>
      <form role="search" className="flex flex-wrap items-center gap-2" onSubmit={event => { event.preventDefault(); setSearch({ q: text.trim(), page: 0 }); }}>
        <input type="search" className="control min-w-48 flex-1" value={text} aria-label={t('app.check.past.search')} placeholder={t('app.check.past.search')}
          onChange={event => setText(event.target.value)} />
        <span className="text-ink-muted">{fill(t('app.check.past.kept'), data.retentionDays)}</span>
      </form>
      {data.rows.length === 0 ? <p>{t('app.check.past.empty')}</p> : <div className="relative max-w-full overflow-x-auto" role="region" tabIndex={0}
        aria-label={t('app.check.past')}>
        <table className="data-table min-w-[34rem]">
          <thead><tr>
            <th scope="col">{t('app.check.col.phrase')}</th><th scope="col">{t('app.check.past.col.level')}</th><th scope="col">{t('app.check.past.col.who')}</th>
            <th scope="col">{t('app.check.past.col.when')}</th><th scope="col">{t('app.check.past.col.data')}</th>
          </tr></thead>
          <tbody>{data.rows.map((past, index) => <tr key={index}>
            <th scope="row" className="keyword-phrase">{past.phrase}</th>
            <td><span className={levelPill[past.level.code]}>{past.level.label}</span></td>
            <td>{past.checker ?? ''}</td>
            <td>{past.checkedAt}</td>
            <td>{past.catalogDate ?? t('app.check.nodate')}</td>
          </tr>)}</tbody>
        </table>
      </div>}
      {data.pages > 1 && <div className="flex flex-wrap items-center gap-3">
        {data.page > 0 && <button type="button" className="btn btn-small" onClick={() => setSearch(current => ({ ...current, page: current.page - 1 }))}>{t('app.listings.page.previous')}</button>}
        <span>{data.page + 1} / {data.pages}</span>
        {data.page + 1 < data.pages && <button type="button" className="btn btn-small" onClick={() => setSearch(current => ({ ...current, page: current.page + 1 }))}>{t('app.listings.page.next')}</button>}
      </div>}
    </>}
  </section>;
}
