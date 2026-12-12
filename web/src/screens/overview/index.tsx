import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { OverviewFigure, OverviewTable, OverviewView, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, fill } from '../shared';
import type { Envelope } from '../shared';
import { Chart } from './chart';
import '../files.css';
import './overview.css';

/** An address of the app is opened in place; a page of the console that has no screen yet is an ordinary link. */
function Address({ href, children }: { href: string; children: ReactNode }) {
  return href.startsWith('/app/') ? <Link to={href.slice('/app'.length)}>{children}</Link> : <a href={href}>{children}</a>;
}

function Figures({ figures, t }: { figures: OverviewFigure[]; t: Translate }) {
  return <dl className="overview-figures">
    {figures.map(figure => <div key={figure.code} data-severity={figure.severity || undefined}>
      <dt>{figure.label}</dt>
      <dd>
        {figure.href ? <Address href={figure.href}>{figure.value}</Address> : figure.value}
        {/* the word says it too, not the colour alone */}
        {figure.severity && <span className="overview-chip">{t(figure.severity === 'severe' ? 'app.overview.severe' : 'app.overview.caution')}</span>}
      </dd>
      {figure.note && <dd className="overview-note">{figure.note}</dd>}
    </div>)}
  </dl>;
}

function Table({ table }: { table: OverviewTable }) {
  return <div className="overview-scroll" tabIndex={0} role="region" aria-label={table.caption}>
    <table className="overview-table">
      <caption>{table.caption}</caption>
      {table.rows.length === 0
        ? <tbody><tr><td>{table.empty}</td></tr></tbody>
        : <>
          <thead><tr>{table.columns.map(column => <th key={column.label} scope="col" data-number={column.number || undefined}>{column.label}</th>)}</tr></thead>
          <tbody>{table.rows.map((row, index) => <tr key={index}>{row.map((cell, at) => {
            const content = cell.href ? <Address href={cell.href}>{cell.text}</Address>
              : cell.chip ? <span className="overview-chip">{cell.text}</span> : cell.text;
            return at === 0 ? <th key={at} scope="row">{content}</th> : <td key={at} data-number={cell.number || undefined}>{content}</td>;
          })}</tr>)}</tbody>
        </>}
    </table>
  </div>;
}

/** "Tổng quan": the board of the projects a person leads, and the same page printed as the report for a manager. */
export default function Overview({ t }: { t: Translate }) {
  const [params] = useSearchParams();
  const asked = new URLSearchParams();
  for (const name of ['project', 'days']) {
    const value = params.get(name);
    if (value) asked.set(name, value);
  }
  const view = useQuery({
    queryKey: ['overview', asked.toString()],
    queryFn: ({ signal }) => request<Envelope<OverviewView>>('/overview?' + asked, { signal }).then(body => body.data),
    placeholderData: previous => previous,
    retry: false,
  });

  const heading = <h1>{t('app.overview.title')}</h1>;
  if (view.error instanceof ApiError && (view.error.status === 403 || view.error.status === 404)) {
    return <div className="files">{heading}<section className="state"><p>{t('app.overview.none')}</p></section></div>;
  }
  const failed = <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
    retry={{ label: t('app.web.retry'), run: () => { void view.refetch(); } }} />;
  if (view.error && !view.data) return <div className="files">{heading}{failed}</div>;
  const data = view.data;
  if (!data) return <div className="files">{heading}<Skeleton label={t('app.web.loading')} /></div>;
  const board = data.board;

  return <div className="files overview" aria-busy={view.isFetching}>
    <header className="overview-head">
      <div>
        <h1>{data.title}</h1>
        <p className="files-note">{[data.updated, data.generated].filter(Boolean).join(' · ')}</p>
      </div>
      <nav className="files-actions overview-screen-only" aria-label={t('app.overview.period')}>
        {data.periods.map(period => {
          const next = new URLSearchParams(params);
          next.set('days', period.value);
          return <Link key={period.value} className="files-tab" to={'?' + next} aria-current={String(data.days) === period.value ? 'page' : undefined}>{period.label}</Link>;
        })}
        <button type="button" className={button} onClick={() => window.print()}>{t('app.overview.print')}</button>
      </nav>
    </header>
    {data.partial && <p className="files-warn" role="status">{data.partial}</p>}
    {data.empty && <p className="files-note">{t('app.overview.empty')}</p>}
    {!board ? failed : !data.empty && <>
      <section aria-labelledby="overview-stuck">
        <h2 id="overview-stuck">{t('app.overview.stuck')}</h2>
        <p className="files-note">{t('app.overview.stuck.hint')}</p>
        {board.cards.map(card => <article key={card.id} className="files-card">
          <h3>
            <Address href={card.href}>{card.name}</Address>
            {card.noLead && <span className="overview-chip">{t('app.overview.nolead')}</span>}
            {card.disabled && <span className="overview-chip">{t('app.overview.disabled')}</span>}
          </h3>
          <div className="overview-blocks">
            {card.blocks.map(block => <div key={block.code}><h4>{block.title}</h4><Figures figures={block.figures} t={t} /></div>)}
          </div>
        </article>)}
        <div className="overview-print-only"><Table table={board.summary} /></div>
        {board.breakdown.map(table => <Table key={table.id} table={table} />)}
        {board.peopleHidden && <p className="files-note">{board.peopleHidden}</p>}
      </section>
      <section className="files-card" aria-labelledby="overview-trademark">
        <h2 id="overview-trademark">{t('app.overview.trademark')}</h2>
        <Figures figures={board.trademarkFigures} t={t} />
        <Table table={board.triggers} />
      </section>
      <section className="files-card" aria-labelledby="overview-accuracy">
        <h2 id="overview-accuracy">{t('app.overview.accuracy')}</h2>
        <Figures figures={board.accuracyFigures} t={t} />
        <Table table={board.reviewRules} />
        <Table table={board.ruleChanges} />
      </section>
      <section className="files-card" aria-labelledby="overview-template">
        <h2 id="overview-template">{t('app.overview.template')}</h2>
        <p>{board.templateText}</p>
        {board.templates && <Table table={board.templates} />}
      </section>
      <section className="files-card" aria-labelledby="overview-trend">
        <h2 id="overview-trend">{fill(t('app.overview.trend'), 12)}</h2>
        <div className="overview-charts">{board.charts.map(chart => <Chart key={chart.id} chart={chart} t={t} />)}</div>
      </section>
      <section className="files-card" aria-labelledby="overview-top">
        <h2 id="overview-top">{t('app.overview.top')}</h2>
        <Table table={board.topRules} />
        <Table table={board.topMarks} />
      </section>
    </>}
  </div>;
}
