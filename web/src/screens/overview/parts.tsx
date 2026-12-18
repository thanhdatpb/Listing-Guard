import type { ReactNode } from 'react';
import { Link } from 'react-router';
import type { OverviewFigure, OverviewTable, Translate } from '../../api/client';

/** An address of the app is opened in place; a page of the console that has no screen yet is an ordinary link. */
export function Address({ href, title, children }: { href: string; title?: string; children: ReactNode }) {
  return href.startsWith('/app/') ? <Link to={href.slice('/app'.length)} title={title}>{children}</Link> : <a href={href} title={title}>{children}</a>;
}

/** The code of a rule stays off the screen: a link to one rule says it on hover. */
const ruleCode = (href: string) => new URLSearchParams(href.split('?')[1] ?? '').get('rule') ?? undefined;

export function Figures({ figures, t }: { figures: OverviewFigure[]; t: Translate }) {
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

export function Table({ table }: { table: OverviewTable }) {
  return <div className="overview-scroll" tabIndex={0} role="region" aria-label={table.caption}>
    <table className="overview-table">
      <caption>{table.caption}</caption>
      {table.rows.length === 0
        ? <tbody><tr><td>{table.empty}</td></tr></tbody>
        : <>
          <thead><tr>{table.columns.map((column, at) => <th key={at} scope="col" data-number={column.number || undefined}>{column.label}</th>)}</tr></thead>
          <tbody>{table.rows.map((row, index) => <tr key={index}>{row.map((cell, at) => {
            const content = cell.href ? <Address href={cell.href} title={ruleCode(cell.href)}>{cell.text}</Address>
              : cell.chip ? <span className="overview-chip">{cell.text}</span> : cell.text;
            return at === 0 ? <th key={at} scope="row">{content}</th> : <td key={at} data-number={cell.number || undefined}>{content}</td>;
          })}</tr>)}</tbody>
        </>}
    </table>
  </div>;
}
