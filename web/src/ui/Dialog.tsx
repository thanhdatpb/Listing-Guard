import type { ReactNode } from 'react';
import { Dialog as AriaDialog, DialogTrigger, Heading, Modal, ModalOverlay, Button } from 'react-aria-components';

export function Dialog({ trigger, title, close, children, drawer = false }: {
  trigger: string; title: string; close: string; children: ReactNode; drawer?: boolean;
}) {
  return <DialogTrigger>
    <Button className="rounded-md border border-border px-3 py-2">{trigger}</Button>
    <ModalOverlay className={`fixed inset-0 z-40 flex bg-ink/40 ${drawer ? 'justify-end' : 'items-center justify-center p-4'}`}>
      <Modal className={`max-h-dvh w-full max-w-lg overflow-auto border border-border bg-surface-1 p-4 text-ink ${drawer ? '' : 'rounded-lg'}`}>
        <AriaDialog className="grid gap-3">
          {({ close: dismiss }) => <>
            <Heading slot="title" className="text-lg font-semibold">{title}</Heading>
            {children}
            <Button autoFocus onPress={dismiss} className="justify-self-start rounded border border-border px-3 py-2">{close}</Button>
          </>}
        </AriaDialog>
      </Modal>
    </ModalOverlay>
  </DialogTrigger>;
}
