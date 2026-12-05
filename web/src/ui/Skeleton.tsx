export function Skeleton({ label }: { label: string }) {
  return <div role="status" aria-label={label} className="grid gap-2">
    <div aria-hidden="true" className="h-4 w-2/3 rounded bg-border" />
    <div aria-hidden="true" className="h-10 w-full rounded bg-border" />
  </div>;
}
