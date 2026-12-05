import type { ComponentProps } from 'react';
import { Dialog } from './Dialog';

export function Drawer(props: Omit<ComponentProps<typeof Dialog>, 'drawer'>) {
  return <Dialog {...props} drawer />;
}
