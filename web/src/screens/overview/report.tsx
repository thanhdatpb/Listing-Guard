import { useQuery } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, request } from '../../api/client';
import type { OverviewReport, OverviewReportSection, Translate } from '../../api/client';
import { ErrorState } from '../../ui/ErrorState';
import { Skeleton } from '../../ui/Skeleton';
import { button, field } from '../shared';
import type { Envelope } from '../shared';
import { Chart } from './chart';
import { Figures, Table } from './parts';
import '../files.css';
import './overview.css';

function Section({ section, t }: { section: OverviewReportSection; t: Translate }) {
  return <section className="files-card" aria-labelledby={'report-' + section.id}>
    <h2 id={'report-' + section.id}>{section.title}</h2>
    {section.note && <p className="files-note">{section.note}</p>}
    {section.figures.length > 0 && <Figures figures={section.figures} t={t} />}
    {section.charts.length > 0 && <div className="overview-charts">{section.charts.map(chart => <Chart key={chart.id} chart={chart} t={t} />)}</div>}
    {section.tables.map(table => <Table key={table.id} table={table} />)}
  </section>;
}

function useReport(path: string, asked: string) {
  return useQuery({
    queryKey: ['overview-report', path, asked],
    queryFn: ({ signal }) => request<Envelope<OverviewReport>>('/overview/report' + path + '?' + asked, { signal }).then(body => body.data),
    placeholderData: previous => previous,
    retry: false,
  });
}

/** The part of the report that is its own request, with the words it needs while it comes and when it fails. */
function Part({ query, t }: { query: ReturnType<typeof useReport>; t: Translate }) {
  if (query.data) return <>{query.data.sections.map(section => <Section key={section.id} section={section} t={t} />)}</>;
  if (query.error) {
    return <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
      retry={{ label: t('app.web.retry'), run: () => { void query.refetch(); } }} />;
  }
  return <Skeleton label={t('app.web.loading')} />;
}

/** "Tổng quan · Báo cáo": the health report of the company and the verdicts of the reviewers for a period, with the file of the verdicts for a manager. */
export default function Report({ t }: { t: Translate }) {
  const [params, setParams] = useSearchParams();
  const asked = new URLSearchParams();
  for (const name of ['from', 'to', 'marketplace']) {
    const value = params.get(name);
    if (value) asked.set(name, value);
  }
  const health = useReport('', asked.toString());
  const verdicts = useReport('/verdicts', asked.toString());

  const heading = <h1>{t('app.overview.report')}</h1>;
  if (health.error instanceof ApiError && (health.error.status === 403 || health.error.status === 404)) {
    return <div className="files">{heading}<section className="state"><p>{t('app.overview.report.none')}</p></section></div>;
  }
  const data = health.data;
  if (!data) {
    return <div className="files">{heading}{health.error
      ? <ErrorState title={t('app.web.failed')} detail={t('app.web.failed.detail')} requestLabel={t('app.ui.demo.request')}
        retry={{ label: t('app.web.retry'), run: () => { void health.refetch(); } }} />
      : <Skeleton label={t('app.web.loading')} />}</div>;
  }

  const apply = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const next = new URLSearchParams();
    for (const name of ['from', 'to', 'marketplace']) {
      const value = String(form.get(name) ?? '');
      if (value) next.set(name, value);
    }
    setParams(next);
  };

  return <div className="files overview" aria-busy={health.isFetching || verdicts.isFetching}>
    <header className="overview-head">
      <div>
        {heading}
        {data.period && <p className="files-note">{data.period}</p>}
      </div>
      <nav className="files-actions overview-screen-only" aria-label={t('app.overview.report')}>
        <Link className="files-tab" to="/overview">{t('app.overview.board')}</Link>
        <Link className="files-tab" to="/overview/report" aria-current="page">{t('app.overview.report')}</Link>
        {data.csv && <a className={button} href={data.csv}>{t('app.overview.report.csv')}</a>}
      </nav>
    </header>
    <form className="files-actions overview-screen-only" key={data.from + data.to + data.marketplace} onSubmit={apply}>
      <label>{t('app.overview.report.from')} <input className={field} type="date" name="from" defaultValue={data.from} /></label>
      <label>{t('app.overview.report.to')} <input className={field} type="date" name="to" defaultValue={data.to} /></label>
      <label>{t('app.overview.report.marketplace')}
        <select className={field} name="marketplace" defaultValue={data.marketplace}>
          {data.marketplaces.map(choice => <option key={choice.value} value={choice.value}>{choice.label}</option>)}
        </select>
      </label>
      <button type="submit" className={button}>{t('app.overview.report.apply')}</button>
    </form>
    <p className="files-note">{data.limit}</p>
    {data.error && <p className="files-error" role="alert">{data.error}</p>}
    {data.coverage && <p className={data.coverageComplete ? 'files-note' : 'files-warn'} role="note">{data.coverage}</p>}
    {data.sections.map(section => <Section key={section.id} section={section} t={t} />)}
    {!data.error && <Part query={verdicts} t={t} />}
  </div>;
}
