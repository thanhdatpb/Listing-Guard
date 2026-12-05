import { Button } from 'react-aria-components';

export type Action = { label: string; run: () => void };

export function ActionButton({ action, kind = 'secondary' }: { action: Action; kind?: 'primary' | 'secondary' | 'text' | 'danger' }) {
  const styles = {
    primary: 'bg-brand text-on-brand',
    secondary: 'border border-border',
    text: 'text-brand-text underline',
    danger: 'border border-danger text-danger',
  };
  return <Button onPress={action.run} data-primary={kind === 'primary' || undefined} className={`rounded-md px-3 py-2 ${styles[kind]}`}>{action.label}</Button>;
}
