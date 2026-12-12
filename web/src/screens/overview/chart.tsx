import type { OverviewChart, Translate } from '../../api/client';

const WIDTH = 480;
const HEIGHT = 160;

/**
 * A line or column chart of one to three series over the same weeks, drawn without a library. The series differ by more than a colour (solid,
 * dashed, dotted; the same order in the legend), and the numbers are in the table under the chart, which is its text alternative.
 */
export function Chart({ chart, t }: { chart: OverviewChart; t: Translate }) {
  const max = Math.max(1, ...chart.series.flatMap(series => series.values));
  const slot = WIDTH / Math.max(1, chart.categories.length);
  const y = (value: number) => HEIGHT - (HEIGHT - 8) * value / max;
  const bar = slot * 0.7 / chart.series.length;
  return <figure className="overview-chart">
    <figcaption>{chart.title}</figcaption>
    <svg aria-hidden="true" viewBox={`0 0 ${WIDTH} ${HEIGHT + 1}`}>
      <path className="overview-axis" d={`M0 ${HEIGHT}H${WIDTH}`} />
      {chart.series.map((series, s) => chart.lines
        ? <polyline key={series.name} data-series={s} points={series.values.map((value, i) => `${i * slot + slot / 2},${y(value)}`).join(' ')} />
        : series.values.map((value, i) => <rect key={series.name + i} data-series={s} x={i * slot + slot * 0.15 + s * bar} y={y(value)}
          width={bar} height={HEIGHT - y(value)} />))}
    </svg>
    <ul className="overview-legend">{chart.series.map((series, s) => <li key={series.name} data-series={s}>{series.name}</li>)}</ul>
    <details>
      <summary>{t('app.overview.chart.data')}</summary>
      <div className="overview-scroll" tabIndex={0} role="region" aria-label={chart.title}>
        <table className="overview-table">
          <caption className="sr-only">{chart.title}</caption>
          <thead><tr><th scope="col">{t('app.overview.chart.week')}</th>{chart.series.map(series => <th key={series.name} scope="col" data-number="true">{series.name}</th>)}</tr></thead>
          <tbody>{chart.categories.map((category, i) => <tr key={category}>
            <th scope="row">{category}</th>{chart.series.map(series => <td key={series.name} data-number="true">{series.values[i]}</td>)}
          </tr>)}</tbody>
        </table>
      </div>
    </details>
  </figure>;
}
