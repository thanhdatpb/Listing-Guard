export function BarChart({ title, categoryLabel, valueLabel, data }: {
  title: string; categoryLabel: string; valueLabel: string; data: readonly { label: string; value: number }[];
}) {
  const height = 100;
  const scale = Math.max(1, ...data.map(item => Math.abs(item.value)));
  const signed = data.some(item => item.value < 0);
  return <figure className="grid gap-2">
    <figcaption className="font-semibold">{title}</figcaption>
    {data.length > 0 && <svg aria-hidden="true" className="h-32 w-full" viewBox={`0 0 ${data.length * 30} ${signed ? height * 2 : height}`}
      preserveAspectRatio="none">
      {data.map((item, index) => {
        const bar = height * item.value / scale;
        return <rect key={index} x={index * 30 + 4} y={height - Math.max(bar, 0)} width={22} height={Math.abs(bar)} className="fill-brand" />;
      })}
      {signed && <path d={`M0 ${height}H${data.length * 30}`} className="stroke-ink" />}
    </svg>}
    <table className="w-full border-collapse text-left">
      <caption className="sr-only">{title}</caption>
      <thead><tr><th scope="col">{categoryLabel}</th><th scope="col">{valueLabel}</th></tr></thead>
      <tbody>{data.map((item, index) => <tr key={index} className="border-t border-border"><th scope="row">{item.label}</th><td>{item.value}</td></tr>)}</tbody>
    </table>
  </figure>;
}
