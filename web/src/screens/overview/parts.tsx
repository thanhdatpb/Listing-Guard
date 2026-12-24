import type { ReactNode } from 'react';
import { Link } from 'react-router';
import type { OverviewFigure, OverviewTable, Translate } from '../../api/client';

/** An address of the app is opened in place; a page of the console that has no screen yet is an ordinary link. */
export function Address({ href, title, current, children }: { href: string; title?: string; current?: boolean; children: ReactNode }) {
  const page = current ? 'page' : undefined;
  return href.startsWith('/app/') ? <Link to={href.slice('/app'.length)} title={title} aria-current={page}>{children}</Link>
    : <a href={href} title={title} aria-current={page}>{children}</a>;
}

/** The code of a rule stays off the screen: a link to one rule says it on hover. */
const ruleCode = (href: string) => new URLSearchParams(href.split('?')[1] ?? '').get('rule') ?? undefined;

export function Figures({ figures, t }: { figures: OverviewFigure[]; t: Translate }) {
  return <dl className="overview-figures">
    {figures.map(figure => { const word = figure.severity && t(figure.severity === 'severe' ? 'app.overview.severe' : 'app.overview.caution'); return <div key={figure.code} data-severity={figure.severity || undefined}>
      <dt>{figure.label}</dt>
      <dd>
        {figure.href ? <Address href={figure.href}>{figure.value}</Address> : figure.value}
        {/* the word says it too, not the colour alone; a figure named by that word says it already */}
        {word && word !== figure.label && <span className="overview-chip">{word}</span>}
      </dd>
      {figure.note && <dd className="overview-note">{figure.note}</dd>}
    </div>; })}
  </dl>;
}

/**
 * @param cards on a narrow screen every row is a card with its values named, for a table of words; without it the table keeps its columns and scrolls
 * @param under the heading right above the table: a caption that only says it again is kept for the screen reader
 */
export function Table({ table, cards, under }: { table: OverviewTable; cards?: boolean; under?: string }) {
  const said = table.caption === under;
  // the part under the heading is a landmark with that name already: a second one with the same name would only be in the way
  return <div className="overview-scroll" tabIndex={0} role={said ? 'group' : 'region'} aria-label={table.caption}>
    <table className={cards ? 'overview-table files-cards' : 'overview-table'}>
      <caption className={said ? 'sr-only' : undefined}>{table.caption}</caption>
      {table.rows.length === 0
        ? <tbody><tr><td>{table.empty}</td></tr></tbody>
        : <>
          <thead><tr>{table.columns.map((column, at) => <th key={at} scope="col" data-number={column.number || undefined}>{column.label}</th>)}</tr></thead>
          <tbody>{table.rows.map((row, index) => <tr key={index}>{row.map((cell, at) => {
            const content = cell.href ? <Address href={cell.href} title={ruleCode(cell.href)}>{cell.text}</Address>
              : cell.chip ? <span className="overview-chip" data-kind={cell.chip}>{cell.text}</span> : cell.text;
            return at === 0 ? <th key={at} scope="row">{content}</th>
              : <td key={at} data-number={cell.number || undefined} data-label={cards ? table.columns[at]?.label : undefined}>{content}</td>;
          })}</tr>)}</tbody>
        </>}
    </table>
  </div>;
}
