export type Action = { label: string; run: () => void };

// A native button: the first screen of the app (shell + Listing) must stay under 120 KB gzip (ADR-083), and the accessibility
// react-aria adds to a button is already in the element: Tab, Enter and Space, a name, a visible focus ring (see app.css).
export function ActionButton({ action, kind = 'secondary' }: { action: Action; kind?: 'primary' | 'secondary' | 'text' | 'danger' }) {
  const styles = {
    primary: 'bg-brand text-on-brand',
    secondary: 'border border-border',
    text: 'text-brand-text underline',
    danger: 'border border-danger text-danger',
  };
  return <button type="button" onClick={action.run} data-primary={kind === 'primary' || undefined} className={`rounded-md px-3 py-2 ${styles[kind]}`}>{action.label}</button>;
}
